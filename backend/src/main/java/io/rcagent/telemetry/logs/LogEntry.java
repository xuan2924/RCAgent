package io.rcagent.telemetry.logs;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.UUID;

public record LogEntry(@NotNull UUID eventId, @NotNull Instant timestamp,
        @NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,
        @NotBlank @Size(max=128) String instance,
        @NotNull @Pattern(regexp="TRACE|DEBUG|INFO|WARN|ERROR|FATAL") String severity,
        @NotBlank @Size(max=16384) String message,
        @Pattern(regexp="[0-9a-f]{32}") String traceId,
        @Pattern(regexp="[0-9a-f]{16}") String spanId) {}
