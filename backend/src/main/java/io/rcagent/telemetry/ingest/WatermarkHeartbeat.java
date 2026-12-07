package io.rcagent.telemetry.ingest;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Refreshes every group partition's lag in the watermark, including partitions this process does not own and idle
 * partitions with no new records. That is what lets {@code covers()} tell "caught up with no traffic" apart from
 * "genuinely lagging" instead of freezing a cold-start or low-traffic window forever.
 */
@Component
public class WatermarkHeartbeat {
    private static final Logger log = LoggerFactory.getLogger(WatermarkHeartbeat.class);
    private final IngestionWatermark watermark;
    private final KafkaTelemetryHealth health;
    private final Map<String, IngestionWatermark.Signal> signals;

    public WatermarkHeartbeat(IngestionWatermark watermark, KafkaTelemetryHealth health, OtlpProperties topics) {
        this.watermark = watermark;
        this.health = health;
        this.signals = Map.of(
                topics.logTopic(), IngestionWatermark.Signal.LOGS,
                topics.metricTopic(), IngestionWatermark.Signal.METRICS,
                topics.spanTopic(), IngestionWatermark.Signal.TRACES);
    }

    @Scheduled(fixedDelay = 5000)
    public void refresh() {
        try {
            for (var partition : health.snapshot().partitions()) {
                var signal = signals.get(partition.topic());
                if (signal == null || partition.invalid()) continue;
                watermark.heartbeat(signal, partition.topic() + "-" + partition.partition(), partition.lag());
            }
        } catch (RuntimeException unavailable) {
            // Kafka health is not authoritative for ingestion; the next tick retries without breaking consumers.
            log.debug("Watermark heartbeat skipped: {}", unavailable.getMessage());
        }
    }
}
