package io.rcagent.alert;

import java.time.Instant;
import java.util.UUID;

/** Administrator list projection; alert and task state are deliberately separate fields. */
public record AlertView(
        String id,
        String source,
        String service,
        String name,
        String status,
        Instant startsAt,
        Instant endsAt,
        Instant createdAt,
        Instant lastReceivedAt,
        UUID taskId,
        String taskStatus) {}
