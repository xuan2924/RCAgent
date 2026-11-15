package io.rcagent.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.ByteString;
import io.opentelemetry.proto.common.v1.*;
import io.opentelemetry.proto.resource.v1.Resource;
import io.opentelemetry.proto.logs.v1.*;
import io.opentelemetry.proto.metrics.v1.*;
import io.opentelemetry.proto.trace.v1.*;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import org.junit.jupiter.api.Test;
import java.util.HexFormat;
import static org.assertj.core.api.Assertions.*;

class OtlpDecoderTest {
    private static final long TIME=1767225600123456789L;
    private final OtlpDecoder decoder=new OtlpDecoder(new ObjectMapper().findAndRegisterModules());
    private Resource resource() { return Resource.newBuilder().addAttributes(attribute("service.name","orders")).addAttributes(attribute("service.instance.id","one")).build(); }
    private KeyValue attribute(String key,String value) { return KeyValue.newBuilder().setKey(key).setValue(AnyValue.newBuilder().setStringValue(value)).build(); }
    @Test void mapsUtf8LogsWithRealTraceIdsAndStableRetryIdentity() throws Exception {
        String trace="0123456789abcdef0123456789abcdef";
        var record=LogRecord.newBuilder().setTimeUnixNano(TIME).setSeverityNumberValue(17).setBody(AnyValue.newBuilder().setStringValue("连接池超时 🚨"))
                .setTraceId(ByteString.copyFrom(HexFormat.of().parseHex(trace))).setSpanId(ByteString.copyFrom(HexFormat.of().parseHex("0123456789abcdef")));
        byte[] payload=ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource()).addScopeLogs(ScopeLogs.newBuilder().addLogRecords(record))).build().toByteArray();
        var first=decoder.logs(payload).getFirst();
        assertThat(first.message()).contains("连接池超时 🚨"); assertThat(first.traceId()).isEqualTo(trace); assertThat(first.severity()).isEqualTo("ERROR");
        assertThat(first.timestamp().toEpochMilli()).isEqualTo(1767225600123L);
        assertThat(decoder.logs(payload).getFirst().eventId()).isEqualTo(first.eventId());
    }
    @Test void mapsZeroAndCumulativeHistogramWithoutInventingRates() throws Exception {
        var gauge=Metric.newBuilder().setName("active").setUnit("1").setGauge(Gauge.newBuilder().addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(TIME).setAsDouble(0)));
        var histogram=Metric.newBuilder().setName("duration").setUnit("s").setHistogram(Histogram.newBuilder().setAggregationTemporalityValue(2)
                .addDataPoints(HistogramDataPoint.newBuilder().setTimeUnixNano(TIME).setCount(3).setSum(2.5).addExplicitBounds(1).addBucketCounts(2).addBucketCounts(1)));
        byte[] payload=ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource()).addScopeMetrics(ScopeMetrics.newBuilder().addMetrics(gauge).addMetrics(histogram))).build().toByteArray();
        var samples=decoder.metrics(payload);
        assertThat(samples).filteredOn(sample -> sample.name().equals("active")).extracting(MetricSample::value).containsExactly(0.0);
        assertThat(samples).filteredOn(sample -> sample.name().equals("duration.bucket")).extracting(MetricSample::value).containsExactly(2.0,3.0);
        assertThat(samples).filteredOn(sample -> sample.name().equals("duration.count")).allMatch(sample -> sample.kind()==MetricKind.COUNTER && sample.unit().equals("1"));
        assertThat(samples).filteredOn(sample -> sample.name().equals("duration.sum")).allMatch(sample -> sample.kind()==MetricKind.GAUGE && sample.unit().equals("s"));
    }
    @Test void rejectsDeltaSumsInsteadOfMislabelingThemAsCumulative() {
        byte[] payload=ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource()).addScopeMetrics(ScopeMetrics.newBuilder()
                .addMetrics(Metric.newBuilder().setName("requests").setUnit("1").setSum(Sum.newBuilder().setAggregationTemporalityValue(1).setIsMonotonic(true)
                        .addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(TIME).setAsInt(1)))))).build().toByteArray();
        assertThatThrownBy(() -> decoder.metrics(payload)).isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    private byte[] metric(Metric.Builder metric) {
        return ExportMetricsServiceRequest.newBuilder().addResourceMetrics(ResourceMetrics.newBuilder().setResource(resource())
                .addScopeMetrics(ScopeMetrics.newBuilder().addMetrics(metric))).build().toByteArray();
    }
    @Test void absenceIsNotZeroAndNoRecordedValueIsOmitted() throws Exception {
        var absent=NumberDataPoint.newBuilder().setTimeUnixNano(TIME);
        assertThatThrownBy(() -> decoder.metrics(metric(Metric.newBuilder().setName("missing").setGauge(Gauge.newBuilder().addDataPoints(absent)))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThat(decoder.metrics(metric(Metric.newBuilder().setName("missing").setGauge(Gauge.newBuilder().addDataPoints(absent.setFlags(1)))))).isEmpty();
    }
    @Test void rejectsIntegerRoundingAndLabelNormalizationCollisions() {
        var point=NumberDataPoint.newBuilder().setTimeUnixNano(TIME).setAsInt(9007199254740993L);
        assertThatThrownBy(() -> decoder.metrics(metric(Metric.newBuilder().setName("large").setGauge(Gauge.newBuilder().addDataPoints(point)))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        point.setAsInt(1).addAttributes(attribute("http.status","ok")).addAttributes(attribute("http_status","other"));
        assertThatThrownBy(() -> decoder.metrics(metric(Metric.newBuilder().setName("collision").setGauge(Gauge.newBuilder().addDataPoints(point)))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void histogramDoesNotInventAbsentSumOrDistribution() throws Exception {
        var samples=decoder.metrics(metric(Metric.newBuilder().setName("duration").setHistogram(Histogram.newBuilder().setAggregationTemporalityValue(2)
                .addDataPoints(HistogramDataPoint.newBuilder().setTimeUnixNano(TIME).setCount(3)))));
        assertThat(samples).extracting(MetricSample::name).containsExactly("duration.count");
        assertThat(samples.getFirst().labels()).containsEntry("otel_metric_type","histogram");
    }
    @Test void invalidHistogramTotalsAndUnsignedOverflowAreRejected() {
        var point=HistogramDataPoint.newBuilder().setTimeUnixNano(TIME).setCount(3).addBucketCounts(2);
        assertThatThrownBy(() -> decoder.metrics(metric(Metric.newBuilder().setName("duration").setHistogram(Histogram.newBuilder().setAggregationTemporalityValue(2).addDataPoints(point)))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        point.clearBucketCounts().setCount(-1L);
        assertThatThrownBy(() -> decoder.metrics(metric(Metric.newBuilder().setName("duration").setHistogram(Histogram.newBuilder().setAggregationTemporalityValue(2).addDataPoints(point)))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void expansionCannotExceedExistingBatchBudget() {
        var gauge=Gauge.newBuilder();
        for (int i=0;i<=500;i++) gauge.addDataPoints(NumberDataPoint.newBuilder().setTimeUnixNano(TIME+i).setAsInt(i));
        assertThatThrownBy(() -> decoder.metrics(metric(Metric.newBuilder().setName("too_many").setGauge(gauge))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void observedTimestampFallbackIsExplicitAndMissingIdentityIsRejected() throws Exception {
        var record=LogRecord.newBuilder().setObservedTimeUnixNano(TIME).setSeverityNumberValue(9).setBody(AnyValue.newBuilder().setStringValue("observed"));
        var request=ExportLogsServiceRequest.newBuilder().addResourceLogs(ResourceLogs.newBuilder().setResource(resource()).addScopeLogs(ScopeLogs.newBuilder().addLogRecords(record)));
        assertThat(decoder.logs(request.build().toByteArray()).getFirst().message()).contains("OBSERVED_TIME");
        request.getResourceLogsBuilder(0).clearResource();
        assertThatThrownBy(() -> decoder.logs(request.build().toByteArray())).isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void preservesSpanNanosecondsParentAndErrorStatus() throws Exception {
        byte[] payload=ExportTraceServiceRequest.newBuilder().addResourceSpans(ResourceSpans.newBuilder().setResource(resource()).addScopeSpans(ScopeSpans.newBuilder().addSpans(Span.newBuilder()
                .setTraceId(ByteString.copyFrom(HexFormat.of().parseHex("0123456789abcdef0123456789abcdef"))).setSpanId(ByteString.copyFrom(HexFormat.of().parseHex("0123456789abcdef")))
                .setName("checkout").setKindValue(2).setStartTimeUnixNano(TIME).setEndTimeUnixNano(TIME+1).setStatus(Status.newBuilder().setCodeValue(2).setMessage("timeout"))))).build().toByteArray();
        var span=decoder.spans(payload).getFirst();
        assertThat(span.start().getNano()).isEqualTo(123456789); assertThat(span.end().getNano()).isEqualTo(123456790);
        assertThat(span.parentSpanId()).isNull(); assertThat(span.status()).isEqualTo(SpanStatus.ERROR);
    }
}
