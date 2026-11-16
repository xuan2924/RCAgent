package io.rcagent.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("rcagent.model")
public record ModelProperties(@DefaultValue("https://api.deepseek.com") String baseUrl,
                              @DefaultValue("") String apiKey) {
    @Override public String toString() { return "ModelProperties[credentials=REDACTED]"; }
}
