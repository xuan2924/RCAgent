package io.rcagent.telemetry;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** In-memory ingestion watermark per signal: the latest observation time whose batch ClickHouse has durably acknowledged. */
@Component
public class IngestionWatermark {
    public enum Signal { LOGS, METRICS, TRACES }
    private final Map<Signal, Instant> stored = new ConcurrentHashMap<>();

    /** Monotonic: a late or replayed batch never moves the watermark backwards. */
    public void advance(Signal signal, Instant storedUpTo) {
        stored.merge(signal, storedUpTo, (current, candidate) -> candidate.isAfter(current) ? candidate : current);
    }

    /** True only when this signal has a stored batch and the window end does not exceed it. */
    public boolean covers(Signal signal, Instant windowEnd) {
        Instant watermark = stored.get(signal);
        return watermark != null && !windowEnd.isAfter(watermark);
    }
}
