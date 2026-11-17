package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.telemetry.*;

import jakarta.validation.Validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URLClassLoader;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.tools.ToolProvider;

/** Compiles the real standalone producer into a temporary directory; no services or HTTP calls. */
class MockProjectionRecoveryTest {
    @TempDir Path compiled;

    @Test
    void realMockFramesDecodeIntoStrictlyMatchedRecoverySeries() throws Exception {
        Path sources = Path.of("../mock/src/main/java/io/rcagent/mock").toAbsolutePath();
        var compiler = ToolProvider.getSystemJavaCompiler();
        int result =
                compiler.run(
                        null,
                        null,
                        null,
                        "-classpath",
                        System.getProperty("java.class.path"),
                        "-d",
                        compiled.toString(),
                        sources.resolve("ScenarioControl.java").toString(),
                        sources.resolve("ScenarioFrame.java").toString(),
                        sources.resolve("ScenarioGenerator.java").toString());
        assertThat(result).isZero();
        try (var classes =
                        new URLClassLoader(
                                new java.net.URL[] {compiled.toUri().toURL()},
                                getClass().getClassLoader());
                var validators = Validation.buildDefaultValidatorFactory()) {
            UUID epoch = UUID.randomUUID();
            Instant start = Instant.parse("2026-01-01T00:00:00Z");
            var now = new AtomicReference<>(start);
            Clock clock =
                    new Clock() {
                        public ZoneId getZone() {
                            return ZoneOffset.UTC;
                        }

                        public Clock withZone(ZoneId zone) {
                            return this;
                        }

                        public Instant instant() {
                            return now.get();
                        }
                    };
            var controlType = classes.loadClass("io.rcagent.mock.ScenarioControl");
            Object control =
                    controlType.getConstructor(Clock.class, UUID.class).newInstance(clock, epoch);
            Object state = controlType.getMethod("snapshot").invoke(control);
            var generatorType = classes.loadClass("io.rcagent.mock.ScenarioGenerator");
            Object generator =
                    generatorType
                            .getConstructor(Clock.class, Supplier.class, state.getClass())
                            .newInstance(clock, (Supplier<UUID>) UUID::randomUUID, state);
            var samples = new ArrayList<MetricSample>();
            var decoder = new OtlpDecoder(new ObjectMapper());
            for (int i = 0; i < 6; i++) {
                now.set(start.plusSeconds(i * 10L));
                Object frame =
                        generatorType.getMethod("next", state.getClass()).invoke(generator, state);
                var metrics =
                        (io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest)
                                frame.getClass().getMethod("metrics").invoke(frame);
                samples.addAll(decoder.metrics(metrics.toByteArray()));
            }
            MetricStore storage =
                    new MetricStore() {
                        public void append(List<MetricSample> ignored) {
                            throw new AssertionError();
                        }

                        public List<MetricObservation> query(MetricQuery query) {
                            throw new AssertionError("Must use one batch");
                        }

                        public List<List<MetricObservation>> queryBatch(List<MetricQuery> queries) {
                            return queries.stream()
                                    .map(
                                            query ->
                                                    samples.stream()
                                                            .filter(
                                                                    sample ->
                                                                            sample.service()
                                                                                            .equals(
                                                                                                    query
                                                                                                            .service())
                                                                                    && sample.instance()
                                                                                            .equals(
                                                                                                    query
                                                                                                            .instance())
                                                                                    && sample.name()
                                                                                            .equals(
                                                                                                    query
                                                                                                            .name())
                                                                                    && sample.kind()
                                                                                            == query
                                                                                                    .kind()
                                                                                    && !sample.timestamp()
                                                                                            .isBefore(
                                                                                                    query
                                                                                                            .start())
                                                                                    && sample.timestamp()
                                                                                            .isBefore(
                                                                                                    query
                                                                                                            .end()))
                                                            .map(
                                                                    sample ->
                                                                            new MetricObservation(
                                                                                    sample
                                                                                            .timestamp(),
                                                                                    new MetricIdentity(
                                                                                            sample
                                                                                                    .service(),
                                                                                            sample
                                                                                                    .instance(),
                                                                                            sample
                                                                                                    .name(),
                                                                                            sample
                                                                                                    .kind(),
                                                                                            sample
                                                                                                    .unit(),
                                                                                            sample
                                                                                                    .labels()),
                                                                                    sample.value(),
                                                                                    1))
                                                            .toList())
                                    .toList();
                        }
                    };
            var assessment =
                    new RecoveryObservation(new MetricQueries(storage, validators.getValidator()))
                            .evaluate(
                                    new RecoveryObservation.Scope(
                                            epoch,
                                            0,
                                            start,
                                            start.plusSeconds(60),
                                            new VerificationProperties(60, 20, 5, 5, .05, 1, .8)));
            assertThat(assessment.verdict()).isEqualTo("SIMULATED_RECOVERED");
            assertThat(assessment.values())
                    .containsEntry("mock-orders.requests", 5d)
                    .containsEntry("pool.peakUtilization", .3);
        }
    }
}
