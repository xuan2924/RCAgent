package io.rcagent.telemetry.metrics;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.Map;

/** A bounded metric selection. Multiple label filters and cross-instance aggregation are applied server-side. */
public record MetricQuery(@NotBlank @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String service,
        @NotBlank @Pattern(regexp="[a-zA-Z_:][a-zA-Z0-9_.:]{0,127}") String name,@NotNull MetricKind kind,
        @Size(max=128) String instance,@NotNull Instant start,@NotNull Instant end,
        @NotNull MetricAggregation aggregation,@Min(1) @Max(3600) int bucketSeconds,@Min(1) @Max(2000) int limit,
        @Size(max=128) String labelKey,@Size(max=256) String labelValue,
        @Size(max=8) Map<@NotBlank @Size(max=128) @Pattern(regexp="[a-zA-Z0-9._:-]{1,128}") String,
                @NotNull @Size(max=256) String> labelFilters,
        boolean acrossInstances) {
    public MetricQuery {
        labelFilters=labelFilters==null?Map.of():Map.copyOf(labelFilters);
    }
    public MetricQuery(String service,String name,MetricKind kind,String instance,Instant start,Instant end,
            MetricAggregation aggregation,int bucketSeconds,int limit) {
        this(service,name,kind,instance,start,end,aggregation,bucketSeconds,limit,null,null,Map.of(),false);
    }
    public MetricQuery(String service,String name,MetricKind kind,String instance,Instant start,Instant end,
            MetricAggregation aggregation,int bucketSeconds,int limit,String labelKey,String labelValue) {
        this(service,name,kind,instance,start,end,aggregation,bucketSeconds,limit,labelKey,labelValue,Map.of(),false);
    }
    public MetricQuery withLabelFilters(Map<String,String> filters) {
        return new MetricQuery(service,name,kind,instance,start,end,aggregation,bucketSeconds,limit,labelKey,labelValue,filters,acrossInstances);
    }
    public MetricQuery acrossInstances(boolean across) {
        return new MetricQuery(service,name,kind,instance,start,end,aggregation,bucketSeconds,limit,labelKey,labelValue,labelFilters,across);
    }
}
