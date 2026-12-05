package io.rcagent.telemetry.ingest;

import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

class TelemetryKafkaConfigurationTest {
    @Test void otlpIsTheOnlyTelemetryEntryWithSixteenPartitionsAndSingleInvalidPartition() {
        var topics = TelemetryKafkaConfiguration.otlpTopicList(new OtlpProperties("otlp.logs", "otlp.metrics", "otlp.spans"));
        Map<String, Integer> partitions = new TreeMap<>();
        for (NewTopic topic : topics) partitions.put(topic.name(), topic.numPartitions());
        assertThat(partitions).containsExactlyInAnyOrderEntriesOf(Map.of(
                "otlp.logs", 16, "otlp.metrics", 16, "otlp.spans", 16,
                "otlp.logs.invalid", 1, "otlp.metrics.invalid", 1, "otlp.spans.invalid", 1));
    }
}
