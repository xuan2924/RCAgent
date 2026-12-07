package io.rcagent.telemetry.metrics;

import io.rcagent.telemetry.read.TelemetryTime;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.*;
import java.util.*;

@Service
public class MetricQueries {
    @Schema(name = "MetricPoint")
    public record Point(@Schema(requiredMode = REQUIRED) Instant timestamp,@Schema(requiredMode = REQUIRED) double value,
            @Schema(requiredMode = REQUIRED) long sampleCount,@Schema(requiredMode = REQUIRED) boolean partial) {}
    @Schema(name = "MetricSeries")
    public record Series(@Schema(requiredMode = REQUIRED) MetricIdentity identity,@Schema(requiredMode = REQUIRED) List<Point> points) {}
    @Schema(name = "MetricResult")
    public record Result(@Schema(requiredMode = REQUIRED) List<Series> series,@Schema(requiredMode = REQUIRED) boolean truncated,
            @Schema(requiredMode = REQUIRED, allowableValues = {"NO_DATA", "READY"}) String state,
            @Schema(requiredMode = REQUIRED) Instant start,@Schema(requiredMode = REQUIRED) Instant end,
            @Schema(requiredMode = REQUIRED) MetricAggregation aggregation,@Schema(requiredMode = REQUIRED) int bucketSeconds) {}
    private final MetricStore store;
    private final Validator validator;
    public MetricQueries(MetricStore store,Validator validator) { this.store=store; this.validator=validator; }
    public Result query(MetricQuery query) {
        validate(query);
        return project(query,store.query(query));
    }
    public record CounterChange(MetricIdentity identity,Double increase,Double rate,int resets,int samples) {}
    public List<CounterChange> counterChanges(MetricQuery query) {
        if(query.kind()!=MetricKind.COUNTER || query.aggregation()!=MetricAggregation.RAW)
            throw new BusinessException("INVALID_AGGREGATION","速率需要累计计数原始样本",HttpStatus.BAD_REQUEST);
        return store.counterChanges(query);
    }
    /** Reset-aware counter analysis of an already projected result; callers must supply RAW counters. */
    public List<CounterChange> counterChanges(Result result) {
        if(result.truncated()) throw new BusinessException("METRIC_ANALYSIS_TRUNCATED","样本不完整，请缩小窗口",HttpStatus.UNPROCESSABLE_ENTITY);
        return result.series().stream().map(series -> MetricAnalysis.counterChange(series.identity(),
                series.points().stream().map(point -> new MetricObservation(point.timestamp(),series.identity(),point.value(),point.sampleCount())).toList())).toList();
    }
    public record Quantiles(MetricIdentity identity,Double p50,Double p95,Double p99) {}
    public List<Quantiles> histogramQuantiles(MetricQuery query) {
        if(!query.name().endsWith(".bucket")) throw new BusinessException("INVALID_QUERY","分位数需要.bucket累计桶",HttpStatus.BAD_REQUEST);
        if(query.kind()!=MetricKind.COUNTER || query.aggregation()!=MetricAggregation.RAW)
            throw new BusinessException("INVALID_AGGREGATION","分位数需要累计桶原始样本",HttpStatus.BAD_REQUEST);
        return store.histogramQuantiles(query);
    }
    public record Baseline(Object current,Object baseline,String semantics) {}
    public Baseline compareBaseline(MetricQuery query) { return compareBaseline(query,null); }
    /** {@code offset} null compares the immediately preceding window; 24h compares the same window one day earlier. */
    public Baseline compareBaseline(MetricQuery query,Duration offset) {
        var duration=Duration.between(query.start(),query.end());
        Instant baselineStart=offset==null?query.start().minus(duration):query.start().minus(offset);
        Instant baselineEnd=offset==null?query.start():query.end().minus(offset);
        var before=new MetricQuery(query.service(),query.name(),query.kind(),query.instance(),baselineStart,
                baselineEnd,query.aggregation(),query.bucketSeconds(),query.limit(),query.labelKey(),query.labelValue(),
                query.labelFilters(),query.acrossInstances());
        if(query.kind()==MetricKind.COUNTER)
            return new Baseline(counterChanges(query),counterChanges(before),"Observed reset-aware rate; no extrapolation across missing boundaries");
        return new Baseline(means(query),means(before),"GAUGE sample means; compare matching full series identities, absent data is not zero");
    }
    public record GaugeMean(MetricIdentity identity,double mean,int samples) {}
    private List<GaugeMean> means(MetricQuery query) {
        if(query.aggregation()!=MetricAggregation.RAW) throw new BusinessException("INVALID_AGGREGATION","基线需要原始样本",HttpStatus.BAD_REQUEST);
        return store.gaugeMeans(query);
    }
    public List<Result> queryBatch(List<MetricQuery> queries) {
        if (queries==null || queries.isEmpty() || queries.size()>10) throw new BusinessException("INVALID_QUERY_BATCH","批量指标查询上限10组",HttpStatus.BAD_REQUEST);
        queries.forEach(this::validate);
        var results=store.queryBatch(List.copyOf(queries));
        if(results.size()!=queries.size()) throw new BusinessException("METRIC_DATA_INVALID","批量指标查询响应不完整",HttpStatus.BAD_GATEWAY);
        var projected=new ArrayList<Result>();
        for(int i=0;i<queries.size();i++) projected.add(project(queries.get(i),results.get(i)));
        return List.copyOf(projected);
    }
    private void validate(MetricQuery query) {
        boolean hasKey=query.labelKey()!=null && !query.labelKey().isBlank();
        boolean hasVal=query.labelValue()!=null && !query.labelValue().isBlank();
        if (hasKey!=hasVal || (hasKey && !query.labelKey().matches("[a-zA-Z0-9._:-]{1,128}")))
            throw new BusinessException("INVALID_QUERY","标签筛选必须成对提供合法的 labelKey 与 labelValue",HttpStatus.BAD_REQUEST);
        if (!validator.validate(query).isEmpty() || !TelemetryTime.supported(query.start()) || !TelemetryTime.supportedEnd(query.end())
                || query.start().getNano()%1000000!=0 || query.end().getNano()%1000000!=0 || !query.start().isBefore(query.end())
                || Duration.between(query.start(),query.end()).compareTo(Duration.ofHours(24))>0)
            throw new BusinessException("INVALID_QUERY","指标查询须为毫秒精度、递增且最长 24 小时，每次最多 2000 点",HttpStatus.BAD_REQUEST);
        if (query.kind()==MetricKind.COUNTER && !Set.of(MetricAggregation.RAW,MetricAggregation.LAST).contains(query.aggregation()))
            throw new BusinessException("INVALID_AGGREGATION","累计计数仅支持 RAW/LAST；不能直接平均、求和或假造速率",HttpStatus.BAD_REQUEST);
        if (query.kind()==MetricKind.COUNTER && query.acrossInstances())
            throw new BusinessException("INVALID_AGGREGATION","累计计数不可跨实例合并：不同实例的计费原点不同",HttpStatus.BAD_REQUEST);
        if (query.acrossInstances() && query.aggregation()==MetricAggregation.RAW)
            throw new BusinessException("INVALID_AGGREGATION","跨实例查询必须选择 AVG/MIN/MAX/SUM 聚合",HttpStatus.BAD_REQUEST);
        if (query.acrossInstances() && query.aggregation()==MetricAggregation.LAST)
            throw new BusinessException("INVALID_AGGREGATION","跨实例聚合不支持 LAST，请显式选择 AVG/MIN/MAX/SUM",HttpStatus.BAD_REQUEST);
        if (query.aggregation()==MetricAggregation.SUM && (!query.acrossInstances() || query.kind()!=MetricKind.GAUGE))
            throw new BusinessException("INVALID_AGGREGATION","SUM 仅用于 GAUGE 的跨实例聚合",HttpStatus.BAD_REQUEST);
    }
    private Result project(MetricQuery query,List<MetricObservation> observations) {
        var grouped=new LinkedHashMap<MetricIdentity,List<Point>>();
        for (var observation:observations.subList(0,Math.min(query.limit(),observations.size()))) {
            boolean partial=query.aggregation()!=MetricAggregation.RAW && (observation.timestamp().isBefore(query.start())
                    || observation.timestamp().plusSeconds(query.bucketSeconds()).isAfter(query.end()));
            grouped.computeIfAbsent(observation.identity(),key -> new ArrayList<>())
                    .add(new Point(observation.timestamp(),observation.value(),observation.sampleCount(),partial));
        }
        var series=grouped.entrySet().stream().map(entry -> new Series(entry.getKey(),List.copyOf(entry.getValue()))).toList();
        return new Result(series,observations.size()>query.limit(),series.isEmpty()?"NO_DATA":"READY",query.start(),query.end(),query.aggregation(),query.bucketSeconds());
    }
}
