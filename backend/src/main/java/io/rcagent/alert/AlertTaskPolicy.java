package io.rcagent.alert;

import io.rcagent.task.TaskStatus;
import io.rcagent.task.TaskView;

import java.time.*;

/** Pure linking policy; callers must serialize persistence and lock candidate task rows. */
public final class AlertTaskPolicy {
    public enum Action {
        LINK_EXISTING,
        CREATE,
        COOLDOWN,
        DUPLICATE,
        ARCHIVE_ONLY,
        NO_SERVICE
    }

    private final Duration cooldown;

    public AlertTaskPolicy(Duration cooldown) {
        if (cooldown == null || cooldown.isNegative() || cooldown.compareTo(Duration.ofDays(1)) > 0)
            throw new IllegalArgumentException("Alert cooldown must be between zero and one day");
        this.cooldown = cooldown;
    }

    public Action decide(
            String service,
            AlertLifecycle.Decision lifecycle,
            boolean novel,
            TaskView candidate,
            Instant lastTaskCreatedAt,
            Instant receivedAt) {
        if (service == null) return Action.NO_SERVICE;
        if (candidate != null && service.equals(candidate.service()) && open(candidate.status()))
            return Action.LINK_EXISTING;
        if (!novel) return Action.DUPLICATE;
        if (!lifecycle.eligibleFiring()) return Action.ARCHIVE_ONLY;
        if (lastTaskCreatedAt != null && receivedAt.isBefore(lastTaskCreatedAt.plus(cooldown)))
            return Action.COOLDOWN;
        return Action.CREATE;
    }

    public static boolean open(String status) {
        return TaskStatus.fromWire(status).canReceiveAlertContext();
    }
}
