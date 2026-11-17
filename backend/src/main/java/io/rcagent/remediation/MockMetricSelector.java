package io.rcagent.remediation;

import io.rcagent.telemetry.*;

import java.util.*;

/** Encapsulates the Mock source's OTLP projection contract. */
public final class MockMetricSelector {
    private MockMetricSelector() {}

    public static Map<String, String> labels(
            MetricKind kind, String unit, Map<String, String> attributes) {
        var labels = new TreeMap<>(attributes);
        // Original keys distinguish e.g. a.b from a_b after label normalization.
        labels.put("otel_attribute_keys", OtlpAttributeIdentity.digest(attributes.keySet()));
        labels.put("otel_metric_type", kind == MetricKind.COUNTER ? "sum" : "gauge");
        labels.put("otel_source_unit", unit);
        labels.put("otel_scope_name", "rcagent.mock");
        labels.put("otel_scope_version", "v0");
        return labels;
    }
}
