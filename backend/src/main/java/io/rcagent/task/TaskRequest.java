package io.rcagent.task;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record TaskRequest(@NotBlank @Size(max=4000) String symptom,
                          @NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,
                          @NotNull Instant start, @NotNull Instant end) {}
