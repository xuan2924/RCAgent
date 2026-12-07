package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

/**
 * Binds the shipped YAML itself: the default profile must stay free of environment-specific
 * vocabulary, while the mock profile is a self-contained extension used only for local drills.
 */
class RemediationConfigurationTest {
    @Test
    void defaultProfileShipsOnlyStandardActionsAndOtelRules() throws IOException {
        var environment = yamlEnvironment("application.yml");
        var properties = bind(environment, ActionDispatcherProperties.class);
        var actions = new RemediationActions(properties);
        var rules = new RecoveryRuleSet(bind(environment, RecoveryProperties.class));

        assertThat(actions.options()).extracting(RemediationActionOption::code)
                .contains("ROLLBACK_DEPLOYMENT", "SCALE_REPLICAS", "EXPAND_DB_POOL",
                        "RESTART_WORKLOAD", "SHIFT_TRAFFIC")
                .doesNotContain("RESTORE_MOCK_OUTPUT");
        assertThat(rules.rules()).extracting(RecoveryRule::metric)
                .allMatch(metric -> !metric.startsWith("mock."));
        assertThat(rules.rules())
                .filteredOn(rule -> rule.optional())
                .as("absent optional series must not stall a real service; at least one mandatory "
                        + "rule still requires evidence")
                .isNotEmpty();
        assertThat(rules.rules()).anyMatch(rule -> !rule.optional());
        assertThat(rules.rules()).extracting(RecoveryRule::metric)
                .contains("log.error.count", "http.server.request.duration",
                        "db.client.connection.pending_requests");
    }

    @Test
    void mockProfileExtendsActionsAndScopesMockMetricsToMockServicesAndActions() throws IOException {
        var environment = yamlEnvironment("application-mock.yml", "application.yml");
        var properties = bind(environment, ActionDispatcherProperties.class);
        var actions = new RemediationActions(properties);
        var rules = new RecoveryRuleSet(bind(environment, RecoveryProperties.class));

        assertThat(actions.options()).extracting(RemediationActionOption::code)
                .contains("EXPAND_DB_POOL", "ROLLBACK_DEPLOYMENT", "ISOLATE_SLOW_DOWNSTREAM",
                        "ROLLBACK_BAD_DEPLOY", "RELIEVE_CPU_THROTTLE", "RESTORE_MOCK_OUTPUT");
        assertThat(rules.rules())
                .filteredOn(rule -> rule.metric().startsWith("mock."))
                .isNotEmpty()
                .allMatch(rule -> rule.servicePattern() != null && rule.action() != null);
        assertThat(rules.rules())
                .filteredOn(rule -> rule.metric().startsWith("mock."))
                .allMatch(rule -> rule.matches("mock-orders", rule.action()));
    }

    @Test
    void duplicateOrMalformedExtendedActionsFailStartup() {
        var duplicate =
                new ActionDispatcherProperties(
                        "",
                        "",
                        List.of(
                                new RemediationActionOption(
                                        "SCALE_REPLICAS", "重复动作", "与内置动作冲突")),
                        900);
        assertThatThrownBy(() -> new RemediationActions(duplicate))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SCALE_REPLICAS");

        var malformed =
                new ActionDispatcherProperties(
                        "",
                        "",
                        List.of(new RemediationActionOption("lower-case", "动作", "非法编码")),
                        900);
        assertThatThrownBy(() -> new RemediationActions(malformed))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("code");
    }

    private static StandardEnvironment yamlEnvironment(String... resources) throws IOException {
        var environment = new StandardEnvironment();
        var loader = new YamlPropertySourceLoader();
        for (int index = 0; index < resources.length; index++) {
            var sources = loader.load(resources[index], new ClassPathResource(resources[index]));
            for (var source : sources) {
                // Earlier resources override later ones, mirroring profile precedence.
                environment.getPropertySources().addLast(source);
            }
        }
        return environment;
    }

    private static <T> T bind(StandardEnvironment environment, Class<T> type) {
        return Binder.get(environment)
                .bind("rcagent." + prefix(type), type)
                .orElseThrow(
                        () -> new IllegalStateException("Missing rcagent." + prefix(type)));
    }

    private static String prefix(Class<?> type) {
        if (type == RecoveryProperties.class) return "recovery";
        if (type == ActionDispatcherProperties.class) return "remediation";
        throw new IllegalArgumentException("No prefix for " + type);
    }
}
