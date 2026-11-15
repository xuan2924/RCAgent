package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import java.time.*;
import java.util.List;

@Service
public class TraceQueries {
    public record SearchResult(List<TraceMatch> traces,boolean truncated,String state,Instant start,Instant end,String source) {
        @com.fasterxml.jackson.annotation.JsonProperty("traceCoverage")
        public TraceCoverage traceCoverage() { return TraceCoverage.unknown(); }
    }
    private final SpanStore store;
    private final Validator validator;
    public TraceQueries(SpanStore store,Validator validator) { this.store=store; this.validator=validator; }
    public TraceView trace(TraceWindow query) {
        validate(query,query.start(),query.end());
        return TraceAssembly.assemble(query,store.trace(query));
    }
    public SearchResult search(TraceSearch query) {
        validate(query,query.start(),query.end());
        var rows=store.search(query);
        return new SearchResult(List.copyOf(rows.subList(0,Math.min(rows.size(),query.limit()))),rows.size()>query.limit(),rows.isEmpty()?"NO_DATA":"READY",query.start(),query.end(),"CLICKHOUSE");
    }
    private void validate(Object query,Instant start,Instant end) {
        if (!validator.validate(query).isEmpty() || !TelemetryTime.supported(start) || !TelemetryTime.supportedEnd(end)
                || !start.isBefore(end) || Duration.between(start,end).compareTo(Duration.ofHours(24))>0)
            throw new BusinessException("INVALID_QUERY","Trace 查询要求合法标识、递增且最长 24 小时的窗口及有界筛选条件",HttpStatus.BAD_REQUEST);
    }
}
