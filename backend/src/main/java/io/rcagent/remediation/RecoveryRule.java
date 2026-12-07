package io.rcagent.remediation;

import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;

import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.regex.Pattern;

/**
 * One declarative recovery check: a ClickHouse metric aggregate must satisfy a threshold over the
 * independent observation window. Scenario knowledge lives here as data, never as verifier branches.
 *
 * <p>A rule may be bound to the action that was dispatched and/or to a service name pattern; only
 * rules matching the current {@code (service, action)} pair are evaluated. {@code optional} means a
 * missing series is skipped instead of making the verdict inconclusive, because not every service
 * emits every standard metric. A violated optional rule still fails the check.
 */
public record RecoveryRule(
        String key,
        String metric,
        String service,
        String servicePattern,
        String action,
        boolean optional,
        MetricKind kind,
        MetricAggregation aggregation,
        Comparison comparison,
        double threshold,
        String instance,
        String labelKey,
        String labelValue) {

    /** The canonical constructor is the one configuration binding uses. */
    @ConstructorBinding
    public RecoveryRule {}

    /** Convenience constructor for unbound rules (all services, every action). */
    public RecoveryRule(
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
        this(
                key,
                metric,
                service,
                null,
                null,
                false,
                kind,
                aggregation,
                comparison,
                threshold,
                instance,
                labelKey,
                labelValue);
    }

    /** True when this rule applies to the given verification target. */
    public boolean matches(String targetService, String targetAction) {
        if (action != null
                && !action.isBlank()
                && (targetAction == null || !action.equals(targetAction))) {
            return false;
        }
        return servicePattern == null
                || servicePattern.isBlank()
                || (targetService != null
                        && Pattern.compile(servicePattern).matcher(targetService).matches());
    }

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
