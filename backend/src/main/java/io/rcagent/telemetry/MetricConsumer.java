package io.rcagent.telemetry;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.util.List;

@Component
public class MetricConsumer {
    private final KafkaBatches batches;
    private final MetricIngestion ingestion;
    private final MetricStore store;
    private final TelemetryProperties config;
    public MetricConsumer(KafkaBatches batches,MetricIngestion ingestion,MetricStore store,TelemetryProperties config) {
        this.batches=batches; this.ingestion=ingestion; this.store=store; this.config=config;
    }
    @KafkaListener(topics="${rcagent.telemetry.metric-topic}",groupId="rcagent-metrics-v1",containerFactory="telemetryContainerFactory",concurrency="2")
    public void consume(List<ConsumerRecord<String,String>> records) { batches.consume(records,config.metricTopic(),MetricSample.class,ingestion::validate,store::append); }
}
