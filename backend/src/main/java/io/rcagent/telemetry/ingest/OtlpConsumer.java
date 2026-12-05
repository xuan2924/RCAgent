package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.logs.LogStore;
import io.rcagent.telemetry.metrics.MetricSample;
import io.rcagent.telemetry.metrics.MetricStore;
import io.rcagent.telemetry.traces.SpanStore;
import io.rcagent.telemetry.traces.TraceSpan;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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
    private final IngestionWatermark watermark;
    private final WriteBackpressure gate;
    public OtlpConsumer(KafkaBatches batches,OtlpDecoder decoder,OtlpProperties config,LogIngestion logs,MetricIngestion metrics,SpanIngestion spans,
                        LogStore logStore,MetricStore metricStore,SpanStore spanStore) {
        this(batches,decoder,config,logs,metrics,spans,logStore,metricStore,spanStore,new IngestionWatermark());
    }
    public OtlpConsumer(KafkaBatches batches,OtlpDecoder decoder,OtlpProperties config,LogIngestion logs,MetricIngestion metrics,SpanIngestion spans,
                        LogStore logStore,MetricStore metricStore,SpanStore spanStore,IngestionWatermark watermark) {
        this(batches,decoder,config,logs,metrics,spans,logStore,metricStore,spanStore,watermark,
                new WriteBackpressure(new WriteBackpressure.Pausable() { public void pause() {} public void resume() {} },
                        java.time.Duration.ofSeconds(2),System::nanoTime,() -> true));
    }
    @org.springframework.beans.factory.annotation.Autowired
    public OtlpConsumer(KafkaBatches batches,OtlpDecoder decoder,OtlpProperties config,LogIngestion logs,MetricIngestion metrics,SpanIngestion spans,
                        LogStore logStore,MetricStore metricStore,SpanStore spanStore,IngestionWatermark watermark,WriteBackpressure gate) {
        this.batches=batches; this.decoder=decoder; this.config=config; this.logs=logs; this.metrics=metrics; this.spans=spans;
        this.logStore=logStore; this.metricStore=metricStore; this.spanStore=spanStore; this.watermark=watermark; this.gate=gate;
    }
    /** The watermark moves only after the gated store call returns; a storage exception leaves it untouched and the offset uncommitted. */
    private <T> java.util.function.Consumer<List<T>> stored(java.util.function.Consumer<List<T>> store,IngestionWatermark.Signal signal,String partition,
                                                          java.util.function.Function<T,java.time.Instant> observedAt) {
        return rows -> {
            gate.write(rows,store);
            rows.stream().map(observedAt).max(java.util.Comparator.naturalOrder()).ifPresent(latest -> watermark.advance(signal,partition,latest));
        };
    }
    /** One group per topic-partition, so each partition's watermark reflects only what that partition has durably stored. */
    private static Map<String,List<ConsumerRecord<String,byte[]>>> byPartition(List<ConsumerRecord<String,byte[]>> records) {
        return records.stream().collect(Collectors.groupingBy(r -> r.topic()+"-"+r.partition(),LinkedHashMap::new,Collectors.toList()));
    }
    @KafkaListener(topics="${rcagent.otlp.log-topic}",groupId="rcagent-otlp-logs-v1",containerFactory="otlpContainerFactory",concurrency="2")
    public void logs(List<ConsumerRecord<String,byte[]>> records) {
        byPartition(records).forEach((partition,group) -> batches.consumeBinary(group,config.logTopic(),(payload,rejections) -> decoder.logs(payload,
                (index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))),
                stored(logStore::append,IngestionWatermark.Signal.LOGS,partition,LogEntry::timestamp)));
    }
    @KafkaListener(topics="${rcagent.otlp.metric-topic}",groupId="rcagent-otlp-metrics-v1",containerFactory="otlpContainerFactory",concurrency="2")
    public void metrics(List<ConsumerRecord<String,byte[]>> records) {
        byPartition(records).forEach((partition,group) -> batches.consumeBinary(group,config.metricTopic(),(payload,rejections) -> decoder.metrics(payload,metrics::validate,
                (index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))),
                stored(metricStore::append,IngestionWatermark.Signal.METRICS,partition,MetricSample::timestamp)));
    }
    @KafkaListener(topics="${rcagent.otlp.span-topic}",groupId="rcagent-otlp-spans-v1",containerFactory="otlpContainerFactory",concurrency="2")
    public void spans(List<ConsumerRecord<String,byte[]>> records) {
        byPartition(records).forEach((partition,group) -> batches.consumeBinary(group,config.spanTopic(),(payload,rejections) -> decoder.spans(payload,
                (index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))),
                stored(spanStore::append,IngestionWatermark.Signal.TRACES,partition,TraceSpan::end)));
    }
}
