package io.rcagent.telemetry;

import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.metrics.v1.*;
import java.math.BigInteger;
import java.time.Instant;
import java.util.*;
import static io.rcagent.telemetry.OtlpValues.*;

/** Scalar projections only: no invented rates, quantiles, or absent samples. */
final class OtlpMetrics {
    private static final long MAX_EXACT_INTEGER=9007199254740992L;
    private final OtlpValues values;
    OtlpMetrics(OtlpValues values) { this.values=values; }
    List<MetricSample> decode(ExportMetricsServiceRequest request) {
        var result=new ArrayList<MetricSample>();
        for (var resource:request.getResourceMetricsList()) {
            if (resource.getScopeMetricsList().stream().allMatch(scope -> scope.getMetricsCount()==0)) continue;
            var identity=values.identity(resource.getResource());
            for (var scope:resource.getScopeMetricsList()) for (var metric:scope.getMetricsList()) {
                String unit=metric.getUnit();
                switch(metric.getDataCase()) {
                    case GAUGE -> numbers(result,identity,scope,metric.getName(),unit,MetricKind.GAUGE,"gauge",metric.getGauge().getDataPointsList());
                    case SUM -> {
                        cumulative(metric.getSum().getAggregationTemporalityValue());
                        numbers(result,identity,scope,metric.getName(),unit,metric.getSum().getIsMonotonic()?MetricKind.COUNTER:MetricKind.GAUGE,"sum",metric.getSum().getDataPointsList());
                    }
                    case HISTOGRAM -> {
                        cumulative(metric.getHistogram().getAggregationTemporalityValue());
                        for (var point:metric.getHistogram().getDataPointsList()) if ((point.getFlags()&1)==0) histogram(result,identity,scope,metric.getName(),unit,point);
                    }
                    default -> throw invalid("OTLP_METRIC_UNSUPPORTED","仅支持 Gauge、累计 Sum 与累计显式桶 Histogram");
                }
            }
        }
        return List.copyOf(result);
    }
    private void cumulative(int temporality) {
        if (temporality!=2) throw invalid("OTLP_TEMPORALITY_UNSUPPORTED","不将 delta 或未知时态解释为累计值");
    }
    private void numbers(List<MetricSample> output,Identity identity,ScopeMetrics scope,String name,String unit,MetricKind kind,String sourceType,List<NumberDataPoint> points) {
        for (var point:points) {
            if ((point.getFlags()&1)!=0) continue;
            double value=switch(point.getValueCase()) {
                case AS_DOUBLE -> point.getAsDouble();
                case AS_INT -> {
                    long number=point.getAsInt();
                    if (number < -MAX_EXACT_INTEGER || number>MAX_EXACT_INTEGER) throw invalid("OTLP_INTEGER_PRECISION","整数超出 Float64 精确整数范围");
                    yield (double)number;
                }
                default -> throw invalid("OTLP_NUMBER_MISSING","缺失指标值不能替换为零");
            };
            var labels=values.attributes(point.getAttributesList(),true); unique(labels,"otel_metric_type",sourceType); unique(labels,"otel_source_unit",unit); values.scope(labels,scope.getScope(),scope.getSchemaUrl(),true);
            sample(output,identity,name,unit,kind,time(point.getTimeUnixNano(),false),labels,value);
        }
    }
    private void histogram(List<MetricSample> output,Identity identity,ScopeMetrics scope,String name,String unit,HistogramDataPoint point) {
        Instant time=time(point.getTimeUnixNano(),false);
        var labels=values.attributes(point.getAttributesList(),true); unique(labels,"otel_metric_type","histogram"); unique(labels,"otel_source_unit",unit); values.scope(labels,scope.getScope(),scope.getSchemaUrl(),true);
        BigInteger count=unsigned(point.getCount());
        double countValue=exactCount(count);
        boolean buckets=point.getBucketCountsCount()!=0;
        if (buckets && point.getBucketCountsCount()!=point.getExplicitBoundsCount()+1 || !buckets && point.getExplicitBoundsCount()!=0)
            throw invalid("OTLP_HISTOGRAM_INVALID","桶数与边界不一致");
        double previous=Double.NEGATIVE_INFINITY;
        for (double bound:point.getExplicitBoundsList()) {
            if (!Double.isFinite(bound) || bound<=previous) throw invalid("OTLP_HISTOGRAM_INVALID","边界必须有限且严格递增");
            previous=bound;
        }
        if (buckets) {
            BigInteger total=BigInteger.ZERO;
            for (int i=0;i<point.getBucketCountsCount();i++) {
                total=total.add(unsigned(point.getBucketCounts(i)));
                var bucketLabels=new TreeMap<>(labels); unique(bucketLabels,"le",i==point.getExplicitBoundsCount()?"+Inf":Double.toString(point.getExplicitBounds(i)));
                sample(output,identity,name+".bucket","1",MetricKind.COUNTER,time,bucketLabels,exactCount(total));
            }
            if (!total.equals(count)) throw invalid("OTLP_HISTOGRAM_INVALID","桶计数总和与 count 不一致");
        }
        sample(output,identity,name+".count","1",MetricKind.COUNTER,time,labels,countValue);
        // Histogram observations may be negative: cumulative sum is not assumed monotonic.
        if (point.hasSum()) sample(output,identity,name+".sum",unit,MetricKind.GAUGE,time,labels,point.getSum());
    }
    private BigInteger unsigned(long value) { return new BigInteger(Long.toUnsignedString(value)); }
    private double exactCount(BigInteger value) {
        if (value.compareTo(BigInteger.valueOf(MAX_EXACT_INTEGER))>0) throw invalid("OTLP_INTEGER_PRECISION","计数超出 Float64 精确整数范围");
        return value.doubleValue();
    }
    private void sample(List<MetricSample> output,Identity identity,String name,String unit,MetricKind kind,Instant time,Map<String,String> labels,double value) {
        if (!Double.isFinite(value) || kind==MetricKind.COUNTER && value<0) throw invalid("OTLP_NUMBER_INVALID","指标必须有限；累计计数不可为负");
        if (!MetricIngestion.safeLabels(labels)) throw invalid("OTLP_LABEL_INVALID","指标标签超出边界或包含高基数标识");
        unit=unit.isEmpty()?"unspecified":unit;
        UUID event=values.identity("otlp-metric-v1",identity.service(),identity.instance(),name,unit,kind.name(),time.toString(),labels,value);
        add(output,new MetricSample(event,time.truncatedTo(java.time.temporal.ChronoUnit.MILLIS),identity.service(),identity.instance(),name,kind,unit,labels,value));
    }
}
