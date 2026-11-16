package io.rcagent.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("rcagent.embedding")
public record EmbeddingProperties(@DefaultValue("") String baseUrl, @DefaultValue("") String apiKey,
                                  @DefaultValue("default") String spaceId) {
    @Override public String toString() { return "EmbeddingProperties[credentials=REDACTED]"; }
}
