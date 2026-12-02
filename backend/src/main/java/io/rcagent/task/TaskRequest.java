package io.rcagent.task;

import jakarta.validation.constraints.*;

import java.time.Instant;

public record TaskRequest(
        @NotBlank @Size(max = 4000) String symptom,
        @NotBlank @Pattern(regexp = "[a-zA-Z0-9._:-]{1,128}") String service,
        @NotNull Instant start,
        @NotNull Instant end,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._:-]{1,128}") String requestId,
        @Pattern(regexp = "[a-z0-9][a-z0-9._-]{0,63}") String domain) {
    public TaskRequest {
        symptom = symptom == null ? null : symptom.strip();
        service = service == null ? null : service.strip();
        requestId = requestId == null ? null : requestId.strip();
        domain = domain == null || domain.isBlank() ? null : domain.strip();
    }

    /** Without a domain the alias is resolved across all domains. */
    public TaskRequest(String symptom, String service, Instant start, Instant end, String requestId) {
        this(symptom, service, start, end, requestId, null);
    }
}
