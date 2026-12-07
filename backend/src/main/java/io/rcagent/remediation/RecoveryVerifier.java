package io.rcagent.remediation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.common.BusinessException;
import io.rcagent.telemetry.ingest.IngestionWatermark;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.read.ReadBulkheads;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Re-queries real ClickHouse metric aggregates against the declarative rule document. Every rule is
 * evaluated; a single violated rule is enough for NOT_RECOVERED, while missing data is never treated
 * as a healthy zero. The verifier has no scenario branches: new scenarios are new rules.
 */
@Component
public class RecoveryVerifier {
    private static final int QUERY_BATCH = 10;
    private static final int MAX_SERIES = 2000;
    private static final int MAX_RECORDED_SERIES = 50;
    private static final int MAX_REASON = 200;

    private final RecoveryRuleSet rules;
    private final MetricQueries metrics;
    private final IngestionWatermark watermark;
    private final ObjectMapper json;
    private final ReadBulkheads bulkheads;

    public RecoveryVerifier(
            RecoveryRuleSet rules,
            MetricQueries metrics,
            IngestionWatermark watermark,
            ObjectMapper json) {
        this(rules, metrics, watermark, json, new ReadBulkheads());
    }

    /** Recovery re-checks take their own read-bulkhead permits, never the UI or Agent budget. */
    @org.springframework.beans.factory.annotation.Autowired
    public RecoveryVerifier(
            RecoveryRuleSet rules,
            MetricQueries metrics,
            IngestionWatermark watermark,
            ObjectMapper json,
            ReadBulkheads bulkheads) {
        this.rules = rules;
        this.metrics = metrics;
        this.watermark = watermark;
        this.json = json;
        this.bulkheads = bulkheads;
    }

    public RecoveryVerdict verify(
            String service, String action, Instant windowStart, Instant windowEnd) {
        ObjectNode observations = json.createObjectNode();
        observations.put("ingestion", "CAUGHT_UP");
        observations.put("service", service);
        observations.put("action", action);
        observations.put("windowStart", windowStart.toString());
        observations.put("windowEnd", windowEnd.toString());
        observations.put("ruleSet", rules.key());
        List<RecoveryRule> configured =
                rules.rules().stream().filter(rule -> rule.matches(service, action)).toList();
        if (configured.isEmpty()) {
            observations.put("noMatchingRules", true);
            return new RecoveryVerdict(
                    RecoveryVerdict.INSUFFICIENT_DATA, reason("NO_MATCHING_RULES"), observations);
        }
        if (!watermark.covers(IngestionWatermark.Signal.METRICS, windowEnd)) {
            observations.put("ingestion", "INGESTION_LAGGING");
            return new RecoveryVerdict(
                    RecoveryVerdict.INSUFFICIENT_DATA,
                    reason("INGESTION_LAGGING"),
                    observations);
        }

        ArrayNode outcomes = observations.putArray("rules");
        boolean notMet = false;
        String firstNotMet = null;
        boolean insufficient = false;
        boolean anyEvaluated = false;
        String firstInsufficient = null;
        try {
            List<Result> results = evaluate(configured, service, windowStart, windowEnd);
            for (int index = 0; index < configured.size(); index++) {
                RecoveryRule rule = configured.get(index);
                ObjectNode node = outcomes.addObject();
                node.put("key", rule.key());
                node.put("metric", rule.metric());
                node.put("kind", rule.kind().name());
                node.put("aggregation", rule.aggregation().name());
                node.put("comparison", rule.comparison().name());
                node.put("threshold", rule.threshold());
                Outcome outcome = rule.kind() == MetricKind.COUNTER
                        ? counterOutcome(rule, results.get(index), node)
                        : gaugeOutcome(rule, results.get(index).result(), node);
                node.put("status", outcome.status());
                if (outcome.detail() != null) node.put("detail", outcome.detail());
                if ("NOT_MET".equals(outcome.status()) || "MET".equals(outcome.status())) {
                    anyEvaluated = true;
                }
                if ("NOT_MET".equals(outcome.status()) && !notMet) {
                    notMet = true;
                    firstNotMet = rule.key();
                }
                if ("INSUFFICIENT".equals(outcome.status()) && !insufficient) {
                    insufficient = true;
                    firstInsufficient = rule.key() + ":" + outcome.detail();
                }
            }
        } catch (RuntimeException queryFailure) {
            observations.put("queryFailure", failureCode(queryFailure));
            return new RecoveryVerdict(
                    RecoveryVerdict.INSUFFICIENT_DATA,
                    reason("OBSERVATION_QUERY_FAILED"),
                    observations);
        }
        if (notMet) {
            return new RecoveryVerdict(
                    RecoveryVerdict.NOT_RECOVERED, reason("RULE_NOT_MET:" + firstNotMet), observations);
        }
        if (insufficient) {
            return new RecoveryVerdict(
                    RecoveryVerdict.INSUFFICIENT_DATA,
                    reason("INSUFFICIENT_DATA:" + firstInsufficient),
                    observations);
        }
        if (!anyEvaluated) {
            // Every matching rule was optional and had no data: there is no evidence to pass.
            return new RecoveryVerdict(
                    RecoveryVerdict.INSUFFICIENT_DATA, reason("NO_DATA"), observations);
        }
        return new RecoveryVerdict(
                RecoveryVerdict.RECOVERED, reason("ALL_RULES_MET"), observations);
    }

