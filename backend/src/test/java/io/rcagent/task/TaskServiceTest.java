package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class TaskServiceTest {
    private final MyBatisTaskStore store = new MemoryStore();
    private static io.rcagent.alias.ServiceAliasService passThroughAliases() {
        return new io.rcagent.alias.ServiceAliasService(org.mockito.Mockito.mock(io.rcagent.alias.AliasStore.class));
    }
    private final TaskService service = new TaskService(store, org.mockito.Mockito.mock(ExecutionStore.class), passThroughAliases(), event -> {});
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void administratorCreatesAndReadsAnUnexecutedTask() {
        var result =
                service.create(
                        new TaskRequest("订单请求超时", "order-service", start, start.plusSeconds(600), "first"),
                        "admin");
        assertThat(result.status()).isEqualTo("QUEUED");
        assertThat(result.createdBy()).isEqualTo("admin");
        assertThat(service.get(result.id())).isEqualTo(result);
        assertThat(service.list(null, 20)).containsExactly(result);
    }

    @Test
    void rejectsReversedAndOversizedWindows() {
        assertThatThrownBy(
                        () ->
                                service.create(
                                        new TaskRequest("timeout", "orders", start, start, "first"),
                                        "admin"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("时间");
        assertThatThrownBy(
                        () ->
                                service.create(
                                        new TaskRequest(
                                                "timeout",
                                                "orders",
                                                start,
                                                start.plusSeconds(86401), "first"),
                                        "admin"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void cancelPublishesTheFastPathEventAfterTheDurableCancel() {
        var execution = org.mockito.Mockito.mock(ExecutionStore.class);
        var published = new ArrayList<Object>();
        var cancellable =
                new TaskService(store, execution, passThroughAliases(), published::add);
        UUID task = UUID.randomUUID();
        cancellable.cancel(task);
        org.mockito.Mockito.verify(execution).cancel(task);
        assertThat(published).containsExactly(new TaskCancelled(task));
    }

    @Test
    void emptyListIsNotAFailureAndMissingTaskIsNotAnEmptyTask() {
        assertThat(service.list(null, 20)).isEmpty();
        assertThatThrownBy(() -> service.get(UUID.randomUUID()))
                .isInstanceOf(BusinessException.class);
    }

    @Test void sameActorAndIntentReplayWithoutAdmissionButNewKeyOrActorCreates() {
        var request = new TaskRequest(" timeout ", " orders ", start, start.plusSeconds(60), " req ");
        var original = service.create(request,"admin");
        var same = new TaskRequest("timeout", "orders", Instant.parse("2026-01-01T01:00:00+01:00"), start.plusSeconds(60), "req");
        assertThat(service.create(same,"admin")).isEqualTo(original);
        assertThatThrownBy(() -> service.create(new TaskRequest("changed","orders",start,same.end(),"req"),"admin"))
                .isInstanceOfSatisfying(BusinessException.class,e -> { assertThat(e.code()).isEqualTo("TASK_IDEMPOTENCY_CONFLICT"); assertThat(e.status().value()).isEqualTo(409); });
        assertThat(service.create(same,"other").id()).isNotEqualTo(original.id());
        assertThat(service.create(new TaskRequest("timeout","orders",start,same.end(),"second"),"admin").id()).isNotEqualTo(original.id());
    }

    @Test void replayingTheSameRequestIdWithADifferentDomainIsAnIdempotencyConflict() {
        var original = service.create(new TaskRequest("timeout", "orders", start, start.plusSeconds(60), "req-dom", "shop"), "admin");

        assertThat(service.create(new TaskRequest("timeout", "orders", start, start.plusSeconds(60), "req-dom", "shop"), "admin"))
                .isEqualTo(original);
        assertThatThrownBy(() -> service.create(new TaskRequest("timeout", "orders", start, start.plusSeconds(60), "req-dom", "finance"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("TASK_IDEMPOTENCY_CONFLICT");
                    assertThat(e.status().value()).isEqualTo(409);
                });
        assertThatThrownBy(() -> service.create(new TaskRequest("timeout", "orders", start, start.plusSeconds(60), "req-dom"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("TASK_IDEMPOTENCY_CONFLICT"));
    }

    @Test void losingInsertRechecksCommittedReceiptOutsideFailedWrite() {
        var racing = new MemoryStore() {
            public TaskView insertManual(TaskView task,String key,String digest) {
                var winner = new TaskView(UUID.randomUUID(),task.symptom(),task.service(),task.start(),task.end(),task.status(),task.createdBy(),task.createdAt(),null);
                super.insertManual(winner,key,digest);
                throw new org.springframework.dao.DuplicateKeyException("lost unique race");
            }
        };
        var result = new TaskService(racing,org.mockito.Mockito.mock(ExecutionStore.class),passThroughAliases(), event -> {})
                .create(new TaskRequest("timeout","orders",start,start.plusSeconds(60),"req"),"admin");
        assertThat(racing.rows.values()).containsExactly(result);
    }

    @Test void aliasInputIsStoredUnderTheCanonicalService() {
        var aliases = org.mockito.Mockito.mock(io.rcagent.alias.ServiceAliasService.class);
        org.mockito.Mockito.when(aliases.resolve("order-svc-prom", null)).thenReturn(
                new io.rcagent.alias.ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true));
        var tasks = new TaskService(store, org.mockito.Mockito.mock(ExecutionStore.class), aliases, event -> {});

        var result = tasks.create(new TaskRequest("timeout", "order-svc-prom", start, start.plusSeconds(60), "req"), "admin");

        assertThat(result.service()).isEqualTo("orders");
        assertThat(store.find(result.id()).orElseThrow().service()).isEqualTo("orders");
    }

    @Test void creationResultCarriesTheOriginalInputAndTheResolvedService() {
        var aliases = org.mockito.Mockito.mock(io.rcagent.alias.ServiceAliasService.class);
        org.mockito.Mockito.when(aliases.resolve("order-svc-prom", null)).thenReturn(
                new io.rcagent.alias.ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true));
        var tasks = new TaskService(store, org.mockito.Mockito.mock(ExecutionStore.class), aliases, event -> {});

        var created = tasks.createResolved(new TaskRequest("timeout", "order-svc-prom", start, start.plusSeconds(60), "req-resolved"), "admin");

        assertThat(created.task().service()).isEqualTo("orders");
        assertThat(created.resolution().input()).isEqualTo("order-svc-prom");
        assertThat(created.resolution().service()).isEqualTo("orders");
        assertThat(created.resolution().aliased()).isTrue();
    }

    @Test void rejectsWindowsOutsideTheTelemetryRangeOrWithSubMillisecondPrecision() {
        var nanos = Instant.parse("2026-01-01T00:00:00.123456789Z");
        assertThatThrownBy(() -> service.create(new TaskRequest("timeout", "orders", nanos, nanos.plusSeconds(60), "nano"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("INVALID_WINDOW"));
        assertThatThrownBy(() -> service.create(new TaskRequest("timeout", "orders",
                Instant.parse("1969-12-31T23:59:59Z"), start, "ancient"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("INVALID_WINDOW"));
        assertThatThrownBy(() -> service.create(new TaskRequest("timeout", "orders",
                start, Instant.parse("2106-01-01T00:00:00.001Z"), "future"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("INVALID_WINDOW"));
    }

    @Test void listRejectsUnknownStatusSourceTypeAndMalformedServiceFilters() {
        assertThatThrownBy(() -> service.list(new TaskQuery(null, 20, null, "RUNNNG", null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("INVALID_FILTER"));
        assertThatThrownBy(() -> service.list(new TaskQuery(null, 20, null, null, "SIMULATED")))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("INVALID_FILTER"));
        assertThatThrownBy(() -> service.list(new TaskQuery(null, 20, "bad service!", null, null)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("INVALID_FILTER"));
    }

    @Test void listAppliesExactServiceStatusAndSourceFilters() {
        service.create(new TaskRequest("timeout", "orders", start, start.plusSeconds(60), "f1"), "admin");
        service.create(new TaskRequest("timeout", "gateway", start, start.plusSeconds(60), "f2"), "admin");

        assertThat(service.list(new TaskQuery(null, 20, "orders", "QUEUED", null)))
                .extracting(TaskView::service).containsExactly("orders");
        assertThat(service.list(new TaskQuery(null, 20, null, "RUNNING", null))).isEmpty();
        assertThat(service.list(new TaskQuery(null, 20, null, null, "MANUAL"))).hasSize(2);
    }

    @Test void aliasFromAnotherDomainIsRejectedAndNoTaskIsStored() {
        var aliases = org.mockito.Mockito.mock(io.rcagent.alias.ServiceAliasService.class);
        org.mockito.Mockito.when(aliases.resolve("order-svc-prom", "finance")).thenThrow(
                new BusinessException("CROSS_DOMAIN_DENIED", "别名不属于所请求的业务域", org.springframework.http.HttpStatus.FORBIDDEN));
        var tasks = new TaskService(store, org.mockito.Mockito.mock(ExecutionStore.class), aliases, event -> {});

        assertThatThrownBy(() -> tasks.create(new TaskRequest("timeout", "order-svc-prom", start, start.plusSeconds(60), "req-x", "finance"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("CROSS_DOMAIN_DENIED");
                    assertThat(e.status().value()).isEqualTo(403);
                });
        assertThat(((MemoryStore) store).rows).isEmpty();
    }

    static class MemoryStore extends MyBatisTaskStore {
        MemoryStore() { super(null, SchedulingProperties.defaults()); }
        final Map<List<String>,TaskReceipt> receipts = new HashMap<>();
        public Optional<TaskReceipt> findManual(String actor,String key) { return Optional.ofNullable(receipts.get(List.of(actor,key))); }
        public TaskView insertManual(TaskView task,String key,String digest) {
            insert(task);
            receipts.put(List.of(task.createdBy(),key),new TaskReceipt(task.id(),digest));
            return task;
        }
        final Map<UUID, TaskView> rows = new LinkedHashMap<>();

        public void insert(TaskView task) {
            rows.put(task.id(), task);
        }

        public void insertMany(List<TaskInputSnapshot> tasks) {
            tasks.forEach(input -> insert(input.task()));
        }

        public List<TaskView> lockMany(Set<UUID> ids) {
            return ids.stream().map(rows::get).filter(Objects::nonNull).toList();
        }

        public Optional<TaskView> find(UUID id) {
            return Optional.ofNullable(rows.get(id));
        }

        public List<TaskView> list(TaskQuery query) {
            return rows.values().stream()
                    .filter(
                            t ->
                                    query.before() == null
                                            || t.createdAt().isBefore(rows.get(query.before()).createdAt()))
                    .filter(t -> query.service() == null || query.service().equals(t.service()))
                    .filter(t -> query.status() == null || query.status().equals(t.status()))
                    .limit(query.limit())
                    .toList();
        }
    }
}
