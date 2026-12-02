package io.rcagent.remediation;

import io.swagger.v3.oas.annotations.media.Schema;

public record RemediationActionOption(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String label,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description) {}
