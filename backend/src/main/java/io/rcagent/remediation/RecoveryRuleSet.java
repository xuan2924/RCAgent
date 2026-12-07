package io.rcagent.remediation;

import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates the declarative rule document once at startup. Every rejection names the offending rule
 * and field, so a new scenario is added by editing configuration rather than verifier code.
 */
@Component
public class RecoveryRuleSet {
    private static final Pattern KEY = Pattern.compile("[a-zA-Z0-9._:-]{1,128}");
    private static final Pattern METRIC = Pattern.compile("[a-zA-Z_:][a-zA-Z0-9_.:]{0,127}");
    private static final Pattern SERVICE = Pattern.compile("[a-zA-Z0-9._:-]{1,128}");
    private static final Pattern SERVICE_PATTERN = Pattern.compile(".{1,200}");
    private static final Pattern ACTION = Pattern.compile("[A-Z][A-Z0-9_]{2,63}");
    private static final Pattern LABEL_KEY = Pattern.compile("[a-zA-Z0-9._:-]{1,128}");
    private static final int MAX_LABEL_VALUE = 256;
    private static final int MAX_RULES = 50;
    private static final Set<MetricAggregation> GAUGE_AGGREGATIONS =
            Set.of(
                    MetricAggregation.AVG,
                    MetricAggregation.MIN,
                    MetricAggregation.MAX,
                    MetricAggregation.LAST);

    private final String key;
    private final List<RecoveryRule> rules;

    public RecoveryRuleSet(RecoveryProperties properties) {
        List<String> errors = validate(properties);
        if (!errors.isEmpty()) {
            throw new IllegalStateException(
                    "Invalid recovery verification rules: " + String.join("; ", errors));
        }
        this.key = properties.ruleSetKey();
        this.rules = List.copyOf(properties.rules());
    }

    public String key() {
        return key;
    }

    public List<RecoveryRule> rules() {
        return rules;
    }

    private static List<String> validate(RecoveryProperties properties) {
        var errors = new ArrayList<String>();
        if (properties == null) {
            errors.add("configuration is missing");
            return errors;
        }
        if (properties.ruleSetKey() == null || !KEY.matcher(properties.ruleSetKey()).matches()) {
            errors.add("ruleSetKey must match " + KEY.pattern());
        }
        if (properties.initialDelaySeconds() < 0 || properties.initialDelaySeconds() > 3600) {
            errors.add("initialDelaySeconds must be between 0 and 3600");
        }
        if (properties.observationSeconds() < 1 || properties.observationSeconds() > 3600) {
            errors.add("observationSeconds must be between 1 and 3600");
        }
        if (properties.intervalSeconds() < 1 || properties.intervalSeconds() > 86400) {
            errors.add("intervalSeconds must be between 1 and 86400");
        }
        if (properties.maxChecks() < 1 || properties.maxChecks() > 100) {
            errors.add("maxChecks must be between 1 and 100");
        }
        if (properties.leaseSeconds() < 1 || properties.leaseSeconds() > 3600) {
            errors.add("leaseSeconds must be between 1 and 3600");
        }
        if (properties.batchSize() < 1 || properties.batchSize() > 64) {
            errors.add("batchSize must be between 1 and 64");
        }
        if (properties.pollMillis() < 100 || properties.pollMillis() > 60000) {
            errors.add("pollMillis must be between 100 and 60000");
        }
        List<RecoveryRule> rules = properties.rules();
        if (rules == null || rules.isEmpty()) {
            if (properties.enabled()) {
                errors.add("at least one recovery rule is required when verification is enabled");
            }
            return errors;
        }
        if (rules.size() > MAX_RULES) {
            errors.add("at most " + MAX_RULES + " recovery rules are supported");
        }
        Set<String> keys = new HashSet<>();
        for (int index = 0; index < rules.size(); index++) {
            RecoveryRule rule = rules.get(index);
            if (rule == null) {
                errors.add("rules[" + index + "]: rule must not be null");
                continue;
            }
            String name = rule.key() == null || rule.key().isBlank()
                    ? "rules[" + index + "]"
                    : "rule '" + rule.key() + "'";
            if (rule.key() == null || !KEY.matcher(rule.key()).matches()) {
                errors.add(name + " key: must match " + KEY.pattern());
            } else if (!keys.add(rule.key())) {
                errors.add("duplicate rule key '" + rule.key() + "'");
            }
            if (rule.metric() == null || !METRIC.matcher(rule.metric()).matches()) {
                errors.add(name + " metric: must match " + METRIC.pattern());
            }
            if (rule.kind() == null) {
                errors.add(name + " kind: must be GAUGE or COUNTER");
            }
            if (rule.aggregation() == null) {
                errors.add(name + " aggregation: must be one of " + GAUGE_AGGREGATIONS);
            } else if (rule.kind() == MetricKind.COUNTER
                    && rule.aggregation() != MetricAggregation.RAW) {
                errors.add(
                        name
                                + " aggregation: COUNTER rules must use RAW so resets are handled"
                                + " explicitly and no rate is fabricated");
            } else if (rule.kind() == MetricKind.GAUGE
                    && !GAUGE_AGGREGATIONS.contains(rule.aggregation())) {
                errors.add(
                        name
                                + " aggregation: GAUGE rules must use one of "
                                + GAUGE_AGGREGATIONS);
            }
            if (rule.comparison() == null) {
                errors.add(name + " comparison: must be LT, LTE, GT or GTE");
            }
            if (!Double.isFinite(rule.threshold())) {
                errors.add(name + " threshold: must be a finite number");
            }
            if (rule.service() != null
                    && !rule.service().isBlank()
                    && !SERVICE.matcher(rule.service()).matches()) {
                errors.add(name + " service: must match " + SERVICE.pattern());
            }
            if (rule.instance() != null
                    && !rule.instance().isBlank()
                    && !SERVICE.matcher(rule.instance()).matches()) {
                errors.add(name + " instance: must match " + SERVICE.pattern());
            }
            if (rule.servicePattern() != null && !rule.servicePattern().isBlank()) {
                if (!SERVICE_PATTERN.matcher(rule.servicePattern()).matches()) {
                    errors.add(name + " servicePattern: must be at most 200 characters");
                } else {
                    try {
                        Pattern.compile(rule.servicePattern());
                    } catch (java.util.regex.PatternSyntaxException invalid) {
                        errors.add(name + " servicePattern: invalid regular expression");
                    }
                }
            }
            if (rule.action() != null
                    && !rule.action().isBlank()
                    && !ACTION.matcher(rule.action()).matches()) {
                errors.add(name + " action: must match " + ACTION.pattern());
            }
            boolean hasKey = rule.labelKey() != null && !rule.labelKey().isBlank();
            boolean hasValue = rule.labelValue() != null && !rule.labelValue().isBlank();
            if (hasKey != hasValue) {
                errors.add(name + " labelKey/labelValue: label filters must be supplied as a pair");
            }
            if (hasKey && !LABEL_KEY.matcher(rule.labelKey()).matches()) {
                errors.add(name + " labelKey: must match " + LABEL_KEY.pattern());
            }
            if (rule.labelValue() != null && rule.labelValue().length() > MAX_LABEL_VALUE) {
                errors.add(name + " labelValue: must be at most " + MAX_LABEL_VALUE + " characters");
            }
        }
        return errors;
    }
}
