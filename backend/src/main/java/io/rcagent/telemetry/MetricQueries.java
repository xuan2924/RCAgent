package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import java.time.*;
import java.util.*;

@Service
public class MetricQueries {
    public record Point(Instant timestamp,double value,long sampleCount,boolean partial) {}
    public record Series(MetricIdentity identity,List<Point> points) {}
    public record Result(List<Series> series,boolean truncated,String state,Instant start,Instant end,MetricAggregation aggregation,int bucketSeconds) {}
    private final MetricStore store;
    private final Validator validator;
    public MetricQueries(MetricStore store,Validator validator) { this.store=store; this.validator=validator; }
    public Result query(MetricQuery query) {
        validate(query);
        return project(query,store.query(query));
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
        if (!validator.validate(query).isEmpty() || !TelemetryTime.supported(query.start()) || !TelemetryTime.supportedEnd(query.end())
                || query.start().getNano()%1000000!=0 || query.end().getNano()%1000000!=0 || !query.start().isBefore(query.end())
                || Duration.between(query.start(),query.end()).compareTo(Duration.ofHours(24))>0)
            throw new BusinessException("INVALID_QUERY","指标查询须为毫秒精度、递增且最长 24 小时，每次最多 2000 点",HttpStatus.BAD_REQUEST);
        if (query.kind()==MetricKind.COUNTER && !Set.of(MetricAggregation.RAW,MetricAggregation.LAST).contains(query.aggregation()))
            throw new BusinessException("INVALID_AGGREGATION","累计计数仅支持 RAW/LAST；不能直接平均、求和或假造速率",HttpStatus.BAD_REQUEST);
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
