package io.rcagent.remediation;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Attachment point for an external action receiver; empty values disable dispatch honestly. The
 * action catalog is configuration data: built-in standard operations are always present and a
 * deployment may extend them for its own runbooks.
 */
@Validated
@ConfigurationProperties("rcagent.remediation")
public record ActionDispatcherProperties(
        String dispatchUrl,
        String dispatchToken,
        List<RemediationActionOption> actions,
        @Min(30) @Max(86400) int approvalTtlSeconds) {
    public ActionDispatcherProperties {
        dispatchUrl = dispatchUrl == null ? "" : dispatchUrl;
        dispatchToken = dispatchToken == null ? "" : dispatchToken;
        actions = actions == null ? List.of() : List.copyOf(actions);
    }

    String token() {
        return dispatchToken;
    }

    @Override
    public String toString() {
        return "ActionDispatcherProperties[credentials=REDACTED]";
    }
}
