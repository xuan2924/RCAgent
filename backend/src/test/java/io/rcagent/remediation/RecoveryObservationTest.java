package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.rcagent.telemetry.*;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

class RecoveryObservationTest {
    final UUID epoch = UUID.randomUUID();
    final Instant start = Instant.parse("2026-01-01T00:00:00Z");
    final VerificationProperties criteria = new VerificationProperties(60, 20, 5, 5, .05, 1, .8);
    MetricQueries queries = mock(MetricQueries.class);
    boolean fault,
            empty,
            reset,
            changed,
            truncated,
            late,
            conflicting,
            partial,
            hiddenErrorReset,
            zeroRequests,
            wrongEpoch;

    RecoveryObservation.Result assess() {
        doAnswer(
                        invocation ->
                                ((List<MetricQuery>) invocation.getArgument(0))
                                        .stream().map(this::data).toList())
                .when(queries)
                .queryBatch(anyList());
        return new RecoveryObservation(queries)
                .evaluate(
                        new RecoveryObservation.Scope(
                                epoch, 2, start, start.plusSeconds(60), criteria));
    }

    @Test void resetOutsideAlignedSamplesPreventsRecovery() {
        hiddenErrorReset = true;
        assertThat(assess().reason()).isEqualTo("COUNTER_RESET_OR_NO_REQUESTS");
    }

    MetricQueries.Result data(MetricQuery query) {
        assertThat(query.instance()).isEqualTo(query.service() + ":" + epoch);
        assertThat(query.start()).isEqualTo(start);
        assertThat(query.end()).isEqualTo(start.plusSeconds(60));
        var labels =
                new TreeMap<>(
                        Map.of(
                                "source",
                                "mock",
                                "otel_metric_type",
                                query.kind() == MetricKind.COUNTER ? "sum" : "gauge",
                                "otel_scope_name",
                                "rcagent.mock",
                                "otel_scope_version",
                                "v0"));
        String unit =
                query.name().equals("db.client.connection.count")
                                || query.name().equals("db.client.connection.max")
                        ? "{connection}"
                        : "1";
        labels.put("otel_source_unit", unit);
        if (query.name().equals("db.client.connection.count")) labels.put("state", "used");
        labels.put(
                "otel_attribute_keys",
                OtlpAttributeIdentity.digest(
                        query.name().equals("db.client.connection.count")
                                ? List.of("source", "state")
                                : List.of("source")));
        var points = new ArrayList<MetricQueries.Point>();
        if (!empty && !(partial && query.name().equals("db.client.connection.max")))
            for (int i = 0; i < 6; i++) {
                double value =
                        switch (query.name()) {
                            case "mock.scenario.revision" -> changed ? 3 : 2;
                            case "http.server.request.count" ->
                                    zeroRequests ? 100 : reset && i == 3 ? 0 : 100 + i * 10;
                            case "log.error.count" -> 10 + (fault ? i : 0);
                            case "db.client.connection.pending_requests" -> fault ? 12 : 0;
                            case "db.client.connection.count" -> fault ? 20 : 6;
                            case "db.client.connection.max" -> 20;
                            default -> throw new AssertionError(query.name());
                        };
                points.add(
                        new MetricQueries.Point(
                                start.plusSeconds(late ? 40 + i * 3 : i * 10), value, 1, false));
            }
        if (hiddenErrorReset && query.name().equals("log.error.count"))
            points.add(new MetricQueries.Point(start.plusSeconds(15), 1, 1, false));
        if (conflicting && !points.isEmpty())
            points.add(new MetricQueries.Point(points.getFirst().timestamp(), 999, 1, false));
        return new MetricQueries.Result(
                List.of(
                        new MetricQueries.Series(
                                new MetricIdentity(
                                        query.service(),
                                        wrongEpoch ? "another-epoch" : query.instance(),
                                        query.name(),
                                        query.kind(),
                                        unit,
                                        labels),
                                points)),
                truncated,
                "READY",
                query.start(),
                query.end(),
                MetricAggregation.RAW,
                1);
    }

    @Test
    void healthyObservedRequestsAndPoolRecoverDespiteNonzeroCumulativeErrors() {
        var result = assess();
        assertThat(result.verdict()).isEqualTo("SIMULATED_RECOVERED");
        assertThat(result.values())
                .containsEntry("mock-orders.requests", 50d)
                .containsEntry("mock-orders.errorRatio", 0d)
                .containsEntry("pool.peakPending", 0d);
    }

    @Test
    void loadsEachRevisionOnlyOnceForBothRequestAndPoolAssessment() {
        assertThat(assess().verdict()).isEqualTo("SIMULATED_RECOVERED");
        verify(queries, times(1))
                .queryBatch(
                        argThat(
                                batch ->
                                        batch.size() == 9
                                                && batch.stream()
                                                                .filter(
                                                                        query ->
                                                                                query.service()
                                                                                                .equals(
                                                                                                        "mock-orders")
                                                                                        && query.name()
                                                                                                .equals(
                                                                                                        "mock.scenario.revision"))
                                                                .count()
                                                        == 1));
        verify(queries, never()).query(any());
    }

    @Test
    void partialDataRetainsEveryConditionAndAllOtherValues() {
        partial = true;
        var result = assess();
        assertThat(result.verdict()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(result.criteria()).hasSize(8);
        assertThat(result.values())
                .containsEntry("mock-orders.errorRatio", 0d)
                .containsEntry("pool.peakPending", 0d);
        assertThat(result.criteria())
                .filteredOn(c -> c.name().equals("pool.peakUtilization"))
                .extracting(CriterionResult::status)
                .containsExactly("INSUFFICIENT");
    }

    @Test
    void zeroRequestsAndDifferentEpochCannotProveRecovery() {
        zeroRequests = true;
        assertThat(assess().reason()).isEqualTo("COUNTER_RESET_OR_NO_REQUESTS");
        zeroRequests = false;
        wrongEpoch = true;
        assertThat(assess().verdict()).isEqualTo("INSUFFICIENT_DATA");
    }

    @Test
    void observedPressureIsNotRecovered() {
        fault = true;
        assertThat(assess().verdict()).isEqualTo("NOT_RECOVERED");
    }

    @Test
    void missingLateOrTruncatedDataCannotProveRecovery() {
        empty = true;
        assertThat(assess().verdict()).isEqualTo("INSUFFICIENT_DATA");
        empty = false;
        late = true;
        assertThat(assess().reason()).isEqualTo("INSUFFICIENT_TEMPORAL_COVERAGE");
        late = false;
        truncated = true;
        assertThat(assess().reason()).isEqualTo("QUERY_TRUNCATED");
    }

    @Test
    void sourceVersionChangesResetsAndConflictingSamplesFailClosed() {
        changed = true;
        assertThat(assess().reason()).isEqualTo("SOURCE_REVISION_CHANGED");
        changed = false;
        reset = true;
        assertThat(assess().reason()).isEqualTo("COUNTER_RESET");
        reset = false;
        conflicting = true;
        assertThat(assess().reason()).isEqualTo("CONFLICTING_SAMPLE");
    }
}
