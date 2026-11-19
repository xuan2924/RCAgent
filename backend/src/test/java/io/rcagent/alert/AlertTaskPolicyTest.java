package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.task.TaskView;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.UUID;

class AlertTaskPolicyTest {
    private final Instant now = Instant.parse("2026-01-01T00:10:00Z");
    private final AlertTaskPolicy policy = new AlertTaskPolicy(Duration.ofMinutes(5));

    private AlertLifecycle.Decision event(AlertLifecycle.Status status) {
        return AlertLifecycle.advance(
                null,
                new AlertLifecycle.Occurrence(
                        status,
                        now.minusSeconds(60),
                        status == AlertLifecycle.Status.RESOLVED ? now : null));
    }

    private TaskView task(String status) {
        return new TaskView(
                UUID.randomUUID(),
                "observed alert",
                "orders",
                now.minusSeconds(900),
                now,
                status,
                "system:alertmanager",
                now.minusSeconds(60),
                null);
    }

    @Test
    void existingInvestigationsReceiveContextEvenWhenAResolvedNotificationArrives() {
        for (String status :
                new String[] {"QUEUED", "RUNNING", "WAITING_APPROVAL"}) {
            assertThat(
                            policy.decide(
                                    "orders",
                                    event(AlertLifecycle.Status.RESOLVED),
                                    true,
                                    task(status),
                                    now,
                                    now))
                    .isEqualTo(AlertTaskPolicy.Action.LINK_EXISTING);
        }
    }

    @Test
    void needsAttentionTasksDoNotSwallowNewFiringAlerts() {
        assertThat(
                        policy.decide(
                                "orders",
                                event(AlertLifecycle.Status.FIRING),
                                true,
                                task("NEEDS_ATTENTION"),
                                now.minusSeconds(300),
                                now))
                .isEqualTo(AlertTaskPolicy.Action.CREATE);
    }

    @Test
    void unknownTaskStatesDoNotSilentlyAcceptAlertContext() {
        assertThat(
                        policy.decide(
                                "orders",
                                event(AlertLifecycle.Status.FIRING),
                                true,
                                task("FUTURE_STATE"),
                                now.minusSeconds(300),
                                now))
                .isEqualTo(AlertTaskPolicy.Action.CREATE);
    }

    @Test
    void actualTerminalTaskStatusesDoNotKeepMergingForever() {
        for (String status : new String[] {"COMPLETED", "FAILED", "CANCELLED"}) {
            assertThat(
                            policy.decide(
                                    "orders",
                                    event(AlertLifecycle.Status.FIRING),
                                    true,
                                    task(status),
                                    now.minusSeconds(300),
                                    now))
                    .isEqualTo(AlertTaskPolicy.Action.CREATE);
        }
    }

    @Test
    void semanticDuplicatesNeverCreateAnotherTaskAfterCooldown() {
        assertThat(
                        policy.decide(
                                "orders",
                                event(AlertLifecycle.Status.FIRING),
                                false,
                                task("FAILED"),
                                now.minusSeconds(1000),
                                now))
                .isEqualTo(AlertTaskPolicy.Action.DUPLICATE);
    }

    @Test
    void cooldownAppliesToNewEventsAndExpiresAtItsExactBoundary() {
        assertThat(
                        policy.decide(
                                "orders",
                                event(AlertLifecycle.Status.FIRING),
                                true,
                                null,
                                now.minusSeconds(299),
                                now))
                .isEqualTo(AlertTaskPolicy.Action.COOLDOWN);
        assertThat(
                        policy.decide(
                                "orders",
                                event(AlertLifecycle.Status.FIRING),
                                true,
                                null,
                                now.minusSeconds(300),
                                now))
                .isEqualTo(AlertTaskPolicy.Action.CREATE);
    }

    @Test
    void unknownTargetsAndResolvedEventsCannotInventADiagnosisScope() {
        assertThat(policy.decide(null, event(AlertLifecycle.Status.FIRING), true, null, null, now))
                .isEqualTo(AlertTaskPolicy.Action.NO_SERVICE);
        assertThat(
                        policy.decide(
                                "orders",
                                event(AlertLifecycle.Status.RESOLVED),
                                true,
                                null,
                                null,
                                now))
                .isEqualTo(AlertTaskPolicy.Action.ARCHIVE_ONLY);
    }
}
