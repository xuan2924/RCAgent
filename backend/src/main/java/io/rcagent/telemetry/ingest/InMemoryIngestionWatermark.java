package io.rcagent.telemetry.ingest;

import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Single-JVM watermark adapter for tests and explicit non-distributed setups. A partition's watermark is monotonic;
 * heartbeat can prove catch-up for idle partitions, and handoff clears the lag view without losing stored coverage.
 */
public class InMemoryIngestionWatermark implements IngestionWatermark {
    private final Map<Signal, ConcurrentHashMap<String, IngestionWatermarkEntry>> stored = new EnumMap<>(Signal.class);
    private final Clock clock;
    private final Duration staleAfter;

    public InMemoryIngestionWatermark() { this(Clock.systemUTC(), Duration.ofMinutes(10)); }

    public InMemoryIngestionWatermark(Clock clock, Duration staleAfter) {
        this.clock = clock;
        this.staleAfter = staleAfter;
        for (Signal signal : Signal.values()) stored.put(signal, new ConcurrentHashMap<>());
    }

    @Override public void advance(Signal signal, String partition, Instant storedUpTo) {
        long now = clock.millis();
        stored.get(signal).merge(partition, new IngestionWatermarkEntry(storedUpTo.toEpochMilli(), now, null),
                (current, candidate) -> current.advanced(storedUpTo, now));
    }

    @Override public boolean covers(Signal signal, Instant windowEnd) {
        long now = clock.millis();
        return WatermarkCoverage.covers(stored.get(signal).values(), windowEnd, now, staleAfter.toMillis());
    }

    @Override public void heartbeat(Signal signal, String partition, Long consumerLag) {
        long now = clock.millis();
        stored.get(signal).merge(partition, new IngestionWatermarkEntry(0, now, consumerLag),
                (current, ignored) -> current.heartbeated(consumerLag, now));
    }

    @Override public void handoff(Signal signal, String partition) {
        long now = clock.millis();
        stored.get(signal).computeIfPresent(partition, (key, current) -> current.handedOff(now));
    }
}
