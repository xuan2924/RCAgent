package io.rcagent.outbox;

import io.rcagent.common.WebhookClient;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Map;

/**
 * Endpoint binding for the outbound deliverer. An unconfigured endpoint never fails business
 * transactions: events still commit and wait, but no HTTP attempt is made. Credentials are env
 * injected and always redacted from logs. {@code eventUrls} lets one deployment route event types
 * to different receivers (for example alerts to a chat bot and approvals to ITSM); the global URL
 * remains the fallback.
 */
@Validated
@ConfigurationProperties("rcagent.outbound")
public record OutboundDeliveryProperties(
        String webhookUrl,
        String webhookToken,
        Map<String, String> eventUrls,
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
        eventUrls = eventUrls == null ? Map.of() : Map.copyOf(eventUrls);
    }

    String token() {
        return webhookToken;
    }

    /** Per-event receiver override; the global URL is the documented fallback. */
    public String urlFor(String eventType) {
        String routed = eventType == null ? null : eventUrls.get(eventType);
        return routed == null || routed.isBlank() ? webhookUrl : routed;
    }

    public boolean configured() {
        return WebhookClient.configured(webhookUrl, token());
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
