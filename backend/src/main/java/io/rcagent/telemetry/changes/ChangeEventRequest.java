package io.rcagent.telemetry.changes;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Webhook payload; an omitted id is generated once, while a supplied id makes retries idempotent. */
public record ChangeEventRequest(UUID id,
        @NotBlank @Pattern(regexp = "[a-zA-Z0-9._:-]{1,128}") String service,
        @Size(max = 64) String environment,
        @NotNull ChangeType changeType,
        @NotBlank @Size(max = 512) String title,
        @Size(max = 4000) String summary,
        @Size(max = 128) String versionBefore,
        @Size(max = 128) String versionAfter,
        @Size(max = 128) String actor,
        @NotBlank @Size(max = 64) String source,
        @NotNull Instant occurredAt,
        Map<String, Object> metadata) {
    public ChangeEvent toEvent() {
        return new ChangeEvent(id == null ? UUID.randomUUID() : id, service, environment == null ? "" : environment,
                changeType, title, summary == null ? "" : summary, versionBefore, versionAfter,
                actor == null ? "" : actor, source, occurredAt, metadata == null ? Map.of() : metadata);
    }
}
