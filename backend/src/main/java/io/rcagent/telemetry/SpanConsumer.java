package io.rcagent.telemetry;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.util.List;

@Component
public class SpanConsumer {
    private final KafkaBatches batches;
    private final SpanIngestion ingestion;
    private final SpanStore store;
    private final TelemetryProperties config;
    public SpanConsumer(KafkaBatches batches,SpanIngestion ingestion,SpanStore store,TelemetryProperties config) {
        this.batches=batches; this.ingestion=ingestion; this.store=store; this.config=config;
    }
    @KafkaListener(topics="${rcagent.telemetry.span-topic}",groupId="rcagent-spans-v1",containerFactory="telemetryContainerFactory",concurrency="2")
    public void consume(List<ConsumerRecord<String,String>> records) { batches.consume(records,config.spanTopic(),TraceSpan.class,ingestion::validate,store::append); }
}
