package io.rcagent.outbox;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/** Queryable outbound event state; payload stays structured instead of being re-escaped. */
public record OutboundEventView(
        UUID eventId,
        String aggregateType,
        String aggregateId,
        String eventType,
        JsonNode payload,
        String state,
        int attempts,
        Instant nextAttemptAt,
        String lastError,
        Instant createdAt,
        Instant deliveredAt) {}
