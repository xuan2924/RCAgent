package io.rcagent.remediation;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

public record RemediationCatalog(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean configured,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean eligible,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) UUID runId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String service,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RemediationActionOption> actions) {}
