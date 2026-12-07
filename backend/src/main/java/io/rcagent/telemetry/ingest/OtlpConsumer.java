package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.logs.LogStore;
import io.rcagent.telemetry.metrics.MetricSample;
import io.rcagent.telemetry.metrics.MetricWriter;
import io.rcagent.telemetry.traces.SpanStore;
import io.rcagent.telemetry.traces.TraceSpan;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** The OTLP source joins existing validation/storage, not the custom HTTP JSON protocol. */
@Component
public class OtlpConsumer {
    public static final String LOG_GROUP = "rcagent-otlp-logs-v1";
    public static final String METRIC_GROUP = "rcagent-otlp-metrics-v1";
    public static final String SPAN_GROUP = "rcagent-otlp-spans-v1";
    private final KafkaBatches batches;
    private final OtlpDecoder decoder;
    private final OtlpProperties config;
    private final LogIngestion logs;
    private final MetricIngestion metrics;
    private final SpanIngestion spans;
    private final LogStore logStore;
    private final MetricWriter metricStore;
    private final SpanStore spanStore;
    private final IngestionWatermark watermark;
    private final WriteBackpressure gate;
    public OtlpConsumer(KafkaBatches batches,OtlpDecoder decoder,OtlpProperties config,LogIngestion logs,MetricIngestion metrics,SpanIngestion spans,
                        LogStore logStore,MetricWriter metricStore,SpanStore spanStore) {
        this(batches,decoder,config,logs,metrics,spans,logStore,metricStore,spanStore,new InMemoryIngestionWatermark());
    }
    public OtlpConsumer(KafkaBatches batches,OtlpDecoder decoder,OtlpProperties config,LogIngestion logs,MetricIngestion metrics,SpanIngestion spans,
                        LogStore logStore,MetricWriter metricStore,SpanStore spanStore,IngestionWatermark watermark) {
        this(batches,decoder,config,logs,metrics,spans,logStore,metricStore,spanStore,watermark,
                new WriteBackpressure(new WriteBackpressure.Pausable() { public void pause() {} public void resume() {} },
                        java.time.Duration.ofSeconds(2),System::nanoTime,() -> true));
    }
    @org.springframework.beans.factory.annotation.Autowired
    public OtlpConsumer(KafkaBatches batches,OtlpDecoder decoder,OtlpProperties config,LogIngestion logs,MetricIngestion metrics,SpanIngestion spans,
                        LogStore logStore,MetricWriter metricStore,SpanStore spanStore,IngestionWatermark watermark,WriteBackpressure gate) {
        this.batches=batches; this.decoder=decoder; this.config=config; this.logs=logs; this.metrics=metrics; this.spans=spans;
        this.logStore=logStore; this.metricStore=metricStore; this.spanStore=spanStore; this.watermark=watermark; this.gate=gate;
    }
    /**
     * One poll of one signal becomes one ClickHouse insert. Watermarks advance per partition only after that insert is
     * acknowledged, so a partial write can never claim partition coverage it does not have.
     */
    @KafkaListener(topics="${rcagent.otlp.log-topic}",groupId=LOG_GROUP,containerFactory="otlpContainerFactory",concurrency="2")
    public void logs(List<ConsumerRecord<String,byte[]>> records) {
        var byPartition=batches.receiveBinary(records,config.logTopic(),
                (payload,rejections) -> decoder.logs(payload,logs::validate,(index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))));
        storeBatches(byPartition,WriteBackpressure.Signal.LOGS,logStore::append,LogEntry::timestamp);
    }
    @KafkaListener(topics="${rcagent.otlp.metric-topic}",groupId=METRIC_GROUP,containerFactory="otlpContainerFactory",concurrency="2")
    public void metrics(List<ConsumerRecord<String,byte[]>> records) {
        var byPartition=batches.receiveBinary(records,config.metricTopic(),
                (payload,rejections) -> decoder.metrics(payload,metrics::validate,(index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))));
        storeBatches(byPartition,WriteBackpressure.Signal.METRICS,metricStore::append,MetricSample::timestamp);
    }
    @KafkaListener(topics="${rcagent.otlp.span-topic}",groupId=SPAN_GROUP,containerFactory="otlpContainerFactory",concurrency="2")
    public void spans(List<ConsumerRecord<String,byte[]>> records) {
        var byPartition=batches.receiveBinary(records,config.spanTopic(),
                (payload,rejections) -> decoder.spans(payload,spans::validate,(index,error) -> rejections.add(new KafkaBatches.Rejection(index,error.code()))));
        storeBatches(byPartition,WriteBackpressure.Signal.SPANS,spanStore::append,TraceSpan::end);
    }
    private <T> void storeBatches(java.util.Map<String,List<T>> byPartition,WriteBackpressure.Signal signal,
                                  Consumer<List<T>> store,Function<T,Instant> observedAt) {
        var all=byPartition.values().stream().flatMap(List::stream).toList();
        gate.write(signal,all,store);
        var watermarkSignal=switch(signal) {
            case LOGS -> IngestionWatermark.Signal.LOGS;
            case METRICS -> IngestionWatermark.Signal.METRICS;
            case SPANS -> IngestionWatermark.Signal.TRACES;
        };
        byPartition.forEach((partition,rows) -> rows.stream().map(observedAt).max(java.util.Comparator.naturalOrder())
                .ifPresent(latest -> watermark.advance(watermarkSignal,partition,latest)));
    }
}
