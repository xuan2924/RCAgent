package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.telemetry.*;
import jakarta.validation.Validation;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Recovery assessment over OTLP frames built by a test-local fixture; no mock sources are compiled. */
class RecoveryFramesObservationTest {
    static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    static MetricStore storeOf(List<MetricSample> samples) {
        return new MetricStore() {
            public void append(List<MetricSample> ignored) { throw new AssertionError(); }
            public List<MetricObservation> query(MetricQuery query) { throw new AssertionError("Must use one batch"); }
            public List<List<MetricObservation>> queryBatch(List<MetricQuery> queries) {
                return queries.stream().map(q -> samples.stream()
                        .filter(s -> s.service().equals(q.service()) && s.instance().equals(q.instance()) && s.name().equals(q.name())
                                && s.kind() == q.kind() && !s.timestamp().isBefore(q.start()) && s.timestamp().isBefore(q.end()))
                        .map(s -> new MetricObservation(s.timestamp(), new MetricIdentity(s.service(), s.instance(), s.name(), s.kind(), s.unit(), s.labels()), s.value(), 1))
                        .toList()).toList();
            }
        };
    }

    private RecoveryObservation.Result evaluate(boolean poolFault, long revision) throws Exception {
        UUID epoch = UUID.randomUUID();
        var decoder = new OtlpDecoder(new ObjectMapper());
        var samples = new ArrayList<MetricSample>();
        for (byte[] frame : RecoveryFrames.series(epoch, revision, START, 6, poolFault)) samples.addAll(decoder.metrics(frame));
        try (var validators = Validation.buildDefaultValidatorFactory()) {
            return new RecoveryObservation(new MetricQueries(storeOf(samples), validators.getValidator())).evaluate(
                    new RecoveryObservation.Scope(epoch, revision, START, START.plusSeconds(60), new VerificationProperties(60, 20, 5, 5, .05, 1, .8)));
        }
    }

    @Test void healthyFramesDecodeIntoStrictlyMatchedRecoverySeries() throws Exception {
        var assessment = evaluate(false, 0);
        assertThat(assessment.verdict()).isEqualTo("SIMULATED_RECOVERED");
        assertThat(assessment.values()).containsEntry("mock-orders.requests", 5d).containsEntry("pool.peakUtilization", .3);
    }

    @Test void saturatedPoolFramesAreNotRecovered() throws Exception {
        var assessment = evaluate(true, 2);
        assertThat(assessment.verdict()).as("%s %s", assessment.reason(), assessment.criteria()).isEqualTo("NOT_RECOVERED");
    }
}
