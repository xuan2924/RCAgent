package io.rcagent.agent;

import java.time.Instant;
import java.util.*;

public interface ApprovalStore {
    enum State {
        PENDING,
        APPROVED,
        REJECTED,
        CONSUMED,
        EXPIRED,
        INTERRUPTED
    }

    record View(
            UUID id,
            UUID runId,
            String tool,
            String parameters,
            String fingerprint,
            State state,
            Instant requestedAt,
            Instant expiresAt,
            String decidedBy,
            Instant decidedAt,
            Instant consumedAt) {}

    UUID request(
            UUID task, UUID run, String tool, String fingerprint, String parameters, int seconds);

    State consume(UUID task, UUID run, UUID approval, String fingerprint);

    View decide(
            UUID task, UUID approval, String fingerprint, boolean approve, String administrator);

    List<View> list(UUID task);
}
