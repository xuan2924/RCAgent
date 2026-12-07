package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Declarative recovery rules are data: every invalid shape fails startup with the offending field. */
class RecoveryRuleSetTest {
    @Test
    void validRulesAreExposedWithoutScenarioBranches() {
        var rule =
                new RecoveryRule(
                        "pool-pending",
                        "db.client.connection.pending_requests",
                        null,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        0,
                        null,
                        null,
                        null);
        var rules = new RecoveryRuleSet(properties(List.of(rule)));

        assertThat(rules.key()).isEqualTo("baseline-health-v1");
        assertThat(rules.rules()).containsExactly(rule);
    }

    @Test
    void duplicateRuleKeysAreRejectedWithTheOffendingKey() {
        var first = gauge("same-key", "a.metric", MetricAggregation.MAX);
        var second = gauge("same-key", "b.metric", MetricAggregation.MAX);

        assertThatThrownBy(() -> new RecoveryRuleSet(properties(List.of(first, second))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("same-key")
                .hasMessageContaining("duplicate");
    }

    @Test
    void counterRulesMustUseResetAwareRawSamplesRatherThanFabricatedAggregates() {
        var counter =
                new RecoveryRule(
                        "errors",
                        "log.error.count",
                        null,
                        MetricKind.COUNTER,
                        MetricAggregation.AVG,
                        RecoveryRule.Comparison.LTE,
                        0,
                        null,
                        null,
                        null);

        assertThatThrownBy(() -> new RecoveryRuleSet(properties(List.of(counter))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("errors")
                .hasMessageContaining("COUNTER")
                .hasMessageContaining("RAW");
    }

    @Test
    void nonFiniteThresholdsAreRejected() {
        var rule =
                new RecoveryRule(
                        "latency",
                        "downstream.duration",
                        null,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        Double.NaN,
                        null,
                        null,
                        null);

        assertThatThrownBy(() -> new RecoveryRuleSet(properties(List.of(rule))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("latency")
                .hasMessageContaining("threshold");
    }

    @Test
    void labelFiltersMustBePairedAndServiceScopedRulesMustNameAService() {
        var unpaired =
                new RecoveryRule(
                        "used-connections",
                        "db.client.connection.count",
                        null,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        10,
                        null,
                        "state",
                        null);
        var badService =
                new RecoveryRule(
                        "bad-service",
                        "db.client.connection.count",
                        "not a service",
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        10,
                        null,
                        null,
                        null);

        assertThatThrownBy(() -> new RecoveryRuleSet(properties(List.of(unpaired))))
                .hasMessageContaining("used-connections")
                .hasMessageContaining("labelKey");
        assertThatThrownBy(() -> new RecoveryRuleSet(properties(List.of(badService))))
                .hasMessageContaining("bad-service")
                .hasMessageContaining("service");
    }

    @Test
    void anEmptyRuleSetCannotPretendToVerifyRecovery() {
        assertThatThrownBy(() -> new RecoveryRuleSet(properties(List.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least one");
    }

    @Test
    void invalidServicePatternsAndActionCodesAreRejectedWithTheRuleName() {
        var badPattern =
                new RecoveryRule(
                        "bad-pattern",
                        "db.client.connection.pending_requests",
                        null,
                        "[unclosed",
                        "EXPAND_DB_POOL",
                        false,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        0,
                        null,
                        null,
                        null);
        var badAction =
                new RecoveryRule(
                        "bad-action",
                        "db.client.connection.pending_requests",
                        null,
                        null,
                        "expand db pool",
                        false,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        0,
                        null,
                        null,
                        null);

        assertThatThrownBy(() -> new RecoveryRuleSet(properties(List.of(badPattern))))
                .hasMessageContaining("bad-pattern")
                .hasMessageContaining("servicePattern");
        assertThatThrownBy(() -> new RecoveryRuleSet(properties(List.of(badAction))))
                .hasMessageContaining("bad-action")
                .hasMessageContaining("action");
    }

    @Test
    void ruleMatchingIsFullMatchOnServiceAndExactOnAction() {
        var rule =
                new RecoveryRule(
                        "bound",
                        "db.client.connection.pending_requests",
                        null,
                        "^orders-.*$",
                        "EXPAND_DB_POOL",
                        false,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        0,
                        null,
                        null,
                        null);

        assertThat(rule.matches("orders-api", "EXPAND_DB_POOL")).isTrue();
        assertThat(rule.matches("orders", "EXPAND_DB_POOL")).isFalse();
        assertThat(rule.matches("orders-api", "RESTART_WORKLOAD")).isFalse();
    }

    private static RecoveryRule gauge(
            String key, String metric, MetricAggregation aggregation) {
        return new RecoveryRule(
                key,
                metric,
                null,
                MetricKind.GAUGE,
                aggregation,
                RecoveryRule.Comparison.LTE,
                0,
                null,
                null,
                null);
    }

    private static RecoveryProperties properties(List<RecoveryRule> rules) {
        return new RecoveryProperties(
                true, "baseline-health-v1", 10, 60, 30, 5, 30, 4, 1000, rules);
    }
}
