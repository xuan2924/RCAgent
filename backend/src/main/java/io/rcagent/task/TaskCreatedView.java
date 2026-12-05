package io.rcagent.task;

import io.rcagent.alias.ServiceAliasService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** Creation response: the flat task fields plus how the requested service name was resolved. */
public record TaskCreatedView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String symptom,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String service,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant start,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant end,
        @Schema(
                        requiredMode = Schema.RequiredMode.REQUIRED,
                        allowableValues = {
                            "QUEUED", "RUNNING", "NEEDS_ATTENTION", "COMPLETED", "FAILED",
                            "CANCELLED", "UNKNOWN"
                        })
                String status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String createdBy,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
        String failure,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ServiceAliasService.Resolution resolution) {
    static TaskCreatedView of(TaskService.CreatedTask created) {
        var t = created.task();
        return new TaskCreatedView(t.id(), t.symptom(), t.service(), t.start(), t.end(), t.status(),
                t.createdBy(), t.createdAt(), t.failure(), created.resolution());
    }
}
