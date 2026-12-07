package io.rcagent.agent.model;

import java.util.Objects;

/** One concrete model endpoint. The key is deliberately excluded from every rendering. */
public record ModelEndpoint(
        String baseUrl, String apiKey, String model, ModelProviderType providerType) {
    public ModelEndpoint(String baseUrl, String apiKey, String model) {
        this(baseUrl, apiKey, model, ModelProviderType.DEEPSEEK);
    }

    public ModelEndpoint {
        providerType = providerType == null ? ModelProviderType.DEEPSEEK : providerType;
        Objects.requireNonNull(baseUrl);
        Objects.requireNonNull(model);
    }

    @Override
    public String toString() {
        return "ModelEndpoint[model=" + model + ", provider=" + providerType + ", credentials=REDACTED]";
    }
}
