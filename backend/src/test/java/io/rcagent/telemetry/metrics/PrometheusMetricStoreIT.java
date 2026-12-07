package io.rcagent.telemetry.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** A real Prometheus parses the generated PromQL and the adapter parses its matrix response. */
class PrometheusMetricStoreIT {
    static GenericContainer<?> prometheus;

    @BeforeAll static void start() {
        prometheus = new GenericContainer<>("prom/prometheus:v3.16.0")
                .withExposedPorts(9090)
                .withCopyFileToContainer(MountableFile.forClasspathResource("prometheus-test.yml"), "/etc/prometheus/prometheus.yml")
                .withCommand("--config.file=/etc/prometheus/prometheus.yml", "--storage.tsdb.path=/prometheus")
                .waitingFor(Wait.forHttp("/-/ready").forPort(9090).withStartupTimeout(Duration.ofMinutes(2)));
        prometheus.start();
    }

    @AfterAll static void stop() {
        if (prometheus != null) prometheus.stop();
    }

    @Test void realPrometheusAnswersTheGeneratedQueryRange() throws Exception {
        var store = new PrometheusMetricStore(URI.create("http://" + prometheus.getHost() + ":" + prometheus.getMappedPort(9090)),
                Duration.ofSeconds(5), new ObjectMapper());
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        var observations = List.<MetricObservation>of();
        while (observations.isEmpty() && System.nanoTime() < deadline) {
            Instant end = Instant.now();
            var query = new MetricQuery("prom", "up", MetricKind.GAUGE, "p1", end.minusSeconds(120), end,
                    MetricAggregation.RAW, 15, 100);
            observations = store.query(query);
            if (observations.isEmpty()) Thread.sleep(500);
        }
        assertThat(observations).isNotEmpty();
        assertThat(observations).allSatisfy(observation -> {
            assertThat(observation.identity().service()).isEqualTo("prom");
            assertThat(observation.identity().instance()).isEqualTo("p1");
            assertThat(observation.value()).isEqualTo(1.0);
        });
    }
}
