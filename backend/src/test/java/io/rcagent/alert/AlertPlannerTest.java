package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

class AlertPlannerTest {
    private final Instant now = Instant.parse("2026-01-01T00:10:00Z");
    private final AtomicLong ids = new AtomicLong(1);
    private final AlertPlanner planner =
            new AlertPlanner(
                    new AlertTaskPolicy(),
                    Duration.ofMinutes(15),
                    () -> new UUID(0, ids.getAndIncrement()));
    private final AlertNormalizer normalizer = new AlertNormalizer(new ObjectMapper(), "primary");

    private AlertNormalizer.Batch batch(boolean resolved) {
        var labels = Map.of("alertname", "PoolWaiting", "service_name", "orders");
        var first =
                new AlertWebhook.Alert(
                        "firing", labels, Map.of(), now.minusSeconds(60), null, "ignored");
        var second =
                resolved
                        ? new AlertWebhook.Alert(
                                "resolved", labels, Map.of(), now.minusSeconds(60), now, "ignored")
                        : new AlertWebhook.Alert(
                                "firing",
                                Map.of("alertname", "ErrorRate", "service_name", "orders"),
                                Map.of(),
                                now.minusSeconds(30),
                                null,
                                "ignored2");
        return normalizer.normalize(
                new AlertWebhook(
                        "4",
                        "group",
                        "firing",
                        "rcagent",
                        Map.of("service_name", "orders"),
                        0L,
                        List.of(first, second)));
    }

    private AlertPlan.Snapshot empty() {
        return new AlertPlan.Snapshot(List.of(), List.of(), Set.of());
    }

    @Test
    void twoNewAlertsInOneServiceGroupCreateOneTaskAndSeparateContextReferences() {
        var plan = planner.plan(batch(false), empty(), now);
        assertThat(plan.tasks()).hasSize(1);
        assertThat(plan.contexts()).hasSize(2);
        assertThat(plan.contexts())
                .allMatch(context -> context.taskId().equals(plan.tasks().getFirst().task().id()));
        assertThat(plan.tasks().getFirst().task().start()).isEqualTo(now.minusSeconds(900));
        assertThat(plan.tasks().getFirst().task().status()).isEqualTo("QUEUED");
    }

    @Test
    void aResolutionAlreadyPresentInTheBatchPreventsAnObsoleteFiringFromCreatingWork() {
        var plan = planner.plan(batch(true), empty(), now);
        assertThat(plan.tasks()).isEmpty();
        assertThat(plan.events()).hasSize(2);
        assertThat(plan.alerts()).hasSize(1);
        assertThat(plan.alerts().getFirst().status()).isEqualTo("RESOLVED");
    }

    @Test void nineFreshOccurrencesFreezeExactlyTheirOwnEightPlusOneEvidenceIds() throws Exception {
        var input = normalizer.normalize(new AlertWebhook("4","g","firing","receiver",Map.of(),0L,
                java.util.stream.IntStream.range(0,9).mapToObj(i -> new AlertWebhook.Alert("firing",Map.of("alertname","alarm"+i,"service_name","orders"),Map.of("summary","text"),now,null,null)).toList()));
        var plan = planner.plan(input,empty(),now);
        assertThat(plan.tasks()).hasSize(2);
        var json = new ObjectMapper();
        for (int i=0;i<2;i++) {
            var task=plan.tasks().get(i); var events=json.readTree(task.snapshot()).path("events");
            assertThat(events.size()).isEqualTo(i==0?8:1);
            var assigned=plan.receipt().items().stream().filter(item -> task.task().id().equals(item.taskId())).map(AlertPlan.Item::eventId).toList();
            assertThat(events).extracting(event -> event.path("eventId").asText()).containsExactlyElementsOf(assigned);
            assertThat(events).allMatch(event -> event.path("statusAtIntake").asText().equals("FIRING") && event.path("annotations").path("summary").asText().equals("text"));
        }
    }

    @Test
    void highPriorityAlertTaskGetsAMoreUrgentRankThanNormalOnes() {
        var input = normalizer.normalize(new AlertWebhook("4", "g", "firing", "receiver", Map.of(), 0L, List.of(
                new AlertWebhook.Alert("firing", Map.of("alertname", "slow", "service_name", "payments"), Map.of(), now, null, null),
                new AlertWebhook.Alert("firing", Map.of("alertname", "down", "service_name", "orders"), Map.of("priority", "P1"), now, null, null))));
        var plan = planner.plan(input, empty(), now);
        assertThat(plan.tasks()).hasSize(2);
        var byService = new java.util.HashMap<String, Integer>();
        plan.tasks().forEach(t -> byService.put(t.task().service(), t.priority()));
        assertThat(byService.get("orders")).isLessThan(byService.get("payments"));
    }

    private int priority(Map<String, String> labels, Map<String, String> annotations) {
        var input = normalizer.normalize(new AlertWebhook("4", "g", "firing", "receiver", Map.of(), 0L,
                List.of(new AlertWebhook.Alert("firing", labels, annotations, now, null, null))));
        return planner.plan(input, empty(), now).tasks().getFirst().priority();
    }

    @Test
    void prometheusSeverityMapsToTheSameUrgencyScaleAsExplicitPriority() {
        assertThat(priority(Map.of("alertname", "down", "service_name", "orders", "severity", "critical"), Map.of()))
                .as("critical").isEqualTo(1);
        assertThat(priority(Map.of("alertname", "down", "service_name", "orders", "severity", "warning"), Map.of()))
                .as("warning").isEqualTo(3);
        assertThat(priority(Map.of("alertname", "down", "service_name", "orders", "severity", "info"), Map.of()))
                .as("info").isEqualTo(4);
        assertThat(priority(Map.of("alertname", "down", "service_name", "orders", "severity", "FATAL"), Map.of()))
                .as("severity is case-insensitive").isEqualTo(1);
        assertThat(priority(Map.of("alertname", "down", "service_name", "orders", "severity", "critical"),
                Map.of("priority", "P3")))
                .as("explicit annotations.priority wins over labels.severity").isEqualTo(4);
        assertThat(priority(Map.of("alertname", "down", "service_name", "orders"), Map.of()))
                .as("no priority signal means the normal rank").isEqualTo(3);
    }

    @Test
    void taskAttributionUsesTheRealAdapterSource() {
        var input = normalizer.normalize(new AlertWebhook("4", "g", "firing", "generic", Map.of(), 0L,
                List.of(new AlertWebhook.Alert("firing", Map.of("alertname", "DiskFull", "service_name", "orders"),
                        Map.of(), now, null, null))));
        var task = planner.plan(input, empty(), now, "generic").tasks().getFirst().task();
        assertThat(task.symptom()).startsWith("generic firing: ");
        assertThat(task.createdBy()).isEqualTo("system:generic:primary");
    }

    @Test
    void aRetryUpdatesOnlyDeliveryAndNeverReturnsThePriorTaskId() {
        var input = batch(false);
        var first = planner.plan(input, empty(), now);
        var known = new HashSet<String>();
        first.events().forEach(event -> known.add(event.id()));
        var snapshot = new AlertPlan.Snapshot(first.alerts(), first.groups(), known);
        var retry = planner.plan(input, snapshot, now.plusSeconds(1));
        assertThat(retry.tasks()).isEmpty();
        assertThat(retry.receipt().duplicateEvents()).isEqualTo(2);
        assertThat(retry.contexts()).isEmpty();
        assertThat(retry.receipt().items()).allMatch(item -> item.taskId()==null && item.action()==AlertTaskPolicy.Action.DUPLICATE);
    }
}
