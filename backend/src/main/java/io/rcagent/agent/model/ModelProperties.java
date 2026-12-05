package io.rcagent.agent.model;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Constructor-bound model deployment configuration. Secrets stay in this object only: callers may
 * read the keys to build request headers, but nothing here may be logged or persisted.
 */
@ConfigurationProperties("rcagent.model")
public record ModelProperties(
        @DefaultValue("https://api.deepseek.com") String baseUrl,
        @DefaultValue("") String apiKey,
        @DefaultValue("") String backupBaseUrl,
        @DefaultValue("") String backupApiKey,
        @DefaultValue("") String backupModel,
        @DefaultValue("3") int retryMaxAttempts,
        @DefaultValue("200") long retryInitialBackoffMillis,
        @DefaultValue("2.0") double retryBackoffMultiplier,
        @DefaultValue("5") int circuitFailureThreshold,
        @DefaultValue("30") long circuitOpenSeconds,
        @DefaultValue("200000") long maxTokensPerRun,
        @DefaultValue("1.00") BigDecimal maxCostUsdPerRun,
        @DefaultValue("0.27") BigDecimal inputCostUsdPerMillion,
        @DefaultValue("1.10") BigDecimal outputCostUsdPerMillion) {
    private static final ModelCaps DEFAULT_CAPS = ModelCaps.defaults();

    /** Non-constructor factory: Spring Boot binds records only through the canonical constructor. */
    public static ModelProperties of(String baseUrl, String apiKey) {
        return new ModelProperties(
                baseUrl,
                apiKey,
                "",
                "",
                "",
                3,
                200,
                2.0,
                5,
                30,
                DEFAULT_CAPS.maxTotalTokens(),
                DEFAULT_CAPS.maxCostUsd(),
                DEFAULT_CAPS.inputCostUsdPerMillion(),
                DEFAULT_CAPS.outputCostUsdPerMillion());
    }

    public ModelProperties {
        if (baseUrl == null || baseUrl.isBlank()) throw new IllegalArgumentException("Invalid model base URL");
        if (apiKey == null) apiKey = "";
        backupBaseUrl = backupBaseUrl == null ? "" : backupBaseUrl;
        backupApiKey = backupApiKey == null ? "" : backupApiKey;
        backupModel = backupModel == null ? "" : backupModel;
        if (retryMaxAttempts < 1 || retryMaxAttempts > 10)
            throw new IllegalArgumentException("Invalid model retry attempts");
        if (retryInitialBackoffMillis < 1 || retryInitialBackoffMillis > 60_000)
            throw new IllegalArgumentException("Invalid model retry backoff");
        if (!(retryBackoffMultiplier >= 1.0) || retryBackoffMultiplier > 10.0)
            throw new IllegalArgumentException("Invalid model retry multiplier");
        if (circuitFailureThreshold < 1 || circuitFailureThreshold > 100)
            throw new IllegalArgumentException("Invalid model circuit threshold");
        if (circuitOpenSeconds < 1 || circuitOpenSeconds > 3600)
            throw new IllegalArgumentException("Invalid model circuit open duration");
        if (maxTokensPerRun < 1 || maxCostUsdPerRun == null || maxCostUsdPerRun.signum() <= 0)
            throw new IllegalArgumentException("Invalid model hard caps");
        if (inputCostUsdPerMillion == null
                || inputCostUsdPerMillion.signum() < 0
                || outputCostUsdPerMillion == null
                || outputCostUsdPerMillion.signum() < 0)
            throw new IllegalArgumentException("Invalid model token prices");
    }

    public boolean backupConfigured() {
        return !backupBaseUrl.isBlank() && !backupApiKey.isBlank();
    }

    public String backupModelOr(String primary) {
        return backupModel.isBlank() ? primary : backupModel;
    }

    public ModelCaps caps() {
        return new ModelCaps(
                maxTokensPerRun, maxCostUsdPerRun, inputCostUsdPerMillion, outputCostUsdPerMillion);
    }

    @Override
    public String toString() {
        return "ModelProperties[credentials=REDACTED]";
    }
}