    private List<Result> evaluate(
            List<RecoveryRule> configured,
            String service,
            Instant windowStart,
            Instant windowEnd) {
        int bucketSeconds =
                (int)
                        Math.max(
                                1,
                                Math.min(
                                        3600,
                                        Duration.between(windowStart, windowEnd).getSeconds()));
        List<MetricQuery> queries = new ArrayList<>(configured.size());
        for (RecoveryRule rule : configured) {
            queries.add(
                    new MetricQuery(
                            rule.effectiveService(service),
                            rule.metric(),
                            rule.kind(),
                            blankToNull(rule.instance()),
                            windowStart,
                            windowEnd,
                            rule.kind() == MetricKind.COUNTER
                                    ? MetricAggregation.RAW
                                    : rule.aggregation(),
                            bucketSeconds,
                            MAX_SERIES,
                            blankToNull(rule.labelKey()),
                            blankToNull(rule.labelValue())));
        }
        List<Result> results = new ArrayList<>(queries.size());
        for (int index = 0; index < queries.size(); index += QUERY_BATCH) {
            var chunk = queries.subList(index, Math.min(queries.size(), index + QUERY_BATCH));
            var projected = bulkheads.recovery(() -> metrics.queryBatch(chunk));
            for (int offset = 0; offset < chunk.size(); offset++) {
                results.add(new Result(chunk.get(offset), projected.get(offset)));
            }
        }
        return results;
    }

    private Outcome gaugeOutcome(RecoveryRule rule, MetricQueries.Result result, ObjectNode node) {
        if (result.truncated()) return Outcome.insufficient("TRUNCATED");
        if (result.series().isEmpty()) return missing(rule);
        ArrayNode seriesNodes = node.putArray("series");
        boolean notMet = false;
        boolean empty = false;
        int recorded = 0;
        for (MetricQueries.Series series : result.series()) {
            ArrayNode values = null;
            if (recorded++ < MAX_RECORDED_SERIES) {
                ObjectNode seriesNode = seriesNodes.addObject();
                seriesNode.put("instance", series.identity().instance());
                seriesNode.set("labels", json.valueToTree(series.identity().labels()));
                values = seriesNode.putArray("values");
            }
            if (series.points().isEmpty()) {
                empty = true;
                continue;
            }
            for (MetricQueries.Point point : series.points()) {
                if (values != null) values.add(point.value());
                if (!rule.accepts(point.value())) notMet = true;
            }
        }
        if (recorded > MAX_RECORDED_SERIES) node.put("seriesTruncated", true);
        if (notMet) return Outcome.notMet();
        if (empty) return missing(rule);
        return Outcome.met();
    }

    /** Optional rules tolerate absent series; a present series still has to satisfy the rule. */
    private static Outcome missing(RecoveryRule rule) {
        return rule.optional() ? Outcome.skipped() : Outcome.insufficient("NO_DATA");
    }

    private Outcome counterOutcome(
            RecoveryRule rule, Result result, ObjectNode node) {
        // Server-side reset-aware increase avoids the raw 2000-row ceiling that used to make recovery inconclusive.
        List<MetricQueries.CounterChange> changes;
        try {
            changes = bulkheads.recovery(() -> metrics.counterChanges(result.query()));
        } catch (BusinessException invalid) {
            return Outcome.insufficient(invalid.code());
        }
        if (changes.isEmpty()) return missing(rule);
        ArrayNode seriesNodes = node.putArray("series");
        boolean notMet = false;
        String insufficientDetail = null;
        int recorded = 0;
        for (MetricQueries.CounterChange change : changes) {
            ObjectNode seriesNode = null;
            if (recorded++ < MAX_RECORDED_SERIES) {
                seriesNode = seriesNodes.addObject();
                seriesNode.put("instance", change.identity().instance());
                seriesNode.set("labels", json.valueToTree(change.identity().labels()));
            }
            if (change.increase() == null) {
                // Too few samples prove no increase at all; calling this a reset invents a cause.
                if (insufficientDetail == null) insufficientDetail = "NO_INCREASE";
                if (seriesNode != null) seriesNode.put("status", "NO_INCREASE");
                continue;
            }
            if (seriesNode != null) {
                seriesNode.put("increase", change.increase());
                seriesNode.put("rate", change.rate());
                seriesNode.put("resets", change.resets());
                seriesNode.put("samples", change.samples());
            }
            if (!rule.accepts(change.increase())) {
                notMet = true;
                if (seriesNode != null) seriesNode.put("status", "NOT_MET");
            } else if (change.resets() > 0) {
                // A reset destroys the absolute counter identity; the window increase is a lower
                // bound, so it cannot prove recovery.
                if (insufficientDetail == null) insufficientDetail = "COUNTER_RESET";
                if (seriesNode != null) seriesNode.put("status", "COUNTER_RESET");
            } else if (seriesNode != null) {
                seriesNode.put("status", "MET");
            }
        }
        if (recorded > MAX_RECORDED_SERIES) node.put("seriesTruncated", true);
        if (notMet) return Outcome.notMet();
        if (insufficientDetail != null) return Outcome.insufficient(insufficientDetail);
        return Outcome.met();
    }

    private static String failureCode(RuntimeException failure) {
        if (failure instanceof BusinessException business) return business.code();
        return failure.getClass().getSimpleName();
    }

    private static String reason(String value) {
        return value.length() <= MAX_REASON ? value : value.substring(0, MAX_REASON);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private record Result(MetricQuery query, MetricQueries.Result result) {}

    private record Outcome(String status, String detail) {
        static Outcome met() {
            return new Outcome("MET", null);
        }

        static Outcome notMet() {
            return new Outcome("NOT_MET", null);
        }

        static Outcome insufficient(String detail) {
            return new Outcome("INSUFFICIENT", detail);
        }

        static Outcome skipped() {
            return new Outcome("SKIPPED", "OPTIONAL_NO_DATA");
        }
    }
}
