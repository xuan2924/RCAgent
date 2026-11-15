package io.rcagent.telemetry;

import org.springframework.stereotype.Component;
import java.util.List;

@Component
public class KafkaSpanPublisher implements SpanPublisher {
    private final KafkaBatches batches;
    private final TelemetryProperties config;
    public KafkaSpanPublisher(KafkaBatches batches,TelemetryProperties config) { this.batches=batches; this.config=config; }
    public void publish(List<TraceSpan> spans) { batches.publish(config.spanTopic(),spans.getFirst().traceId(),spans); }
}
