package io.rcagent.telemetry.logs;

import io.rcagent.telemetry.read.TelemetryTime;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import jakarta.validation.Validator;
import java.time.Duration;
import java.util.List;

@Service
public class LogQueries {
    public record Page(List<LogEntry> rows, boolean hasMore, Integer nextOffset, String state) {}
    private final LogStore store;
    private final Validator validator;
    public LogQueries(LogStore store,Validator validator) { this.store=store; this.validator=validator; }
    public List<LogStore.Pattern> patterns(LogQuery query) {
        validate(query);
        return store.patterns(query);
    }
    private void validate(LogQuery query) {
        boolean serviceMissing=query.service()==null || query.service().isBlank();
        if (!validator.validate(query).isEmpty() || serviceMissing && query.traceId()==null
                || !TelemetryTime.supported(query.start()) || !TelemetryTime.supportedEnd(query.end()) || query.start().getNano()%1000000!=0 || query.end().getNano()%1000000!=0 || !query.start().isBefore(query.end()) || Duration.between(query.start(),query.end()).compareTo(Duration.ofHours(24))>0)
            throw new BusinessException("INVALID_QUERY","查询范围须递增、最长 24 小时；未提供 service 时必须提供 traceId",HttpStatus.BAD_REQUEST);
    }
    public Page query(LogQuery query) {
        validate(query);
        var found=store.query(query);
        boolean more=found.size()>query.limit();
        var rows=List.copyOf(found.subList(0,Math.min(found.size(),query.limit())));
        return new Page(rows,more,more && query.offset()+query.limit()<=10000 ? query.offset()+query.limit() : null, rows.isEmpty()?"NO_DATA":"READY");
    }
}
