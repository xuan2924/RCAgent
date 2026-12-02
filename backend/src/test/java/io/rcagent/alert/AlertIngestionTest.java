package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Models transaction serialization in memory, not PostgreSQL locking or commit behaviour. */
class AlertIngestionTest {
    private final Instant now = Instant.parse("2026-01-01T00:10:00Z");

    private AlertIngestion service(AlertStore store, TransactionOperations transactions) {
        return new AlertIngestion(
                new AlertNormalizer(new ObjectMapper(), "primary"),
                new AlertPlanner(
                        new AlertTaskPolicy(),
                        Duration.ofMinutes(15),
                        UUID::randomUUID),
                store,
                transactions,
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private AlertWebhook notification(boolean resolved) {
        return new AlertWebhook(
                "4",
                "group",
                resolved ? "resolved" : "firing",
                "rcagent",
                Map.of("service_name", "orders"),
                0L,
                List.of(
                        new AlertWebhook.Alert(
                                resolved ? "resolved" : "firing",
                                Map.of("alertname", "PoolWaiting", "service_name", "orders"),
                                Map.of("summary", "observed waiting"),
                                now.minusSeconds(60),
                                resolved ? now : null,
                                "external")));
    }

    @Test
    void concurrentRetriesProduceOneTaskCandidateUnderTheSerializedTransactionContract()
            throws Exception {
        var store = new MemoryStore();
        var service = service(store, new SerializedTransactions());
        var pool =
                new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2));
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<AlertPlan.Receipt> request =
                () -> {
                    ready.countDown();
                    if (!start.await(3, TimeUnit.SECONDS))
                        throw new AssertionError("start timeout");
                    return service.accept(notification(false));
                };
        try {
            var first = pool.submit(request);
            var second = pool.submit(request);
            assertThat(ready.await(3, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var one = first.get(3, TimeUnit.SECONDS);
            var two = second.get(3, TimeUnit.SECONDS);
            assertThat(one.createdTasks() + two.createdTasks()).isEqualTo(1);
            assertThat(store.tasks).hasSize(1);
            assertThat(store.contexts).hasSize(1);
            assertThat(store.events).hasSize(1);
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(3, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void repeatedDeliveryPreservesAllDistinctAlertsWithoutCreatingExtraTasks() {
        for (int deliveries : List.of(1, 2, 5)) {
            var store = new MemoryStore();
            var ingestion = service(store, new SerializedTransactions());
            for (int round = 0; round < deliveries; round++) {
                for (int group = 0; group < 12; group++) {
                    var labels = Map.of("service_name", "service-" + group, "alertname", "PoolWaiting");
                    var message = new AlertWebhook("4", "group-" + group, "firing", "rcagent", labels, 0L,
                            List.of(new AlertWebhook.Alert("firing", labels, Map.of(), now.minusSeconds(60), null, "fp-" + group)));
                    assertThat(ingestion.accept(message).createdTasks()).isEqualTo(round == 0 ? 1 : 0);
                }
            }
            assertThat(store.tasks).hasSize(12);
            assertThat(store.events).hasSize(12);
            assertThat(store.contexts).hasSize(12);
        }
    }

    @Test
    void resolutionIsArchivedWithoutChangingTaskInputs() {
        var store = new MemoryStore();
        var service = service(store, new SerializedTransactions());
        service.accept(notification(false));
        var resolved = service.accept(notification(true));
        assertThat(resolved.createdTasks()).isZero();
        assertThat(store.contexts).hasSize(1);
        assertThat(resolved.items().getFirst().taskId()).isNull();
        assertThat(store.alerts.values()).allMatch(alert -> alert.status().equals("RESOLVED"));
        assertThat(store.tasks.values()).allMatch(task -> task.status().equals("QUEUED"));
    }

    @Test
    void databaseUncertaintyCannotBeReturnedAsAcceptedOrLeakRawFailureDetails() {
        var store = mock(AlertStore.class);
        when(store.lockSnapshot(any()))
                .thenThrow(new DataAccessResourceFailureException("sensitive raw detail"));
        assertThatThrownBy(
                        () ->
                                service(store, new SerializedTransactions())
                                        .accept(notification(false)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failure -> {
                            assertThat(failure.code()).isEqualTo("ALERT_ARCHIVE_UNAVAILABLE");
                            assertThat(failure.getMessage()).doesNotContain("sensitive raw detail");
                        });
        verify(store, never()).archive(any());
    }

    @Test
    void fullTaskQuotaStillArchivesAndRecordsWhyNoTaskWasCreated() {
        var store = new MemoryStore();
        store.quotaFull = true;
        var receipt = service(store, new SerializedTransactions()).accept(notification(false));
        assertThat(receipt.createdTasks()).isZero();
        assertThat(receipt.items().getFirst().action()).isEqualTo(AlertTaskPolicy.Action.QUEUE_FULL);
        assertThat(store.alerts).hasSize(1);
        assertThat(store.events).hasSize(1);
        assertThat(store.tasks).isEmpty();
    }

    @Test
    void theReasonNoTaskWasCreatedIsPersistedWithTheArchivedEvent() {
        var store = new MemoryStore();
        store.quotaFull = true;
        var receipt = service(store, new SerializedTransactions()).accept(notification(false));
        assertThat(store.noTaskReasons).containsOnlyKeys(receipt.items().getFirst().eventId());
        assertThat(store.noTaskReasons.values()).containsOnly(AlertTaskPolicy.Action.QUEUE_FULL.name());
    }

    @Test
    void databaseFailureInTheTaskTransactionIsNotReportedAsQuotaFull() {
        var store = new MemoryStore();
        store.taskFailure = true;
        var receipt = service(store, new SerializedTransactions()).accept(notification(false));
        assertThat(receipt.createdTasks()).isZero();
        assertThat(receipt.items().getFirst().action()).isEqualTo(AlertTaskPolicy.Action.TASK_CREATE_FAILED);
        assertThat(store.alerts).hasSize(1);
        assertThat(store.events).hasSize(1);
    }

    /**
     * Boundary of "one task per storm": same service, one delivery, at most 8 fresh firings (packet size of
     * AlertPlanner). A ninth would open a second task, and cross-batch merging was removed on purpose.
     */
    @Test
    void aStormOfEightFiringAlertsInOneServiceCreatesOneTaskAndRepeatsAddNone() {
        var store = new MemoryStore();
        var ingestion = service(store, new SerializedTransactions());
        var alerts = new ArrayList<AlertWebhook.Alert>();
        for (int i = 0; i < 8; i++) {
            alerts.add(new AlertWebhook.Alert("firing", Map.of("alertname", "storm-" + i, "service_name", "orders"),
                    Map.of("summary", "burst"), now.minusSeconds(60), null, "fp-" + i));
        }
        var storm = new AlertWebhook("4", "group", "firing", "rcagent", Map.of("service_name", "orders"), 0L, alerts);

        var first = ingestion.accept(storm);
        assertThat(first.createdTasks()).isEqualTo(1);
        assertThat(store.tasks).hasSize(1);
        assertThat(store.contexts).hasSize(8);
        assertThat(first.items()).extracting(AlertPlan.Item::taskId).containsOnly(store.tasks.keySet().iterator().next());

        for (int retry = 0; retry < 5; retry++) {
            var again = ingestion.accept(storm);
            assertThat(again.createdTasks()).isZero();
            assertThat(again.items()).allMatch(item -> item.taskId() == null && item.action() == AlertTaskPolicy.Action.DUPLICATE);
        }
        assertThat(store.tasks).hasSize(1);
        assertThat(store.contexts).hasSize(8);
        assertThat(store.events).hasSize(8);
    }

    private static final class SerializedTransactions implements TransactionOperations {
        @Override
        public synchronized <T> T execute(TransactionCallback<T> callback) {
            return callback.doInTransaction(new SimpleTransactionStatus());
        }
    }

    private static final class MemoryStore implements AlertStore {
        final Map<String, AlertRows.Archive> alerts = new HashMap<>();
        final Map<String, AlertRows.Group> groups = new HashMap<>();
        final Set<String> events = new HashSet<>(), contexts = new HashSet<>();
        final Map<UUID, TaskView> tasks = new HashMap<>();
        boolean quotaFull;
        boolean taskFailure;
        final Map<String, String> noTaskReasons = new HashMap<>();

        public void recordNoTask(Collection<String> eventIds, AlertTaskPolicy.Action reason) {
            eventIds.forEach(id -> noTaskReasons.put(id, reason.name()));
        }

        public AlertPlan.Snapshot lockSnapshot(AlertNormalizer.Batch batch) {
            return new AlertPlan.Snapshot(
                    new ArrayList<>(alerts.values()),
                    new ArrayList<>(groups.values()),
                    events);
        }

        public AlertPlan.Targets lockTaskTargets(AlertPlan plan) {
            return new AlertPlan.Targets(new ArrayList<>(groups.values()), new ArrayList<>(tasks.values()));
        }

        public void archive(AlertPlan plan) {
            plan.alerts().forEach(alert -> alerts.put(alert.id(), alert));
            plan.groups().forEach(group -> groups.put(group.id(), group));
            plan.events().forEach(event -> events.add(event.id()));
        }

        public void createTasks(AlertPlan plan) {
            if (quotaFull) throw new BusinessException("ALERT_QUEUE_FULL", "full", org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
            if (taskFailure) throw new DataAccessResourceFailureException("db down");
            plan.alerts().forEach(alert -> alerts.put(alert.id(), alert));
            plan.groups().forEach(group -> groups.put(group.id(), group));
            plan.contexts()
                    .forEach(context -> contexts.add(context.taskId() + ":" + context.eventId()));
            plan.tasks().forEach(input -> tasks.put(input.task().id(), input.task()));
        }
    }
}
