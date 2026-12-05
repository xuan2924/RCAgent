package io.rcagent.telemetry.traces;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record TraceMatch(
        @Schema(requiredMode = REQUIRED) String traceId,
        @Schema(requiredMode = REQUIRED) Instant firstSeen,
        @Schema(requiredMode = REQUIRED) Instant lastSeen,
        @Schema(requiredMode = REQUIRED) long matchedSpanCount,
        @Schema(requiredMode = REQUIRED) long matchedErrorCount) {}
