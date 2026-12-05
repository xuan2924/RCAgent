package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.logs.LogQueries;
import io.rcagent.telemetry.logs.LogQuery;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.read.TelemetryTime;
import io.rcagent.telemetry.traces.TraceId;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import java.time.*;
import java.util.List;

@Service
public class SignalCorrelation {
    public record LogAssociation(String method,String state,LogQueries.Page page) {}
    public record MetricAssociation(String method,String state,MetricQueries.Result result) {}
    public record ContextLog(LogEntry entry,String relation) {}
    public record Result(LogAssociation linkedLogs,List<ContextLog> timeContext,String timeContextState,boolean contextTruncated,
            MetricAssociation metrics,Instant start,Instant end,String source,String consistency) {}
    private final LogQueries logs;
    private final MetricQueries metrics;
    private final Validator validator;
    public SignalCorrelation(LogQueries logs,MetricQueries metrics,Validator validator) { this.logs=logs; this.metrics=metrics; this.validator=validator; }
    public Result query(CorrelationQuery query) {
        if (!validator.validate(query).isEmpty() || !TelemetryTime.supported(query.start()) || !TelemetryTime.supportedEnd(query.end())
                || query.start().getNano()%1000000!=0 || query.end().getNano()%1000000!=0 || !query.start().isBefore(query.end())
                || Duration.between(query.start(),query.end()).compareTo(Duration.ofHours(24))>0)
            throw new BusinessException("INVALID_QUERY","关联查询须为合法服务、毫秒精度且最长 24 小时的递增窗口",HttpStatus.BAD_REQUEST);
        var linked=new LogAssociation("TRACE_ID","NOT_REQUESTED",null);
        if (query.traceId()!=null) {
            var page=logs.query(logQuery(query,query.traceId()));
            linked=new LogAssociation("TRACE_ID",page.state(),page);
        }
        var context=logs.query(logQuery(query,null));
        var classified=context.rows().stream().map(log -> new ContextLog(log,relation(log,query.traceId()))).toList();
        var associatedMetrics=new MetricAssociation("SERVICE_INSTANCE_TIME","NOT_REQUESTED",null);
        if (query.metricName()!=null) {
            var result=metrics.query(new MetricQuery(query.service(),query.metricName(),query.metricKind(),query.instance(),query.start(),query.end(),MetricAggregation.RAW,60,500));
            associatedMetrics=new MetricAssociation("SERVICE_INSTANCE_TIME",result.state(),result);
        }
        return new Result(linked,classified,context.state(),context.hasMore(),associatedMetrics,query.start(),query.end(),"CLICKHOUSE","INDEPENDENT_QUERIES");
    }
    private String relation(LogEntry log,String target) {
        if (log.traceId()==null) return "UNLINKED";
        if (!TraceId.valid(log.traceId())) return "INVALID_TRACE_ID";
        if (target==null) return "HAS_TRACE_ID";
        return log.traceId().equals(target)?"TRACE_ID":"OTHER_TRACE";
    }
    private LogQuery logQuery(CorrelationQuery query,String traceId) {
        return new LogQuery(query.service(),query.instance(),query.start(),query.end(),null,traceId,100,0);
    }
}
