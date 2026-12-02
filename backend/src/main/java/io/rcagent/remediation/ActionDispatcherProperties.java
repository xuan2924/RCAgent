package io.rcagent.remediation;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Attachment point for an external action receiver; empty values disable dispatch honestly. */
@Validated
@ConfigurationProperties("rcagent.remediation")
public record ActionDispatcherProperties(
        String dispatchUrl,
        String dispatchToken,
        String controlToken,
        @Min(30) @Max(86400) int approvalTtlSeconds) {
    public ActionDispatcherProperties {
        dispatchUrl = dispatchUrl == null ? "" : dispatchUrl;
        dispatchToken = dispatchToken == null ? "" : dispatchToken;
        controlToken = controlToken == null ? "" : controlToken;
    }

    /** Local mock deployments may reuse the mock control credential; production sets its own. */
    String token() {
        return dispatchToken.isBlank() ? controlToken : dispatchToken;
    }

    @Override
    public String toString() {
        return "ActionDispatcherProperties[credentials=REDACTED]";
    }
}
