package io.rcagent.telemetry.traces;

import jakarta.validation.constraints.*;
import java.time.Instant;

/** Trace search filters errors and slow operations server-side so healthy traffic cannot drown them. */
public record TraceSearch(@NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,@Size(max=128) String instance,
        @NotNull Instant start,@NotNull Instant end,@Size(max=200) String keyword,@Min(1) @Max(100) int limit,
        SpanStatus status,@Min(0) @Max(86400000) Integer minDurationMs,@Size(max=256) String operationName) {
    public TraceSearch(String service,String instance,Instant start,Instant end,String keyword,int limit) {
        this(service,instance,start,end,keyword,limit,null,null,null);
    }
}
