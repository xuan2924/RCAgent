package io.rcagent.telemetry.ingest;

import java.util.Collection;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.common.TopicPartition;
import org.springframework.stereotype.Component;

/**
 * Marks revoked partitions as handed off so their previous owner cannot freeze the cluster watermark, and registers
 * newly assigned idle partitions before their first record. Lag itself is refreshed by {@link WatermarkHeartbeat}.
 */
@Component
public class OtlpRebalanceListener implements ConsumerRebalanceListener {
    private final Map<String, IngestionWatermark.Signal> signals;
    private final IngestionWatermark watermark;

    public OtlpRebalanceListener(OtlpProperties topics, IngestionWatermark watermark) {
        this.signals = Map.of(
                topics.logTopic(), IngestionWatermark.Signal.LOGS,
                topics.metricTopic(), IngestionWatermark.Signal.METRICS,
                topics.spanTopic(), IngestionWatermark.Signal.TRACES);
        this.watermark = watermark;
    }

    @Override public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
        for (TopicPartition partition : partitions) {
            var signal = signals.get(partition.topic());
            if (signal != null) watermark.handoff(signal, key(partition));
        }
    }

    @Override public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
        for (TopicPartition partition : partitions) {
            var signal = signals.get(partition.topic());
            if (signal != null) watermark.heartbeat(signal, key(partition), null);
        }
    }

    static String key(TopicPartition partition) { return partition.topic() + "-" + partition.partition(); }
}
