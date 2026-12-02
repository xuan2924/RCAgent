package io.rcagent.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * The only production writer. MANDATORY propagation makes the shared-transaction contract explicit:
 * calling it without an enclosing business transaction fails instead of committing an orphan event.
 */
@Component
public class MyBatisOutboundEventRecorder implements OutboundEventRecorder {
    private final OutboundEventMapper mapper;
    private final ObjectMapper json;

    public MyBatisOutboundEventRecorder(OutboundEventMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID record(String aggregateType, String aggregateId, String eventType, Object payload) {
        UUID eventId = UUID.randomUUID();
        String text;
        try {
            text = json.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize outbound event payload", e);
        }
        if (mapper.insert(eventId, aggregateType, aggregateId, eventType, text) != 1) {
            throw new IllegalStateException("Cannot enqueue outbound event");
        }
        return eventId;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reportPublished(UUID task, UUID run) {
        if (mapper.insertReportPublished(UUID.randomUUID(), task, run) != 1) {
            throw new IllegalStateException("Cannot enqueue report publication event");
        }
    }
}
