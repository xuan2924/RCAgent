package io.rcagent.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("rcagent.embedding")
public record EmbeddingProperties(
        @DefaultValue("") String baseUrl,
        @DefaultValue("") String apiKey,
        @DefaultValue("default") String spaceId,
        @DefaultValue("false") boolean allowInsecureHttp,
        @DefaultValue("4") int indexConcurrency,
        @DefaultValue("2") int queryConcurrency) {
    /** Historical constructor shape for callers that predate transport/concurrency options. */
    public EmbeddingProperties(String baseUrl, String apiKey, String spaceId) {
        this(baseUrl, apiKey, spaceId, false, 4, 2);
    }

    @ConstructorBinding
    public EmbeddingProperties {
        if (indexConcurrency < 1 || indexConcurrency > 32 || queryConcurrency < 1 || queryConcurrency > 32)
            throw new IllegalArgumentException("Invalid embedding concurrency");
    }

    @Override public String toString() { return "EmbeddingProperties[credentials=REDACTED]"; }
}
