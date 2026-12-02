package io.rcagent.mock;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Local stand-in receiver: acknowledges the same event id once and reports replays honestly. */
public final class OutboundEventInbox {
    private static final int HISTORY_LIMIT = 512;

    public record EventCommand(
            @NotNull UUID eventId,
            @NotBlank String eventType,
            String aggregateType,
            String aggregateId,
            Map<String, Object> payload) {}

    public record EventReceipt(UUID eventId, String status, boolean replayed) {}

    private final LinkedHashMap<UUID, Boolean> seen = new LinkedHashMap<>();

    public synchronized EventReceipt accept(EventCommand command) {
        boolean replayed = seen.containsKey(command.eventId());
        if (!replayed) {
            seen.put(command.eventId(), Boolean.TRUE);
            if (seen.size() > HISTORY_LIMIT) {
                var iterator = seen.keySet().iterator();
                iterator.next();
                iterator.remove();
            }
        }
        return new EventReceipt(command.eventId(), "ACCEPTED", replayed);
    }
}
