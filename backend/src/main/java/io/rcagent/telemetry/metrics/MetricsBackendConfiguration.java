package io.rcagent.telemetry.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * Read-backend switch. Ingestion keeps writing ClickHouse; {@code prometheus}/{@code federated} only changes which
 * adapter answers metric reads, so an enterprise Prometheus/Thanos can be added without changing RCAgent's pipeline.
 */
@Configuration
@EnableConfigurationProperties(PrometheusProperties.class)
public class MetricsBackendConfiguration {
    @Bean
    @Primary
    @ConditionalOnProperty(name = "rcagent.telemetry.metrics-backend", havingValue = "prometheus")
    MetricStore prometheusMetricStore(PrometheusProperties properties, ObjectMapper json) {
        return new PrometheusMetricStore(properties.url(), properties.timeout(), json);
    }

    @Bean
    @Primary
    @ConditionalOnProperty(name = "rcagent.telemetry.metrics-backend", havingValue = "federated")
    MetricStore federatedMetricStore(PrometheusProperties properties, ObjectMapper json) {
        return new PrometheusMetricStore(properties.url(), properties.timeout(), json);
    }
}
