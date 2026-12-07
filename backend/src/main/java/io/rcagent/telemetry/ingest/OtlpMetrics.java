package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricSample;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.metrics.v1.*;
import io.rcagent.common.BusinessException;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.math.BigInteger;
import java.time.Instant;
import java.util.*;
import static io.rcagent.telemetry.ingest.OtlpValues.*;

/** Scalar projections only: no invented rates, quantiles, or absent samples. */
final class OtlpMetrics {
    private static final long MAX_EXACT_INTEGER=9007199254740992L;
    private final OtlpValues values;
    OtlpMetrics(OtlpValues values) { this.values=values; }
    List<MetricSample> decode(ExportMetricsServiceRequest request, Consumer<List<MetricSample>> validate,
                              BiConsumer<Integer,BusinessException> reject) {
        var result=new ArrayList<MetricSample>();
        int ordinal=0, rejected=0;
        for (var resource:request.getResourceMetricsList()) {
            if (resource.getScopeMetricsList().stream().allMatch(scope -> scope.getMetricsCount()==0)) continue;
            var identity=resourceIdentity(resource);
            for (var scope:resource.getScopeMetricsList()) for (var metric:scope.getMetricsList()) {
                int count=switch(metric.getDataCase()) {
                    case GAUGE -> metric.getGauge().getDataPointsCount();
                    case SUM -> metric.getSum().getDataPointsCount();
                    case HISTOGRAM -> metric.getHistogram().getDataPointsCount();
                    case EXPONENTIAL_HISTOGRAM -> metric.getExponentialHistogram().getDataPointsCount();
                    case SUMMARY -> metric.getSummary().getDataPointsCount();
                    default -> 1; // malformed metric with no data field
                };
                for (int i=0;i<count;i++,ordinal++) {
                    var pointRows=new ArrayList<MetricSample>();
                    try {
                        project(pointRows,identity.get(),scope,metric,i);
                        if (!pointRows.isEmpty()) validate.accept(pointRows);
                    } catch (BusinessException invalid) {
                        checkBudget(result.size(),++rejected);
                        reject.accept(ordinal,invalid);
                        continue;
                    }
                    // Commit a complete datapoint only. Keep the overall expansion budget per Kafka record.
                    checkBudget(result.size()+pointRows.size(),rejected);
                    result.addAll(pointRows);
                }
            }
        }
        return List.copyOf(result);
    }
    private void checkBudget(int accepted,int rejected) {
        if (accepted+rejected>MAX_ITEMS) throw invalid("OTLP_EXPANSION_LIMIT","每条消息的投影与隔离记录总数不可超过 "+MAX_ITEMS);
    }
    private Supplier<Identity> resourceIdentity(ResourceMetrics resource) {
        try {
            var identity=values.identity(resource.getResource());
            return () -> identity;
        } catch (BusinessException invalid) {
            return () -> { throw invalid; };
        }
    }
    private void project(List<MetricSample> rows,Identity identity,ScopeMetrics scope,Metric metric,int index) {
        String name=metric.getName(),unit=metric.getUnit();
        switch(metric.getDataCase()) {
            case GAUGE -> number(rows,identity,scope,name,unit,MetricKind.GAUGE,"gauge",metric.getGauge().getDataPoints(index));
            case SUM -> {
                var sum=metric.getSum();
                cumulative(sum.getAggregationTemporalityValue());
                number(rows,identity,scope,name,unit,sum.getIsMonotonic()?MetricKind.COUNTER:MetricKind.GAUGE,"sum",sum.getDataPoints(index));
            }
            case HISTOGRAM -> {
                cumulative(metric.getHistogram().getAggregationTemporalityValue());
                var point=metric.getHistogram().getDataPoints(index);
                if ((point.getFlags()&1)==0) histogram(rows,identity,scope,name,unit,point);
            }
            case SUMMARY -> summary(rows,identity,scope,name,unit,metric.getSummary().getDataPoints(index));
            default -> throw invalid("OTLP_METRIC_UNSUPPORTED","仅支持 Gauge、累计 Sum、累计显式桶 Histogram 与 Summary");
        }
    }
    private void cumulative(int temporality) {
        if (temporality!=2) throw invalid("OTLP_TEMPORALITY_UNSUPPORTED","不将 delta 或未知时态解释为累计值");
    }
    private void number(List<MetricSample> output,Identity identity,ScopeMetrics scope,String name,String unit,MetricKind kind,String sourceType,NumberDataPoint point) {
        if ((point.getFlags()&1)!=0) return;
        double value=switch(point.getValueCase()) {
            case AS_DOUBLE -> point.getAsDouble();
            case AS_INT -> {
                long number=point.getAsInt();
                if (number < -MAX_EXACT_INTEGER || number>MAX_EXACT_INTEGER) throw invalid("OTLP_INTEGER_PRECISION","整数超出 Float64 精确整数范围");
                yield (double)number;
            }
            default -> throw invalid("OTLP_NUMBER_MISSING","缺失指标值不能替换为零");
        };
        var labels=values.attributes(point.getAttributesList(),true); unique(labels,"otel_metric_type",sourceType); unique(labels,"otel_source_unit",unit);
        values.resource(identity,labels,true); values.scope(labels,scope.getScope(),scope.getSchemaUrl(),true);
        sample(output,identity,name,unit,kind,time(point.getTimeUnixNano(),false),labels,value);
    }
    private void histogram(List<MetricSample> output,Identity identity,ScopeMetrics scope,String name,String unit,HistogramDataPoint point) {
        Instant time=time(point.getTimeUnixNano(),false);
        var labels=values.attributes(point.getAttributesList(),true); unique(labels,"otel_metric_type","histogram"); unique(labels,"otel_source_unit",unit);
        values.resource(identity,labels,true); values.scope(labels,scope.getScope(),scope.getSchemaUrl(),true);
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
    /** Summary already carries server-computed quantiles; project them as gauges instead of discarding the datapoint. */
    private void summary(List<MetricSample> output,Identity identity,ScopeMetrics scope,String name,String unit,SummaryDataPoint point) {
        Instant time=time(point.getTimeUnixNano(),false);
        var labels=values.attributes(point.getAttributesList(),true); unique(labels,"otel_metric_type","summary"); unique(labels,"otel_source_unit",unit);
        values.resource(identity,labels,true); values.scope(labels,scope.getScope(),scope.getSchemaUrl(),true);
        sample(output,identity,name+".count","1",MetricKind.COUNTER,time,labels,exactCount(unsigned(point.getCount())));
        sample(output,identity,name+".sum",unit,MetricKind.GAUGE,time,labels,point.getSum());
        for (var quantile:point.getQuantileValuesList()) {
            if (!Double.isFinite(quantile.getQuantile()) || quantile.getQuantile()<0 || quantile.getQuantile()>1)
                throw invalid("OTLP_SUMMARY_INVALID","Summary 分位点必须位于 0–1");
            var quantileLabels=new TreeMap<>(labels); unique(quantileLabels,"quantile",Double.toString(quantile.getQuantile()));
            sample(output,identity,name+".quantile","1",MetricKind.GAUGE,time,quantileLabels,quantile.getValue());
        }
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
