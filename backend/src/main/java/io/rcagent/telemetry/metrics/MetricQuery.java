package io.rcagent.telemetry.metrics;

import jakarta.validation.constraints.*;
import java.time.Instant;

public record MetricQuery(@NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,
        @NotBlank @Pattern(regexp="[a-zA-Z_:][a-zA-Z0-9_.:]{0,127}") String name,@NotNull MetricKind kind,
        @Size(max=128) String instance,@NotNull Instant start,@NotNull Instant end,
        @NotNull MetricAggregation aggregation,@Min(1) @Max(3600) int bucketSeconds,@Min(1) @Max(2000) int limit,
        @Size(max=128) String labelKey,@Size(max=256) String labelValue) {
    public MetricQuery(String service,String name,MetricKind kind,String instance,Instant start,Instant end,
            MetricAggregation aggregation,int bucketSeconds,int limit) {
        this(service,name,kind,instance,start,end,aggregation,bucketSeconds,limit,null,null);
    }
}
