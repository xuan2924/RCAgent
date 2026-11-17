package io.rcagent.task;

import java.time.Instant;
import java.util.UUID;

public record TaskView(
        UUID id,
        String symptom,
        String service,
        Instant start,
        Instant end,
        String status,
        String createdBy,
        Instant createdAt,
        String failure) {}
