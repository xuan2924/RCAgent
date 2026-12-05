package io.rcagent.agent.model;

/** One concrete model endpoint. The key is deliberately excluded from every rendering. */
public record ModelEndpoint(String baseUrl, String apiKey, String model) {
    @Override
    public String toString() {
        return "ModelEndpoint[model=" + model + ", credentials=REDACTED]";
    }
}
