package io.rcagent.telemetry;

import org.springframework.stereotype.Component;
import java.util.List;

@Component
public class KafkaLogPublisher implements LogPublisher {
    private final KafkaBatches batches;
    private final TelemetryProperties config;
    public KafkaLogPublisher(KafkaBatches batches,TelemetryProperties config) { this.batches=batches; this.config=config; }
    public void publish(List<LogEntry> entries) { batches.publish(config.logTopic(),entries.getFirst().service(),entries); }
}
