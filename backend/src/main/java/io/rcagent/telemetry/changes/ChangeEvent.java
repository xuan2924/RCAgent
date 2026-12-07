package io.rcagent.telemetry.changes;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Schema(name = "ChangeEvent")
public record ChangeEvent(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String service,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String environment,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ChangeType changeType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String summary,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String versionBefore,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String versionAfter,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actor,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String source,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant occurredAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> metadata) {
    public ChangeEvent { metadata = metadata == null ? Map.of() : Map.copyOf(metadata); }
}
