package io.rcagent.telemetry.ingest;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("rcagent.otlp")
public record OtlpProperties(@NotBlank String logTopic,@NotBlank String metricTopic,@NotBlank String spanTopic) {}
