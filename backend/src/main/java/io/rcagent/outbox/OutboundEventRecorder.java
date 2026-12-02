package io.rcagent.outbox;

import java.util.UUID;

/**
 * Writes one outbound event inside the caller's business transaction. Implementations must join an
 * active transaction (MANDATORY): an event can never be recorded on its own after the domain change
 * has already committed.
 */
public interface OutboundEventRecorder {
    UUID record(String aggregateType, String aggregateId, String eventType, Object payload);

    /** Publication carries the published report; the row is built from the committed business rows. */
    void reportPublished(UUID task, UUID run);

    /** Test and harness boundary only; production always binds the transactional implementation. */
    static OutboundEventRecorder noop() {
        return new OutboundEventRecorder() {
            @Override
            public UUID record(
                    String aggregateType, String aggregateId, String eventType, Object payload) {
                return UUID.randomUUID();
            }

            @Override
            public void reportPublished(UUID task, UUID run) {}
        };
    }
}
