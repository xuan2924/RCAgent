package io.rcagent.telemetry.ingest;

import java.time.Instant;
import java.util.Collection;

/** Shared coverage rule so both watermark adapters answer the same question the same way. */
final class WatermarkCoverage {
    private WatermarkCoverage() {}

    /**
     * A partition with known lag &gt; 0 is not covered. When every partition reported lag 0 recently, the consumer is
     * caught up and any window ending at or before now is covered even if that partition simply had no traffic.
     * Otherwise coverage falls back to each partition's durably stored event-time watermark.
     */
    static boolean covers(Collection<IngestionWatermarkEntry> entries, Instant windowEnd, long nowEpochMs, long freshnessMillis) {
        if (entries.isEmpty()) return false;
        boolean caughtUp = true;
        boolean allStored = true;
        long windowMillis = windowEnd.toEpochMilli();
        long freshAfter = nowEpochMs - freshnessMillis;
        for (var entry : entries) {
            if (entry.consumerLag() != null && entry.consumerLag() > 0) return false;
            if (entry.consumerLag() == null || entry.updatedAtEpochMs() < freshAfter) caughtUp = false;
            if (entry.maxObservedEpochMs() < windowMillis) allStored = false;
        }
        if (caughtUp) return windowMillis <= nowEpochMs;
        return allStored;
    }
}
