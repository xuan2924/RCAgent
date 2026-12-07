package io.rcagent.agent;

import io.rcagent.agent.model.ModelCaps;
import io.rcagent.agent.model.ModelProperties;
import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

import java.math.BigDecimal;
import java.util.Map;

class ModelPropertiesTest {
    @Test
    void documentedComposeEnvironmentNamesBindThroughApplicationAliases() throws Exception {
        var properties =
                bind(
                        Map.of(
                                "RCAGENT_MODEL_API_KEY",
                                "test-placeholder-not-a-secret",
                                "RCAGENT_MODEL_BASE_URL",
                                "https://model.example.invalid"));
        assertThat(properties.apiKey()).isEqualTo("test-placeholder-not-a-secret");
        assertThat(properties.baseUrl()).isEqualTo("https://model.example.invalid");
        assertThat(properties.toString()).doesNotContain(properties.apiKey());
    }

    @Test
    void backupResilienceAndHardCapSettingsBindAndNeverExposeEitherKey() throws Exception {
        var properties =
                bind(
                        Map.ofEntries(
                                Map.entry("RCAGENT_MODEL_API_KEY", "test-placeholder-primary-key"),
                                Map.entry("RCAGENT_MODEL_BASE_URL", "http://model-gateway.internal:8080/v1"),
                                Map.entry("RCAGENT_MODEL_BACKUP_API_KEY", "test-placeholder-backup-key"),
                                Map.entry("RCAGENT_MODEL_BACKUP_BASE_URL", "http://backup-gateway.internal:8080/v1"),
                                Map.entry("RCAGENT_MODEL_BACKUP_MODEL", "backup-chat"),
                                Map.entry("RCAGENT_MODEL_RETRY_MAX_ATTEMPTS", "4"),
                                Map.entry("RCAGENT_MODEL_RETRY_INITIAL_BACKOFF_MS", "25"),
                                Map.entry("RCAGENT_MODEL_RETRY_BACKOFF_MULTIPLIER", "1.5"),
                                Map.entry("RCAGENT_MODEL_CIRCUIT_FAILURE_THRESHOLD", "2"),
                                Map.entry("RCAGENT_MODEL_CIRCUIT_OPEN_SECONDS", "45"),
                                Map.entry("RCAGENT_MODEL_MAX_TOKENS_PER_RUN", "1234"),
                                Map.entry("RCAGENT_MODEL_MAX_COST_USD_PER_RUN", "2.50"),
                                Map.entry("RCAGENT_MODEL_INPUT_COST_USD_PER_MILLION", "0.30"),
                                Map.entry("RCAGENT_MODEL_OUTPUT_COST_USD_PER_MILLION", "1.20")));
        assertThat(properties.baseUrl()).isEqualTo("http://model-gateway.internal:8080/v1");
        assertThat(properties.backupBaseUrl()).isEqualTo("http://backup-gateway.internal:8080/v1");
        assertThat(properties.backupModelOr("primary-chat")).isEqualTo("backup-chat");
        assertThat(properties.backupConfigured()).isTrue();
        assertThat(properties.retryMaxAttempts()).isEqualTo(4);
        assertThat(properties.retryInitialBackoffMillis()).isEqualTo(25);
        assertThat(properties.retryBackoffMultiplier()).isEqualTo(1.5);
        assertThat(properties.circuitFailureThreshold()).isEqualTo(2);
        assertThat(properties.circuitOpenSeconds()).isEqualTo(45);
        assertThat(properties.maxTokensPerRun()).isEqualTo(1234);
        assertThat(properties.maxCostUsdPerRun()).isEqualByComparingTo("2.50");
        assertThat(properties.inputCostUsdPerMillion()).isEqualByComparingTo("0.30");
        assertThat(properties.outputCostUsdPerMillion()).isEqualByComparingTo("1.20");
        assertThat(properties.caps())
                .isEqualTo(
                        new ModelCaps(
                                1234,
                                new BigDecimal("2.50"),
                                new BigDecimal("0.30"),
                                new BigDecimal("1.20")));
        assertThat(properties.toString())
                .doesNotContain("test-placeholder-primary-key", "test-placeholder-backup-key");
    }

    @Test
    void backupWithoutItsOwnKeyIsNotConfigured() {
        var properties = ModelProperties.of("http://primary.invalid", "test-placeholder-primary-key");
        assertThat(properties.backupConfigured()).isFalse();
        assertThat(properties.backupModelOr("primary-chat")).isEqualTo("primary-chat");
    }

    @Test
    void providerDialectReadTimeoutAndPerModelPricingBind() throws Exception {
        var properties =
                bind(
                        Map.ofEntries(
                                Map.entry("RCAGENT_MODEL_API_KEY", "test-placeholder-primary-key"),
                                Map.entry("RCAGENT_MODEL_BACKUP_API_KEY", "test-placeholder-backup-key"),
                                Map.entry("RCAGENT_MODEL_BACKUP_BASE_URL", "http://backup.invalid/v1"),
                                Map.entry("RCAGENT_MODEL_BACKUP_MODEL", "backup-chat"),
                                Map.entry("RCAGENT_MODEL_PROVIDER_TYPE", "OPENAI_COMPATIBLE"),
                                Map.entry("RCAGENT_MODEL_BACKUP_PROVIDER_TYPE", "DEEPSEEK"),
                                Map.entry("RCAGENT_MODEL_READ_TIMEOUT_SECONDS", "90"),
                                Map.entry("RCAGENT_MODEL_INPUT_COST_USD_PER_MILLION", "3.00"),
                                Map.entry("RCAGENT_MODEL_OUTPUT_COST_USD_PER_MILLION", "6.00"),
                                Map.entry("RCAGENT_MODEL_BACKUP_INPUT_COST_USD_PER_MILLION", "0.30"),
                                Map.entry("RCAGENT_MODEL_BACKUP_OUTPUT_COST_USD_PER_MILLION", "0.60"),
                                Map.entry("RCAGENT_MODEL_CACHE_HIT_INPUT_COST_USD_PER_MILLION", "0.03"),
                                Map.entry("RCAGENT_MODEL_BACKUP_CACHE_HIT_INPUT_COST_USD_PER_MILLION", "0.06")));
        assertThat(properties.providerType().name()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(properties.backupProviderType().name()).isEqualTo("DEEPSEEK");
        assertThat(properties.readTimeoutSeconds()).isEqualTo(90);
        var pricing = properties.pricing("primary-chat");
        assertThat(pricing.costOf("primary-chat", 1_000_000, 0, 0)).isEqualByComparingTo("3.00");
        assertThat(pricing.costOf("backup-chat", 1_000_000, 0, 0)).isEqualByComparingTo("0.30");
        assertThat(pricing.costOf("primary-chat", 1_000_000, 0, 1_000_000))
                .as("cache-hit input uses the cached-input rate")
                .isEqualByComparingTo("0.03");
        assertThat(properties.readTimeout()).isEqualTo(java.time.Duration.ofSeconds(90));
    }

    private static ModelProperties bind(Map<String, Object> environmentVariables) throws Exception {
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new SystemEnvironmentPropertySource("test-environment", environmentVariables));
        for (var source :
                new YamlPropertySourceLoader()
                        .load("application", new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        return Binder.get(environment).bind("rcagent.model", ModelProperties.class).get();
    }
}
