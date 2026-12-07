package io.rcagent.telemetry.metrics;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Federated Prometheus/VictoriaMetrics/Thanos endpoint; only validated when that backend is selected. */
@ConfigurationProperties("rcagent.telemetry.prometheus")
public record PrometheusProperties(URI url, @DefaultValue("5s") Duration timeout) {}
