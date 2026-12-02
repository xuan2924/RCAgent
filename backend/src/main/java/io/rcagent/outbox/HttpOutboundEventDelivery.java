package io.rcagent.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.common.BusinessException;
import io.rcagent.common.WebhookClient;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

/**
 * Webhook adapter for outbound events. The receiver must echo the same event id with status
 * ACCEPTED; every transport failure, non-2xx status or mismatched acknowledgement is a failed
 * attempt that the worker retries with backoff. The event id stays stable across all attempts.
 */
@Component
public class HttpOutboundEventDelivery {
    private final OutboundDeliveryProperties properties;
    private final ObjectMapper json;
    private final WebhookClient webhooks =
            new WebhookClient(2, "OUTBOUND_BUSY", "出站投递并发已满");

    public HttpOutboundEventDelivery(OutboundDeliveryProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    public record Result(boolean delivered, String failure) {
        static Result ok() {
            return new Result(true, null);
        }

        static Result failed(String failure) {
            return new Result(false, failure);
        }
    }

    public Result deliver(OutboundEventMapper.Claimed event) {
        try {
            byte[] payload = json.writeValueAsBytes(envelope(event));
            var response =
                    webhooks.post(
                            properties.webhookUrl(),
                            properties.token(),
                            Duration.ofSeconds(properties.requestTimeoutSeconds()),
                            payload,
                            Map.of("Idempotency-Key", event.eventId().toString()));
            if (response.statusCode() / 100 != 2) {
                return Result.failed("OUTBOUND_HTTP_" + response.statusCode());
            }
            JsonNode acknowledgement = json.readTree(response.body());
            if (acknowledgement == null
                    || !event.eventId().toString()
                            .equals(acknowledgement.path("eventId").asText())
                    || !"ACCEPTED".equals(acknowledgement.path("status").asText())) {
                return Result.failed("OUTBOUND_ACK_UNCONFIRMED");
            }
            return Result.ok();
        } catch (BusinessException busy) {
            return Result.failed(
                    "OUTBOUND_BUSY".equals(busy.code())
                            ? "OUTBOUND_BUSY"
                            : "OUTBOUND_TRANSPORT_ERROR");
        } catch (Exception uncertain) {
            return Result.failed("OUTBOUND_TRANSPORT_ERROR");
        }
    }

    private ObjectNode envelope(OutboundEventMapper.Claimed event) throws Exception {
        ObjectNode envelope = json.createObjectNode();
        envelope.put("eventId", event.eventId().toString());
        envelope.put("eventType", event.eventType());
        envelope.put("aggregateType", event.aggregateType());
        envelope.put("aggregateId", event.aggregateId());
        envelope.put(
                "occurredAt", event.createdAt() == null ? null : event.createdAt().toString());
        JsonNode body = json.readTree(event.payload());
        envelope.set("payload", body == null ? json.createObjectNode() : body);
        return envelope;
    }

}
