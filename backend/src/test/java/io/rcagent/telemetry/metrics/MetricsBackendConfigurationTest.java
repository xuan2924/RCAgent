package io.rcagent.telemetry.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class MetricsBackendConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(MetricsBackendConfiguration.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test void prometheusBackendIsSelectedByConfigurationProperty() {
        runner.withPropertyValues("rcagent.telemetry.metrics-backend=prometheus",
                        "rcagent.telemetry.prometheus.url=http://localhost:9090/")
                .run(context -> {
                    assertThat(context).hasSingleBean(MetricStore.class);
                    assertThat(context.getBean(MetricStore.class)).isInstanceOf(PrometheusMetricStore.class);
                });
    }

    @Test void clickhouseDefaultDoesNotCreateAFederatedAdapter() {
        runner.run(context -> assertThat(context).doesNotHaveBean(MetricStore.class));
    }
}
