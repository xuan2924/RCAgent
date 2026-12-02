package io.rcagent.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Read and manual-retry surface for terminal events; retry reuses the original event id. */
@Service
public class OutboundEventService {
    private static final int MAX_LIMIT = 200;

    private final OutboundEventStore store;
    private final ObjectMapper json;

    public OutboundEventService(OutboundEventStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    public List<OutboundEventView> dead(int limit) {
        int bounded = Math.max(1, Math.min(MAX_LIMIT, limit));
        return store.dead(bounded).stream().map(this::view).toList();
    }

    /**
     * Revives only a DEAD row. The conditional update makes concurrent manual retries safe: one
     * wins, later callers observe the already-revived state and are rejected.
     */
    public OutboundEventView retry(UUID eventId) {
        boolean revived = store.revive(eventId) == 1;
        OutboundEventMapper.Row row = store.find(eventId).orElseThrow(OutboundEventService::notFound);
        if (!revived) {
            throw new BusinessException(
                    "OUTBOUND_EVENT_NOT_DEAD",
                    "只有 DEAD 状态的出站事件可以手动重投",
                    HttpStatus.CONFLICT);
        }
        return view(row);
    }

    private OutboundEventView view(OutboundEventMapper.Row row) {
        return new OutboundEventView(
                row.eventId(),
                row.aggregateType(),
                row.aggregateId(),
                row.eventType(),
                payload(row.payload()),
                row.state(),
                row.attempts(),
                row.nextAttemptAt(),
                row.lastError(),
                row.createdAt(),
                row.deliveredAt());
    }

    private JsonNode payload(String text) {
        if (text == null) return json.createObjectNode().put("failure", "UNREADABLE_PAYLOAD");
        try {
            JsonNode decoded = json.readTree(text);
            return decoded == null
                    ? json.createObjectNode().put("failure", "UNREADABLE_PAYLOAD")
                    : decoded;
        } catch (JsonProcessingException unreadable) {
            return json.createObjectNode().put("failure", "UNREADABLE_PAYLOAD");
        }
    }

    private static BusinessException notFound() {
        return new BusinessException(
                "OUTBOUND_EVENT_NOT_FOUND", "出站事件不存在", HttpStatus.NOT_FOUND);
    }
}
