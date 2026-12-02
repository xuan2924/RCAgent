package io.rcagent.remediation;

import io.swagger.v3.oas.annotations.media.Schema;

public record RemediationDecision(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"APPROVE", "REJECT"}) String decision,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String fingerprint) {}
