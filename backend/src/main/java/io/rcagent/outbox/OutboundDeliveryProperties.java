package io.rcagent.outbox;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;

/**
 * Endpoint binding for the outbound deliverer. An unconfigured endpoint never fails business
 * transactions: events still commit and wait, but no HTTP attempt is made. Credentials are env
 * injected and always redacted from logs.
 */
@Validated
@ConfigurationProperties("rcagent.outbound")
public record OutboundDeliveryProperties(
        String webhookUrl,
        String webhookToken,
        String controlToken,
        @Min(1) @Max(20) int maxAttempts,
        @Min(50) @Max(60000) long initialBackoffMillis,
        @DecimalMin("1.0") @DecimalMax("10.0") double backoffMultiplier,
        @Min(100) @Max(3600000) long maxBackoffMillis,
        @Min(100) @Max(60000) long pollMillis,
        @Min(1) @Max(100) int batchSize,
        @Min(5) @Max(600) int leaseSeconds,
        @Min(1) @Max(60) int requestTimeoutSeconds) {
    public OutboundDeliveryProperties {
        webhookUrl = webhookUrl == null ? "" : webhookUrl;
        webhookToken = webhookToken == null ? "" : webhookToken;
        controlToken = controlToken == null ? "" : controlToken;
    }

    /** Local deployments may reuse the mock control credential; production sets its own. */
    String token() {
        return webhookToken.isBlank() ? controlToken : webhookToken;
    }

    public boolean configured() {
        try {
            URI uri = URI.create(webhookUrl);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getQuery() == null
                    && uri.getFragment() == null
                    && uri.getPath() != null
                    && !uri.getPath().isEmpty()
                    && token().length() >= 32
                    && token().length() <= 1000
                    && token().matches("[A-Za-z0-9._~+/-]+=*");
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** Deterministic exponential backoff; the first failed attempt waits the initial delay. */
    public long backoffMillis(int failedAttempts) {
        double value =
                initialBackoffMillis
                        * Math.pow(backoffMultiplier, Math.max(0, failedAttempts - 1));
        return (long) Math.min(maxBackoffMillis, Math.max(initialBackoffMillis, value));
    }

    @Override
    public String toString() {
        return "OutboundDeliveryProperties[credentials=REDACTED, maxAttempts="
                + maxAttempts
                + "]";
    }
}
