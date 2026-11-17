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
                    new AlertTaskPolicy(Duration.ofMinutes(5)),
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
        return new AlertPlan.Snapshot(List.of(), List.of(), Set.of(), List.of());
    }

    @Test
    void twoNewAlertsInOneServiceGroupCreateOneTaskAndSeparateContextReferences() {
        var plan = planner.plan(batch(false), empty(), now);
        assertThat(plan.tasks()).hasSize(1);
        assertThat(plan.contexts()).hasSize(2);
        assertThat(plan.contexts())
                .allMatch(context -> context.taskId().equals(plan.tasks().getFirst().id()));
        assertThat(plan.tasks().getFirst().start()).isEqualTo(now.minusSeconds(900));
        assertThat(plan.tasks().getFirst().status()).isEqualTo("QUEUED");
    }

    @Test
    void aResolutionAlreadyPresentInTheBatchPreventsAnObsoleteFiringFromCreatingWork() {
        var plan = planner.plan(batch(true), empty(), now);
        assertThat(plan.tasks()).isEmpty();
        assertThat(plan.events()).hasSize(2);
        assertThat(plan.alerts()).hasSize(1);
        assertThat(plan.alerts().getFirst().status()).isEqualTo("RESOLVED");
    }

    @Test
    void aRetryLinksTheExistingTaskWithoutCreatingAnotherOutboxCandidate() {
        var input = batch(false);
        var first = planner.plan(input, empty(), now);
        var known = new HashSet<String>();
        first.events().forEach(event -> known.add(event.id()));
        var snapshot = new AlertPlan.Snapshot(first.alerts(), first.groups(), known, first.tasks());
        var retry = planner.plan(input, snapshot, now.plusSeconds(1));
        assertThat(retry.tasks()).isEmpty();
        assertThat(retry.receipt().duplicateEvents()).isEqualTo(2);
        assertThat(retry.contexts())
                .allMatch(context -> context.taskId().equals(first.tasks().getFirst().id()));
    }
}
