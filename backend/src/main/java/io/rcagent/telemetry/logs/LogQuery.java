package io.rcagent.telemetry.logs;

import io.rcagent.telemetry.traces.TraceId;
import jakarta.validation.constraints.*;
import java.time.Instant;

/** {@code service} is optional only when {@code traceId} is supplied, which queries the whole cross-service trace. */
public record LogQuery(@Size(max=128) @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,
        @Size(max=128) String instance, @NotNull Instant start, @NotNull Instant end,
        @Size(max=256) String keyword, @Pattern(regexp=TraceId.PATTERN) String traceId,
        @Min(1) @Max(200) int limit, @Min(0) @Max(10000) int offset,
        @Pattern(regexp="TRACE|DEBUG|INFO|WARN|ERROR|FATAL") String severity) {
    public LogQuery(String service,String instance,Instant start,Instant end,String keyword,String traceId,int limit,int offset) {
        this(service,instance,start,end,keyword,traceId,limit,offset,null);
    }
}
