package io.rcagent.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.common.BoundedResponseBody;
import io.rcagent.common.BusinessException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Webhook adapter for outbound events. The receiver must echo the same event id with status
 * ACCEPTED; every transport failure, non-2xx status or mismatched acknowledgement is a failed
 * attempt that the worker retries with backoff. The event id stays stable across all attempts.
 */
@Component
public class HttpOutboundEventDelivery {
    private static final int MAX_RESPONSE_BYTES = 16384;

    private final OutboundDeliveryProperties properties;
    private final ObjectMapper json;
    private final Semaphore requests = new Semaphore(2);
    private final Supplier<HttpClient> clients;

    @Autowired
    public HttpOutboundEventDelivery(OutboundDeliveryProperties properties, ObjectMapper json) {
        this(
                properties,
                json,
                () ->
                        HttpClient.newBuilder()
                                .connectTimeout(Duration.ofSeconds(2))
                                .followRedirects(HttpClient.Redirect.NEVER)
                                .build());
    }

    HttpOutboundEventDelivery(
            OutboundDeliveryProperties properties,
            ObjectMapper json,
            Supplier<HttpClient> clients) {
        this.properties = properties;
        this.json = json;
        this.clients = clients;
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
            var response = send(payload, event.eventId());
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

    private HttpResponse<byte[]> send(byte[] payload, java.util.UUID eventId) throws Exception {
        if (!requests.tryAcquire()) {
            throw new BusinessException(
                    "OUTBOUND_BUSY",
                    "出站投递并发已满",
                    org.springframework.http.HttpStatus.TOO_MANY_REQUESTS);
        }
        try (var client = clients.get()) {
            var request =
                    HttpRequest.newBuilder(URI.create(properties.webhookUrl()))
                            .timeout(Duration.ofSeconds(properties.requestTimeoutSeconds()))
                            .header("Authorization", "Bearer " + properties.token())
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json")
                            .header("Idempotency-Key", eventId.toString())
                            .POST(HttpRequest.BodyPublishers.ofByteArray(payload));
            var future =
                    client.sendAsync(
                            request.build(), ignored -> new BoundedResponseBody(MAX_RESPONSE_BYTES));
            try {
                return future.get(
                        properties.requestTimeoutSeconds(), TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                client.shutdownNow();
                Thread.currentThread().interrupt();
                throw interrupted;
            } catch (java.util.concurrent.TimeoutException timeout) {
                future.cancel(true);
                client.shutdownNow();
                throw timeout;
            }
        } finally {
            requests.release();
        }
    }
}
