package io.rcagent.remediation;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * Declarative recovery verification configuration. The rule list is data: adding a metric check for
 * a new scenario requires no verifier change. {@link RecoveryRuleSet} validates the whole shape.
 */
@ConfigurationProperties("rcagent.recovery")
public record RecoveryProperties(
        boolean enabled,
        String ruleSetKey,
        int initialDelaySeconds,
        int observationSeconds,
        int intervalSeconds,
        int maxChecks,
        int leaseSeconds,
        int batchSize,
        long pollMillis,
        List<RecoveryRule> rules) {}
