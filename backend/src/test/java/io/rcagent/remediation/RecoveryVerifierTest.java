package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.telemetry.ingest.IngestionWatermark;
import io.rcagent.telemetry.ingest.InMemoryIngestionWatermark;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricIdentity;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricObservation;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.metrics.MetricStore;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Real metric aggregation semantics decide the verdict; no scenario names are consulted. */
class RecoveryVerifierTest {
    static final String SERVICE = "orders";
    static final String ACTION = "EXPAND_DB_POOL";
    static final Instant END = Instant.parse("2026-01-01T00:10:00Z");
    static final Instant START = END.minusSeconds(60);
    private final ValidatorFactory validators = Validation.buildDefaultValidatorFactory();
    private final IngestionWatermark watermark = new InMemoryIngestionWatermark();
    private final FakeStore store = new FakeStore();
    private final RecoveryVerifier verifier =
            new RecoveryVerifier(
                    ruleSet(gauge("pending", "db.client.connection.pending_requests", 0), null),
                    new MetricQueries(store, validators.getValidator()),
                    watermark,
                    new ObjectMapper());

    @AfterEach
    void close() {
        validators.close();
    }

    @Test
    void reportsRecoveredOnlyWhenEveryDeclaredRuleHolds() {
        store.add(gaugeObservation("db.client.connection.pending_requests", END.minusSeconds(10), 0));
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier.verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.RECOVERED);
        assertThat(result.reason()).isEqualTo("ALL_RULES_MET");
        assertThat(result.observations().path("rules").get(0).path("status").asText())
                .isEqualTo("MET");
    }

    @Test
    void aThresholdViolationIsNotRecoveredAndNamesTheRule() {
        store.add(gaugeObservation("db.client.connection.pending_requests", END.minusSeconds(10), 4));
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier.verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.NOT_RECOVERED);
        assertThat(result.reason()).contains("pending");
        assertThat(result.observations().path("rules").get(0).path("status").asText())
                .isEqualTo("NOT_MET");
    }

    @Test
    void anIngestionLaggingWatermarkIsNeverRecoveredEvenWhenSamplesExist() {
        store.add(gaugeObservation("db.client.connection.pending_requests", END.minusSeconds(10), 0));

        var result = verifier.verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.INSUFFICIENT_DATA);
        assertThat(result.reason()).contains("INGESTION_LAGGING");
        assertThat(store.queries).isZero();
    }

    @Test
    void aCounterResetIsNotEvidenceOfRecovery() {
        store.add(counterObservation("log.error.count", END.minusSeconds(30), 0));
        store.add(counterObservation("log.error.count", END.minusSeconds(20), 10));
        store.add(counterObservation("log.error.count", END.minusSeconds(10), 0));
        watermark.advance(IngestionWatermark.Signal.METRICS, END);
        var counters = verifier(ruleSet(counter("errors", "log.error.count", 10)));

        var result = counters.verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict())
                .as("a reset makes the window increase unprovable; it must not pass as recovered")
                .isEqualTo(RecoveryVerdict.INSUFFICIENT_DATA);
        assertThat(result.reason()).containsIgnoringCase("reset");
    }

    @Test
    void addingARuleIsEnoughToExpressANewScenario() {
        var custom =
                verifier(
                        ruleSet(
                                gauge("custom-latency", "service.custom.latency", 500),
                                counter("custom-errors", "service.custom.errors", 0)));
        store.add(gaugeObservation("service.custom.latency", END.minusSeconds(10), 120));
        store.add(counterObservation("service.custom.errors", END.minusSeconds(30), 3));
        store.add(counterObservation("service.custom.errors", END.minusSeconds(10), 7));
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        assertThat(custom.verify(SERVICE, ACTION, START, END).verdict())
                .isEqualTo(RecoveryVerdict.NOT_RECOVERED);
    }

    @Test
    void highCardinalitySeriesAreStillEvaluatedButTheVersionRecordIsBounded() {
        for (int instance = 0; instance < 60; instance++) {
            store.add(
                    new MetricObservation(
                            END.minusSeconds(10),
                            new MetricIdentity(
                                    SERVICE,
                                    "instance-" + instance,
                                    "db.client.connection.pending_requests",
                                    MetricKind.GAUGE,
                                    "1",
                                    Map.of()),
                            1,
                            1));
        }
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier.verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.NOT_RECOVERED);
        var rule = result.observations().path("rules").get(0);
        assertThat(rule.path("series")).hasSize(50);
        assertThat(rule.path("seriesTruncated").asBoolean()).isTrue();
    }

    @Test
    void absentSamplesAreInsufficientRatherThanHealthyZero() {
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier.verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.INSUFFICIENT_DATA);
        assertThat(result.reason()).contains("pending").containsIgnoringCase("data");
    }

    @Test
    void aCounterNeedsAtLeastTwoSamplesToProveAnIncrease() {
        store.add(counterObservation("log.error.count", END.minusSeconds(10), 0));
        watermark.advance(IngestionWatermark.Signal.METRICS, END);
        var counters = verifier(ruleSet(counter("errors", "log.error.count", 0)));

        var result = counters.verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.INSUFFICIENT_DATA);
        assertThat(result.reason())
                .as("a single sample proves no increase; it is not a counter reset")
                .contains("NO_INCREASE")
                .doesNotContain("COUNTER_RESET");
    }

    @Test
    void rulesBoundToOtherServicesOrActionsNeverBlockThisVerification() {
        var mockOnly =
                new RecoveryRule(
                        "mock-downstream",
                        "mock.downstream.duration",
                        null,
                        "^mock-.*$",
                        "ISOLATE_SLOW_DOWNSTREAM",
                        false,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        500,
                        null,
                        null,
                        null);
        var applicable = gauge("pending", "db.client.connection.pending_requests", 0);
        store.add(gaugeObservation("db.client.connection.pending_requests", END.minusSeconds(10), 0));
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier(ruleSet(mockOnly, applicable)).verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict())
                .as("only the matching rule set is evaluated; unrelated rules cannot stall recovery")
                .isEqualTo(RecoveryVerdict.RECOVERED);
        assertThat(result.observations().path("rules")).hasSize(1);
        assertThat(result.observations().path("rules").get(0).path("key").asText())
                .isEqualTo("pending");
    }

    @Test
    void noMatchingRulesIsInsufficientInsteadOfAFalseRecovery() {
        var elsewhere =
                new RecoveryRule(
                        "rollback-errors",
                        "log.error.count",
                        null,
                        null,
                        "ROLLBACK_DEPLOYMENT",
                        false,
                        MetricKind.COUNTER,
                        MetricAggregation.RAW,
                        RecoveryRule.Comparison.LTE,
                        0,
                        null,
                        null,
                        null);
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier(ruleSet(elsewhere)).verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.INSUFFICIENT_DATA);
        assertThat(result.reason()).isEqualTo("NO_MATCHING_RULES");
        assertThat(result.observations().path("action").asText()).isEqualTo(ACTION);
        assertThat(store.queries).isZero();
    }

    @Test
    void anOptionalRuleWithNoSeriesIsSkippedRatherThanStallingRecovery() {
        var mandatory = gauge("pending", "db.client.connection.pending_requests", 0);
        var optional =
                new RecoveryRule(
                        "http-duration",
                        "http.server.request.duration",
                        null,
                        null,
                        null,
                        true,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        0.5,
                        null,
                        null,
                        null);
        store.add(gaugeObservation("db.client.connection.pending_requests", END.minusSeconds(10), 0));
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier(ruleSet(mandatory, optional)).verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.RECOVERED);
        assertThat(result.observations().path("rules").get(1).path("status").asText())
                .isEqualTo("SKIPPED");
    }

    @Test
    void allOptionalRulesWithoutDataIsInsufficientNotRecovered() {
        var optionalOnly =
                new RecoveryRule(
                        "http-duration",
                        "http.server.request.duration",
                        null,
                        null,
                        null,
                        true,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        0.5,
                        null,
                        null,
                        null);
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier(ruleSet(optionalOnly)).verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict())
                .as("no evidence at all must never be reported as recovered")
                .isEqualTo(RecoveryVerdict.INSUFFICIENT_DATA);
        assertThat(result.reason()).isEqualTo("NO_DATA");
    }

    @Test
    void aViolatedOptionalRuleStillPreventsRecovery() {
        var mandatory = gauge("pending", "db.client.connection.pending_requests", 0);
        var optional =
                new RecoveryRule(
                        "http-duration",
                        "http.server.request.duration",
                        null,
                        null,
                        null,
                        true,
                        MetricKind.GAUGE,
                        MetricAggregation.MAX,
                        RecoveryRule.Comparison.LTE,
                        0.5,
                        null,
                        null,
                        null);
        store.add(gaugeObservation("db.client.connection.pending_requests", END.minusSeconds(10), 0));
        store.add(gaugeObservation("http.server.request.duration", END.minusSeconds(10), 2.5));
        watermark.advance(IngestionWatermark.Signal.METRICS, END);

        var result = verifier(ruleSet(mandatory, optional)).verify(SERVICE, ACTION, START, END);

        assertThat(result.verdict()).isEqualTo(RecoveryVerdict.NOT_RECOVERED);
        assertThat(result.reason()).contains("http-duration");
    }

    private RecoveryVerifier verifier(RecoveryRuleSet rules) {
        return new RecoveryVerifier(
                rules,
                new MetricQueries(store, validators.getValidator()),
                watermark,
                new ObjectMapper());
    }

    private MetricObservation gaugeObservation(String name, Instant at, double value) {
        return new MetricObservation(
                at,
                new MetricIdentity(
                        SERVICE, "one", name, MetricKind.GAUGE, "1", Map.of("state", "used")),
                value,
                1);
    }

    private MetricObservation counterObservation(String name, Instant at, double value) {
        return new MetricObservation(
                at,
                new MetricIdentity(SERVICE, "one", name, MetricKind.COUNTER, "1", Map.of()),
                value,
                1);
    }

    private static RecoveryRule gauge(String key, String metric, double threshold) {
        return new RecoveryRule(
                key,
                metric,
                null,
                MetricKind.GAUGE,
                MetricAggregation.MAX,
                RecoveryRule.Comparison.LTE,
                threshold,
                null,
                null,
                null);
    }

    private static RecoveryRule counter(String key, String metric, double threshold) {
        return new RecoveryRule(
                key,
                metric,
                null,
                MetricKind.COUNTER,
                MetricAggregation.RAW,
                RecoveryRule.Comparison.LTE,
                threshold,
                null,
                null,
                null);
    }

    private static RecoveryRuleSet ruleSet(RecoveryRule first) {
        return ruleSet(first, null);
    }

    private static RecoveryRuleSet ruleSet(RecoveryRule first, RecoveryRule second) {
        var rules = new ArrayList<RecoveryRule>();
        rules.add(first);
        if (second != null) rules.add(second);
        return new RecoveryRuleSet(
                new RecoveryProperties(
                        true, "baseline-health-v1", 10, 60, 30, 5, 30, 4, 1000, rules));
    }

    static final class FakeStore implements MetricStore {
        final List<MetricObservation> observations = new ArrayList<>();
        int queries;

        void add(MetricObservation observation) {
            observations.add(observation);
        }

        @Override
        public List<MetricObservation> query(MetricQuery query) {
            queries++;
            return observations.stream()
                    .filter(observation -> observation.identity().name().equals(query.name()))
                    .filter(observation -> observation.identity().service().equals(query.service()))
                    .filter(observation -> observation.timestamp().isBefore(query.end()))
                    .filter(
                            observation ->
                                    !observation.timestamp().isBefore(query.start()))
                    .toList();
        }

        @Override
        public List<List<MetricObservation>> queryBatch(List<MetricQuery> queries) {
            return queries.stream().map(this::query).toList();
        }
    }
}
