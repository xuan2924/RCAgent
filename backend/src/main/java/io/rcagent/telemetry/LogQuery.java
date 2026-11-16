package io.rcagent.telemetry;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record LogQuery(@NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,
        @Size(max=128) String instance, @NotNull Instant start, @NotNull Instant end,
        @Size(max=256) String keyword, @Pattern(regexp=TraceId.PATTERN) String traceId,
        @Min(1) @Max(200) int limit, @Min(0) @Max(10000) int offset) {}
