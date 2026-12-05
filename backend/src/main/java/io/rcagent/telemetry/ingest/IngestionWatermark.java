package io.rcagent.telemetry.ingest;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * In-memory ingestion watermark per signal and partition. Each partition records the latest observation time whose batch
 * ClickHouse has durably acknowledged; a window is covered only up to the slowest partition seen, so a lagging partition
 * can never be hidden by a faster one. A partition this process has not yet stored from is unknown and is not counted.
 */
@Component
public class IngestionWatermark {
    public enum Signal { LOGS, METRICS, TRACES }
    private static final String DEFAULT_PARTITION = "";
    private final Map<Signal, Map<String, Instant>> stored = new EnumMap<>(Signal.class);

    public IngestionWatermark() {
        for (Signal signal : Signal.values()) stored.put(signal, new ConcurrentHashMap<>());
    }

    public void advance(Signal signal, Instant storedUpTo) { advance(signal, DEFAULT_PARTITION, storedUpTo); }

    /** Monotonic per partition: a late or replayed batch never moves a partition backwards. */
    public void advance(Signal signal, String partition, Instant storedUpTo) {
        stored.get(signal).merge(partition, storedUpTo, (current, candidate) -> candidate.isAfter(current) ? candidate : current);
    }

    /** True only when the signal has a stored batch and the window end does not exceed the slowest partition's watermark. */
    public boolean covers(Signal signal, Instant windowEnd) {
        var partitions = stored.get(signal);
        if (partitions.isEmpty()) return false;
        return partitions.values().stream().allMatch(watermark -> !windowEnd.isAfter(watermark));
    }
}
