package io.rcagent.telemetry.ingest;

import jakarta.validation.constraints.AssertTrue;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("rcagent.ingestion")
@Validated
public record IngestionProperties(String token, String previousToken) implements io.rcagent.common.BearerCredential {
    @AssertTrue(message="Configure an ingestion token of 32–1000 characters; previous token may be empty")
    public boolean isCredentialConfigured() {
        return token != null && token.length()>=32 && token.length()<=1000 && (previousToken==null || previousToken.isEmpty() || (previousToken.length()>=32 && previousToken.length()<=1000));
    }
    @Override public String toString() { return "IngestionProperties[redacted]"; }
}
