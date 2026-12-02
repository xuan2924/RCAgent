package io.rcagent.alert;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/** Administrator list projection; alert and task state are deliberately separate fields. */
public record AlertView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String source,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String service,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String name,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant startsAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) Instant endsAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant lastReceivedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID taskId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String taskStatus) {}
