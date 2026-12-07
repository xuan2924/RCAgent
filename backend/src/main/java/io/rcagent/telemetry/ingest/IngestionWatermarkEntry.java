package io.rcagent.telemetry.ingest;

import java.time.Instant;

/** One partition's observed watermark plus the consumer view that can prove it caught up. */
public record IngestionWatermarkEntry(long maxObservedEpochMs, long updatedAtEpochMs, Long consumerLag) {
    public Instant maxObserved() { return Instant.ofEpochMilli(maxObservedEpochMs); }

    public IngestionWatermarkEntry advanced(Instant storedUpTo, long nowEpochMs) {
        long observed = Math.max(maxObservedEpochMs, storedUpTo.toEpochMilli());
        return new IngestionWatermarkEntry(observed, nowEpochMs, consumerLag);
    }

    public IngestionWatermarkEntry heartbeated(Long lag, long nowEpochMs) {
        return new IngestionWatermarkEntry(maxObservedEpochMs, nowEpochMs, lag != null ? lag : consumerLag);
    }

    public IngestionWatermarkEntry handedOff(long nowEpochMs) {
        return new IngestionWatermarkEntry(maxObservedEpochMs, nowEpochMs, null);
    }
}
