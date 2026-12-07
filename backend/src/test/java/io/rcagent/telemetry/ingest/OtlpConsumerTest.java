package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.logs.LogStore;
import io.rcagent.telemetry.metrics.MetricSample;
import io.rcagent.telemetry.metrics.MetricWriter;
import io.rcagent.telemetry.traces.SpanStore;
import io.rcagent.telemetry.traces.TraceSpan;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.common.v1.*;
import io.opentelemetry.proto.logs.v1.*;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.metrics.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.ScopeSpans;
import io.opentelemetry.proto.trace.v1.Span;
import io.rcagent.common.BusinessException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OtlpConsumerTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    @SuppressWarnings("unchecked") private final KafkaTemplate<String,String> kafka=mock(KafkaTemplate.class);
    private final LogStore logs=mock(LogStore.class);
    private final MetricWriter metrics=mock(MetricWriter.class);
    private final SpanStore spans=mock(SpanStore.class);
    private final OtlpConsumer consumer=new OtlpConsumer(new KafkaBatches(kafka,json),new OtlpDecoder(json),new OtlpProperties("otlp.logs","otlp.metrics","otlp.spans"),
            new LogIngestion(validators.getValidator()),new MetricIngestion(validators.getValidator()),new SpanIngestion(validators.getValidator()),logs,metrics,spans);
    @AfterEach void close() { validators.close(); }
    @Test void watermarkAdvancesOnlyAfterStorageAcknowledgesTheBatch() {
        var watermark=new InMemoryIngestionWatermark();
        var gated=new OtlpConsumer(new KafkaBatches(kafka,json),new OtlpDecoder(json),new OtlpProperties("otlp.logs","otlp.metrics","otlp.spans"),
                new LogIngestion(validators.getValidator()),new MetricIngestion(validators.getValidator()),new SpanIngestion(validators.getValidator()),logs,metrics,spans,watermark);
        var records=List.of(new ConsumerRecord<String,byte[]>("otlp.logs",0,1,null,log()));
        var observed=java.time.Instant.parse("2026-01-01T00:00:00.123Z");
        doThrow(new BusinessException("LOG_WRITE_FAILED","down",org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)).when(logs).append(any());
        assertThatThrownBy(() -> gated.logs(records)).isInstanceOf(BusinessException.class);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS,observed)).isFalse();
        doNothing().when(logs).append(any());
        gated.logs(records);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS,observed)).isTrue();
    }
    private Resource.Builder resource() {
        return Resource.newBuilder().addAttributes(KeyValue.newBuilder().setKey("service.name").setValue(AnyValue.newBuilder().setStringValue("orders")))
                .addAttributes(KeyValue.newBuilder().setKey("service.instance.id").setValue(AnyValue.newBuilder().setStringValue("one")));
    }
    private byte[] log() {
        return ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource()).addScopeLogs(ScopeLogs.newBuilder()
                .addLogRecords(LogRecord.newBuilder().setTimeUnixNano(1767225600123456789L).setSeverityNumberValue(17).setBody(AnyValue.newBuilder().setStringValue("timeout"))))).build().toByteArray();
    }
    private byte[] logAt(long nanos) {
        return ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource()).addScopeLogs(ScopeLogs.newBuilder()
                .addLogRecords(LogRecord.newBuilder().setTimeUnixNano(nanos).setSeverityNumberValue(17).setBody(AnyValue.newBuilder().setStringValue("timeout"))))).build().toByteArray();
    }
    @Test void aFasterPartitionCannotMakeALaggingPartitionLookCaughtUp() {
        var watermark=new InMemoryIngestionWatermark();
        var gated=new OtlpConsumer(new KafkaBatches(kafka,json),new OtlpDecoder(json),new OtlpProperties("otlp.logs","otlp.metrics","otlp.spans"),
                new LogIngestion(validators.getValidator()),new MetricIngestion(validators.getValidator()),new SpanIngestion(validators.getValidator()),logs,metrics,spans,watermark);
        long base=1767225600000000000L;
        var records=List.of(new ConsumerRecord<String,byte[]>("otlp.logs",0,1,null,logAt(base+60_000_000_000L)),
                new ConsumerRecord<String,byte[]>("otlp.logs",1,1,null,logAt(base)));
        gated.logs(records);
        var start=java.time.Instant.ofEpochSecond(1767225600L);
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS,start.plusSeconds(30))).isFalse();
        assertThat(watermark.covers(IngestionWatermark.Signal.LOGS,start)).isTrue();
    }
    @Test void slowStoragePausesTheListenersButStillStoresTheBatchAndProbeResumes() {
        var calls=new ArrayList<String>();
        var clock=new java.util.concurrent.atomic.AtomicLong();
        var gate=new WriteBackpressure(new WriteBackpressure.Pausable() {
            public void pause() { calls.add("pause"); }
            public void resume() { calls.add("resume"); }
        },java.time.Duration.ofSeconds(2),clock::get,() -> true);
        var gated=new OtlpConsumer(new KafkaBatches(kafka,json),new OtlpDecoder(json),new OtlpProperties("otlp.logs","otlp.metrics","otlp.spans"),
                new LogIngestion(validators.getValidator()),new MetricIngestion(validators.getValidator()),new SpanIngestion(validators.getValidator()),logs,metrics,spans,new InMemoryIngestionWatermark(),gate);
        doAnswer(call -> { clock.addAndGet(java.time.Duration.ofSeconds(3).toNanos()); return null; }).when(logs).append(any());
        gated.logs(List.of(new ConsumerRecord<String,byte[]>("otlp.logs",0,1,null,log())));
        verify(logs).append(argThat(entries -> entries.size()==1));
        assertThat(calls).containsExactly("pause");
        clock.addAndGet(java.time.Duration.ofSeconds(2).toNanos());
        gate.probe();
        assertThat(calls).containsExactly("pause","resume");
    }
    @Test void confirmsBinaryQuarantineBeforeStoringAnyValidRecords() throws Exception {
        byte[] invalid={(byte)0xff};
        var records=List.of(new ConsumerRecord<String,byte[]>("otlp.logs",0,1,null,log()),new ConsumerRecord<String,byte[]>("otlp.logs",0,2,null,invalid));
        when(kafka.send(eq("otlp.logs.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("unavailable")));
        assertThatThrownBy(() -> consumer.logs(records)).isInstanceOf(BusinessException.class); verifyNoInteractions(logs);
        when(kafka.send(eq("otlp.logs.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumer.logs(records);
        verify(logs).append(argThat(entries -> entries.size()==1 && entries.getFirst().severity().equals("ERROR")));
        var body=ArgumentCaptor.forClass(String.class);
        verify(kafka,times(2)).send(eq("otlp.logs.invalid"),eq("otlp.logs:0:2"),body.capture());
        var envelope=json.readTree(body.getValue());
        assertThat(envelope.path("reason").asText()).isEqualTo("INVALID_ENCODING");
        assertThat(Base64.getDecoder().decode(envelope.path("payload").asText())).isEqualTo(invalid);
        assertThat(envelope.path("truncated").asBoolean()).isFalse();
    }
    @Test void quarantinesEachOverlongLabelButStoresItsExactLengthSibling() throws Exception {
        String prefix="x".repeat(512);
        var gauge=Gauge.newBuilder();
        for (String value:List.of(prefix+"A",prefix,prefix+"B")) {
            gauge.addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(1767225600123456789L).setAsInt(1)
                    .addAttributes(KeyValue.newBuilder().setKey("route").setValue(AnyValue.newBuilder().setStringValue(value))));
        }
        var payload=ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource())
                .addScopeMetrics(ScopeMetrics.newBuilder().addMetrics(Metric.newBuilder().setName("requests").setGauge(gauge)))).build().toByteArray();
        var records=List.of(new ConsumerRecord<String,byte[]>("otlp.metrics",0,2,null,payload));
        when(kafka.send(eq("otlp.metrics.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumer.metrics(records);
        verify(metrics).append(argThat(rows -> rows.size()==1 && prefix.equals(rows.getFirst().labels().get("route"))));
        var reasons=ArgumentCaptor.forClass(String.class);
        var keys=ArgumentCaptor.forClass(String.class);
        verify(kafka,times(2)).send(eq("otlp.metrics.invalid"),keys.capture(),reasons.capture());
        assertThat(keys.getAllValues()).containsExactly("otlp.metrics:0:2:0","otlp.metrics:0:2:2");
        for (String item:reasons.getAllValues()) assertThat(json.readTree(item).path("reason").asText()).isEqualTo("OTLP_ATTRIBUTES_TOO_LARGE");
    }
    @Test void histogramRejectionIsAtomicAndMustBeConfirmedBeforeStoringSiblings() {
        var point=HistogramDataPoint.newBuilder().setTimeUnixNano(1767225600123456789L).addBucketCounts(2);
        var histogram=Histogram.newBuilder().setAggregationTemporalityValue(2)
                .addDataPoints(point.setCount(3)).addDataPoints(point.setCount(2));
        var metric=Metric.newBuilder().setName("duration").setHistogram(histogram);
        var payload=ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource())
                .addScopeMetrics(ScopeMetrics.newBuilder().addMetrics(metric))).build().toByteArray();
        var records=List.of(new ConsumerRecord<String,byte[]>("otlp.metrics",0,3,null,payload));
        when(kafka.send(eq("otlp.metrics.invalid"),eq("otlp.metrics:0:3:0"),contains("OTLP_HISTOGRAM_INVALID")))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("unavailable")),CompletableFuture.completedFuture(null));
        assertThatThrownBy(() -> consumer.metrics(records)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(metrics);
        consumer.metrics(records);
        verify(metrics).append(argThat(rows -> rows.stream().map(MetricSample::name).toList().equals(List.of("duration.bucket","duration.count"))));
    }
    @Test void oneInvalidLogInAMixedBatchIsQuarantinedWithReasonWhileSiblingsAreStored() throws Exception {
        var valid=LogRecord.newBuilder().setTimeUnixNano(1767225600123456789L).setSeverityNumberValue(17).setBody(AnyValue.newBuilder().setStringValue("timeout"));
        var noSeverity=LogRecord.newBuilder().setTimeUnixNano(1767225600123456789L).setBody(AnyValue.newBuilder().setStringValue("no severity"));
        var other=LogRecord.newBuilder().setTimeUnixNano(1767225601123456789L).setSeverityNumberValue(9).setBody(AnyValue.newBuilder().setStringValue("fine"));
        byte[] payload=ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource())
                .addScopeLogs(ScopeLogs.newBuilder().addLogRecords(valid).addLogRecords(noSeverity).addLogRecords(other))).build().toByteArray();
        when(kafka.send(eq("otlp.logs.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumer.logs(List.of(new ConsumerRecord<String,byte[]>("otlp.logs",0,7,null,payload)));
        verify(logs).append(argThat(rows -> rows.size()==2 && rows.stream().map(LogEntry::message).allMatch(m -> m.contains("timeout") || m.contains("fine"))));
        var body=ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("otlp.logs.invalid"),eq("otlp.logs:0:7:1"),body.capture());
        assertThat(json.readTree(body.getValue()).path("reason").asText()).isEqualTo("OTLP_SEVERITY_INVALID");
    }
    private Span.Builder span(String name,int kind) {
        return Span.newBuilder().setTraceId(com.google.protobuf.ByteString.copyFrom(new byte[]{1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16}))
                .setSpanId(com.google.protobuf.ByteString.copyFrom(new byte[]{1,2,3,4,5,6,7,(byte)name.length()})).setName(name).setKindValue(kind)
                .setStartTimeUnixNano(1767225600123456789L).setEndTimeUnixNano(1767225600223456789L);
    }
    @Test void oneInvalidSpanInAMixedBatchIsQuarantinedWithReasonWhileSiblingsAreStored() throws Exception {
        byte[] payload=ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder().setResource(resource())
                .addScopeSpans(ScopeSpans.newBuilder().addSpans(span("a",2)).addSpans(span("bb",99)).addSpans(span("ccc",3)))).build().toByteArray();
        when(kafka.send(eq("otlp.spans.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumer.spans(List.of(new ConsumerRecord<String,byte[]>("otlp.spans",0,9,null,payload)));
        verify(spans).append(argThat(rows -> rows.size()==2 && rows.stream().map(TraceSpan::name).toList().equals(List.of("a","ccc"))));
        var body=ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("otlp.spans.invalid"),eq("otlp.spans:0:9:1"),body.capture());
        assertThat(json.readTree(body.getValue()).path("reason").asText()).isEqualTo("OTLP_SPAN_KIND_INVALID");
    }
    @Test void recordsFromTwoPartitionsInOnePollAreStoredInOneBatch() {
        var first=new ConsumerRecord<String,byte[]>("otlp.logs",0,1,null,log());
        var second=new ConsumerRecord<String,byte[]>("otlp.logs",1,1,null,logAt(1767225601123456789L));
        consumer.logs(List.of(first,second));
        verify(logs,times(1)).append(argThat(rows -> rows.size()==2));
    }
    @Test void clockReversedSpanIsQuarantinedWithItsReasonAndNeverStored() throws Exception {
        var reversed=span("bad",2).setEndTimeUnixNano(1767225600000000000L);
        byte[] payload=ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder().setResource(resource())
                .addScopeSpans(ScopeSpans.newBuilder().addSpans(reversed))).build().toByteArray();
        when(kafka.send(eq("otlp.spans.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumer.spans(List.of(new ConsumerRecord<String,byte[]>("otlp.spans",0,11,null,payload)));
        verify(spans).append(List.of());
        var body=ArgumentCaptor.forClass(String.class);
        verify(kafka).send(eq("otlp.spans.invalid"),eq("otlp.spans:0:11:0"),body.capture());
        assertThat(json.readTree(body.getValue()).path("reason").asText()).isEqualTo("INVALID_SPANS");
    }
    @Test void storageFailureEscapesWithoutPoisonQuarantine() {
        doThrow(new IllegalStateException("storage unavailable")).when(logs).append(anyList());
        assertThatThrownBy(() -> consumer.logs(List.of(new ConsumerRecord<>("otlp.logs",0,1,null,log())))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(kafka);
    }
    @Test void oversizeQuarantineIsBoundedAndExplicitlyMarkedAsTruncated() throws Exception {
        when(kafka.send(eq("otlp.logs.invalid"),anyString(),anyString())).thenReturn(CompletableFuture.completedFuture(null));
        consumer.logs(List.of(new ConsumerRecord<>("otlp.logs",0,3,null,new byte[OtlpValues.MAX_BYTES+1])));
        var body=ArgumentCaptor.forClass(String.class); verify(kafka).send(eq("otlp.logs.invalid"),eq("otlp.logs:0:3"),body.capture());
        var envelope=json.readTree(body.getValue());
        assertThat(envelope.path("truncated").asBoolean()).isTrue();
        assertThat(envelope.path("byteLength").asInt()).isEqualTo(OtlpValues.MAX_BYTES+1);
        assertThat(body.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThan(900000);
    }
    @Test void emptyProtocolRequestsContainNoInventedObservation() {
        consumer.metrics(List.of(new ConsumerRecord<>("otlp.metrics",0,1,null,new byte[0])));
        consumer.spans(List.of(new ConsumerRecord<>("otlp.spans",0,1,null,new byte[0])));
        verify(metrics).append(List.of()); verify(spans).append(List.of()); verifyNoInteractions(kafka);
    }
}
