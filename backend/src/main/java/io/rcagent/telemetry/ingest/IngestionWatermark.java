package io.rcagent.telemetry.ingest;

import java.time.Instant;

/**
 * Coverage truth for one signal: which event-time windows have been fully consumed and durably stored.
 * The distributed adapter shares the view across replicas; the in-memory adapter is the single-JVM test double.
 */
public interface IngestionWatermark {
    enum Signal { LOGS, METRICS, TRACES }

    void advance(Signal signal, String partition, Instant storedUpTo);

    default void advance(Signal signal, Instant storedUpTo) { advance(signal, "", storedUpTo); }

    /** True only when every known partition is either stored through {@code windowEnd} or provably caught up (lag 0). */
    boolean covers(Signal signal, Instant windowEnd);

    /** Refreshes the consumer's view of one partition; {@code consumerLag == null} means the lag is unknown. */
    void heartbeat(Signal signal, String partition, Long consumerLag);

    /** Rebalance revoke: keep the observed watermark but invalidate the lag view so a stale owner cannot freeze coverage. */
    void handoff(Signal signal, String partition);
}
