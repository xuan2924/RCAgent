package io.rcagent.telemetry;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.util.List;

@Component
public class LogConsumer {
    private final KafkaBatches batches;
    private final LogIngestion ingestion;
    private final LogStore store;
    private final TelemetryProperties config;
    public LogConsumer(KafkaBatches batches,LogIngestion ingestion,LogStore store,TelemetryProperties config) {
        this.batches=batches; this.ingestion=ingestion; this.store=store; this.config=config;
    }
    @KafkaListener(topics="${rcagent.telemetry.log-topic}",groupId="rcagent-logs-v1",containerFactory="logsContainerFactory",concurrency="2")
    public void consume(List<ConsumerRecord<String,String>> records) { batches.consume(records,config.logTopic(),LogEntry.class,ingestion::validate,store::append); }
}
