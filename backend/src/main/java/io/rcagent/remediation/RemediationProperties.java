package io.rcagent.remediation;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("rcagent.remediation")
public record RemediationProperties(
        @DefaultValue("") String mockUrl, @DefaultValue("") String controlToken) {
    @Override
    public String toString() {
        return "RemediationProperties[credentials=REDACTED]";
    }
}
