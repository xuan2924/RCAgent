package io.rcagent.telemetry.traces;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record TraceSearch(@NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,@Size(max=128) String instance,
        @NotNull Instant start,@NotNull Instant end,@Size(max=200) String keyword,@Min(1) @Max(100) int limit) {}
