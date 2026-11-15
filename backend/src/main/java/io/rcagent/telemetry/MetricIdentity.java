package io.rcagent.telemetry;

import java.util.*;

public record MetricIdentity(String service,String instance,String name,MetricKind kind,String unit,Map<String,String> labels) {
    public MetricIdentity { labels=Collections.unmodifiableMap(new TreeMap<>(labels)); }
}
