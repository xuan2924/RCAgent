package io.rcagent.telemetry;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.util.List;

/** The OTLP source joins existing validation/storage, not the custom HTTP JSON protocol. */
@Component
public class OtlpConsumer {
    private final KafkaBatches batches;
    private final OtlpDecoder decoder;
    private final OtlpProperties config;
    private final LogIngestion logs;
    private final MetricIngestion metrics;
    private final SpanIngestion spans;
    private final LogStore logStore;
    private final MetricStore metricStore;
    private final SpanStore spanStore;
    public OtlpConsumer(KafkaBatches batches,OtlpDecoder decoder,OtlpProperties config,LogIngestion logs,MetricIngestion metrics,SpanIngestion spans,
                        LogStore logStore,MetricStore metricStore,SpanStore spanStore) {
        this.batches=batches; this.decoder=decoder; this.config=config; this.logs=logs; this.metrics=metrics; this.spans=spans;
        this.logStore=logStore; this.metricStore=metricStore; this.spanStore=spanStore;
    }
    @KafkaListener(topics="${rcagent.otlp.log-topic}",groupId="rcagent-otlp-logs-v1",containerFactory="otlpContainerFactory",concurrency="2")
    public void logs(List<ConsumerRecord<String,byte[]>> records) {
        batches.consumeBinary(records,config.logTopic(),(payload,rejections) -> decoder.logs(payload,
                (index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))),logStore::append);
    }
    @KafkaListener(topics="${rcagent.otlp.metric-topic}",groupId="rcagent-otlp-metrics-v1",containerFactory="otlpContainerFactory",concurrency="2")
    public void metrics(List<ConsumerRecord<String,byte[]>> records) {
        batches.consumeBinary(records,config.metricTopic(),(payload,rejections) -> decoder.metrics(payload,metrics::validate,
                (index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))),metricStore::append);
    }
    @KafkaListener(topics="${rcagent.otlp.span-topic}",groupId="rcagent-otlp-spans-v1",containerFactory="otlpContainerFactory",concurrency="2")
    public void spans(List<ConsumerRecord<String,byte[]>> records) {
        batches.consumeBinary(records,config.spanTopic(),(payload,rejections) -> decoder.spans(payload,
                (index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))),spanStore::append);
    }
}
