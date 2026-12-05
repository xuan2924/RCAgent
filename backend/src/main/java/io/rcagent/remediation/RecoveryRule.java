package io.rcagent.remediation;

import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;

/**
 * One declarative recovery check: a ClickHouse metric aggregate must satisfy a threshold over the
 * independent observation window. Scenario knowledge lives here as data, never as verifier branches.
 */
public record RecoveryRule(
        String key,
        String metric,
        String service,
        MetricKind kind,
        MetricAggregation aggregation,
        Comparison comparison,
        double threshold,
        String instance,
        String labelKey,
        String labelValue) {
    /** The document describes the healthy condition; a rule is met only when it holds. */
    public enum Comparison {
        LT,
        LTE,
        GT,
        GTE
    }

    public boolean accepts(double value) {
        return switch (comparison) {
            case LT -> value < threshold;
            case LTE -> value <= threshold;
            case GT -> value > threshold;
            case GTE -> value >= threshold;
        };
    }

    public String effectiveService(String taskService) {
        return service == null || service.isBlank() ? taskService : service;
    }

    public boolean hasLabelFilter() {
        return labelKey != null && !labelKey.isBlank();
    }
}
