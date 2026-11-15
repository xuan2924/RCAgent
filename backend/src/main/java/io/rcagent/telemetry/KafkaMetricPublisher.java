package io.rcagent.telemetry;

import org.springframework.stereotype.Component;
import java.util.List;

@Component
public class KafkaMetricPublisher implements MetricPublisher {
    private final KafkaBatches batches;
    private final TelemetryProperties config;
    public KafkaMetricPublisher(KafkaBatches batches,TelemetryProperties config) { this.batches=batches; this.config=config; }
    public void publish(List<MetricSample> samples) { batches.publish(config.metricTopic(),samples.getFirst().service(),samples); }
}
