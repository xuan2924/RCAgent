package io.rcagent.outbox;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Short transactions around the outbox state machine. Claiming is one conditional statement; the
 * external HTTP call and its backoff scheduling happen outside every transaction.
 */
@Service
public class OutboundEventStore {
    private static final int MAX_ERROR = 512;

    private final OutboundEventMapper mapper;

    public OutboundEventStore(OutboundEventMapper mapper) {
        this.mapper = mapper;
    }

    /** Claims due events with one per-batch lock token; the token fences every later settlement. */
    public List<OutboundEventMapper.Claimed> claimDue(int limit, int leaseSeconds) {
        if (limit < 1) return List.of();
        return mapper.claimDue(limit, leaseSeconds, UUID.randomUUID());
    }

    @Transactional
    public int delivered(UUID eventId, UUID token) {
        return mapper.delivered(eventId, token);
    }

    @Transactional
    public int failed(
            UUID eventId, UUID token, boolean terminal, long delayMillis, String error) {
        return mapper.failed(eventId, token, terminal, delayMillis, truncate(error));
    }

    /** Revives only a DEAD row; the event id is preserved so receivers keep their dedupe key. */
    @Transactional
    public int revive(UUID eventId) {
        return mapper.revive(eventId);
    }

    public Optional<OutboundEventMapper.Row> find(UUID eventId) {
        return mapper.find(eventId);
    }

    public List<OutboundEventMapper.Row> dead(int limit) {
        return mapper.dead(limit);
    }

    private static String truncate(String error) {
        if (error == null) return null;
        return error.length() <= MAX_ERROR ? error : error.substring(0, MAX_ERROR);
    }
}
