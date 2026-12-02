package io.rcagent.alert;

import java.time.Instant;
import java.util.UUID;

/** Persistence projections, not HTTP response models. */
public final class AlertRows {
    private AlertRows() {}

    public record Archive(
            String id,
            String source,
            String service,
            String name,
            String labels,
            String status,
            Instant startsAt,
            Instant endsAt,
            UUID taskId,
            Instant createdAt,
            Instant lastReceivedAt) {
        public AlertLifecycle.Occurrence occurrence() {
            return new AlertLifecycle.Occurrence(
                    AlertLifecycle.Status.valueOf(status), startsAt, endsAt);
        }
    }

    public record Group(
            String id,
            String source,
            String service,
            String labels,
            UUID taskId,
            Instant lastTaskCreatedAt) {}

    public record Event(
            String id,
            String alertId,
            String groupId,
            String status,
            Instant startsAt,
            Instant endsAt,
            String annotations,
            String groupKey,
            String receiver,
            Instant firstReceivedAt,
            Instant lastReceivedAt,
            long deliveries,
            long truncatedAlerts,
            String taskOutcome) {}

    public record Context(
            UUID taskId, String eventId, String dispositionAtLink, Instant linkedAt) {}
}
