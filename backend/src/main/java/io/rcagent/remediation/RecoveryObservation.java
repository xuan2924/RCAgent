package io.rcagent.remediation;

import io.rcagent.telemetry.*;

import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;

/** Assessment of observed identities, not of the control operation's success. */
@Component
public class RecoveryObservation {
    public record Scope(
            UUID epoch,
            long revision,
            Instant start,
            Instant end,
            VerificationProperties criteria) {}

    public record Result(
            String verdict,
            String reason,
            Map<String, Double> values,
            List<CriterionResult> criteria) {
        public Result(String verdict, String reason, Map<String, Double> values) {
            this(verdict, reason, values, List.of());
        }
    }

    private final MetricQueries metrics;

    public RecoveryObservation(MetricQueries metrics) {
        this.metrics = metrics;
    }

    public Result evaluate(Scope scope) {
        var selections = new ArrayList<MetricQuery>();
        for (String service : List.of("mock-orders", "mock-gateway")) {
            selections.add(selection(scope, service, "mock.scenario.revision", MetricKind.GAUGE));
            selections.add(
                    selection(scope, service, "http.server.request.count", MetricKind.COUNTER));
            selections.add(selection(scope, service, "log.error.count", MetricKind.COUNTER));
        }
        for (String name :
                List.of(
                        "db.client.connection.pending_requests",
                        "db.client.connection.count",
                        "db.client.connection.max")) {
            selections.add(selection(scope, "mock-orders", name, MetricKind.GAUGE));
        }
        var batch = metrics.queryBatch(selections);
        var loaded = new HashMap<String, MetricQueries.Result>();
        for (int i = 0; i < selections.size(); i++) {
            loaded.put(selections.get(i).service() + "/" + selections.get(i).name(), batch.get(i));
        }
        var values = new LinkedHashMap<String, Double>();
        var criteria = new ArrayList<CriterionResult>();
        for (String service : List.of("mock-orders", "mock-gateway")) {
            check(
                    criteria,
                    values,
                    service + ".revision",
                    service,
                    "mock.scenario.revision",
                    (double) scope.revision(),
                    () -> {
                        var points =
                                points(
                                        loaded,
                                        scope,
                                        service,
                                        "mock.scenario.revision",
                                        MetricKind.GAUGE,
                                        "1",
                                        Map.of("source", "mock"));
                        coverage(scope, points.navigableKeySet());
                        boolean matches =
                                points.values().stream()
                                        .allMatch(value -> value == scope.revision());
                        return new Measurement(
                                points.lastEntry().getValue(),
                                points.size(),
                                matches ? "PASS" : "INSUFFICIENT",
                                matches ? "REVISION_MATCHES" : "SOURCE_REVISION_CHANGED");
                    });
            check(
                    criteria,
                    values,
                    service + ".requests",
                    service,
                    "http.server.request.count",
                    0d,
                    () -> {
                        var requests =
                                points(
                                        loaded,
                                        scope,
                                        service,
                                        "http.server.request.count",
                                        MetricKind.COUNTER,
                                        "1",
                                        Map.of("source", "mock"));
                        coverage(scope, requests.navigableKeySet());
                        double count = delta(requests, requests.navigableKeySet());
                        return new Measurement(
                                count,
                                requests.size(),
                                count > 0 ? "PASS" : "INSUFFICIENT",
                                count > 0
                                        ? "OBSERVED_POSITIVE_REQUEST_DELTA"
                                        : "COUNTER_RESET_OR_NO_REQUESTS");
                    });
            check(
                    criteria,
                    values,
                    service + ".errorRatio",
                    service,
                    "log.error.count/http.server.request.count",
                    scope.criteria().maxErrorRatio(),
                    () -> {
                        var requests =
                                points(
                                        loaded,
                                        scope,
                                        service,
                                        "http.server.request.count",
                                        MetricKind.COUNTER,
                                        "1",
                                        Map.of("source", "mock"));
                        var errors =
                                points(
                                        loaded,
                                        scope,
                                        service,
                                        "log.error.count",
                                        MetricKind.COUNTER,
                                        "1",
                                        Map.of("source", "mock"));
                        checkMonotonic(requests, requests.navigableKeySet(), "COUNTER_RESET_OR_NO_REQUESTS");
                        checkMonotonic(errors, errors.navigableKeySet(), "COUNTER_RESET_OR_NO_REQUESTS");
                        var times = new TreeSet<>(requests.keySet());
                        times.retainAll(errors.keySet());
                        coverage(scope, times);
                        double count = delta(requests, times);
                        double errorCount = delta(errors, times);
                        if (count <= 0 || errorCount > count) {
                            throw new Insufficient("COUNTER_RESET_OR_NO_REQUESTS", times.size());
                        }
                        return measured(
                                errorCount / count, times.size(), scope.criteria().maxErrorRatio());
                    });
        }
        check(
                criteria,
                values,
                "pool.peakPending",
                "mock-orders",
                "db.client.connection.pending_requests",
                (double) scope.criteria().maxPending(),
                () -> {
                    var pending =
                            points(
                                    loaded,
                                    scope,
                                    "mock-orders",
                                    "db.client.connection.pending_requests",
                                    MetricKind.GAUGE,
                                    "1",
                                    Map.of("source", "mock"));
                    coverage(scope, pending.navigableKeySet());
                    if (pending.values().stream().anyMatch(value -> value < 0)) {
                        throw new Insufficient("INVALID_POOL_SAMPLES", pending.size());
                    }
                    return measured(
                            Collections.max(pending.values()),
                            pending.size(),
                            scope.criteria().maxPending());
                });
        check(
                criteria,
                values,
                "pool.peakUtilization",
                "mock-orders",
                "db.client.connection.count/db.client.connection.max",
                scope.criteria().maxPoolUtilization(),
                () -> {
                    var used =
                            points(
                                    loaded,
                                    scope,
                                    "mock-orders",
                                    "db.client.connection.count",
                                    MetricKind.GAUGE,
                                    "{connection}",
                                    Map.of("source", "mock", "state", "used"));
                    var max =
                            points(
                                    loaded,
                                    scope,
                                    "mock-orders",
                                    "db.client.connection.max",
                                    MetricKind.GAUGE,
                                    "{connection}",
                                    Map.of("source", "mock"));
                    var times = new TreeSet<>(used.keySet());
                    times.retainAll(max.keySet());
                    coverage(scope, times);
                    double peak = 0;
                    for (var time : times) {
                        if (used.get(time) < 0
                                || max.get(time) <= 0
                                || used.get(time) > max.get(time)) {
                            throw new Insufficient("INVALID_POOL_SAMPLES", times.size());
                        }
                        peak = Math.max(peak, used.get(time) / max.get(time));
                    }
                    return measured(peak, times.size(), scope.criteria().maxPoolUtilization());
                });
        var missing =
                criteria.stream().filter(item -> item.status().equals("INSUFFICIENT")).findFirst();
        boolean failed = criteria.stream().anyMatch(item -> item.status().equals("FAIL"));
        String verdict =
                missing.isPresent()
                        ? "INSUFFICIENT_DATA"
                        : failed ? "NOT_RECOVERED" : "SIMULATED_RECOVERED";
        String reason =
                missing.map(CriterionResult::reason)
                        .orElse(
                                failed
                                        ? "OBSERVED_LIMIT_EXCEEDED"
                                        : "OBSERVED_REQUESTS_AND_POOL_WITHIN_LIMITS");
        return new Result(verdict, reason, Map.copyOf(values), List.copyOf(criteria));
    }

    private record Measurement(double value, int count, String status, String reason) {}

    private static Measurement measured(double value, int count, double threshold) {
        return new Measurement(
                value,
                count,
                value <= threshold ? "PASS" : "FAIL",
                value <= threshold ? "WITHIN_LIMIT" : "LIMIT_EXCEEDED");
    }

    private static void check(
            List<CriterionResult> criteria,
            Map<String, Double> values,
            String name,
            String service,
            String metric,
            Double threshold,
            java.util.function.Supplier<Measurement> observation) {
        try {
            var measured = observation.get();
            values.put(name, measured.value());
            criteria.add(
                    new CriterionResult(
                            name,
                            service,
                            metric,
                            measured.value(),
                            threshold,
                            measured.count(),
                            measured.status(),
                            measured.reason()));
        } catch (Insufficient missing) {
            criteria.add(
                    new CriterionResult(
                            name,
                            service,
                            metric,
                            null,
                            threshold,
                            missing.count,
                            "INSUFFICIENT",
                            missing.getMessage()));
        }
    }

    private static MetricQuery selection(
            Scope scope, String service, String name, MetricKind kind) {
        return new MetricQuery(
                service,
                name,
                kind,
                service + ":" + scope.epoch(),
                scope.start(),
                scope.end(),
                MetricAggregation.RAW,
                1,
                2000);
    }

    private NavigableMap<Instant, Double> points(
            Map<String, MetricQueries.Result> loaded,
            Scope scope,
            String service,
            String name,
            MetricKind kind,
            String unit,
            Map<String, String> labels) {
        var result = loaded.get(service + "/" + name);
        if (result.truncated()) {
            throw new Insufficient("QUERY_TRUNCATED", 0);
        }
        var expectedLabels = MockMetricSelector.labels(kind, unit, labels);
        var selected =
                result.series().stream()
                        .filter(
                                series ->
                                        series.identity().service().equals(service)
                                                && series.identity()
                                                        .instance()
                                                        .equals(service + ":" + scope.epoch())
                                                && series.identity().name().equals(name)
                                                && series.identity().kind() == kind
                                                && series.identity().unit().equals(unit)
                                                && series.identity()
                                                        .labels()
                                                        .equals(expectedLabels))
                        .toList();
        if (selected.size() != 1) {
            throw new Insufficient("MISSING_OR_AMBIGUOUS_SERIES", 0);
        }
        var points = new TreeMap<Instant, Double>();
        for (var point : selected.getFirst().points()) {
            if (point.timestamp().isBefore(scope.start())
                    || !point.timestamp().isBefore(scope.end())
                    || point.partial()
                    || point.sampleCount() != 1
                    || !Double.isFinite(point.value())) {
                throw new Insufficient("INVALID_SAMPLE", points.size());
            }
            var old = points.putIfAbsent(point.timestamp(), point.value());
            if (old != null && Double.compare(old, point.value()) != 0) {
                throw new Insufficient("CONFLICTING_SAMPLE", points.size());
            }
        }
        return points;
    }

    private static void coverage(Scope scope, NavigableSet<Instant> times) {
        long window = Duration.between(scope.start(), scope.end()).toMillis();
        if (times.size() < scope.criteria().minSamples()
                || Duration.between(times.first(), times.last()).toMillis() < window / 2
                || Duration.between(scope.start(), times.first()).toMillis() > window / 4
                || Duration.between(times.last(), scope.end()).toMillis() > window / 4) {
            throw new Insufficient("INSUFFICIENT_TEMPORAL_COVERAGE", times.size());
        }
    }

    private static double delta(Map<Instant, Double> values, NavigableSet<Instant> times) {
        checkMonotonic(values, times, "COUNTER_RESET");
        return values.get(times.last()) - values.get(times.first());
    }

    private static void checkMonotonic(Map<Instant, Double> values, NavigableSet<Instant> times, String reason) {
        Double prior = null;
        for (var time : times) {
            double value = values.get(time);
            if (value < 0 || prior != null && value < prior) {
                throw new Insufficient(reason, times.size());
            }
            prior = value;
        }
    }

    private static final class Insufficient extends IllegalArgumentException {
        private final int count;

        Insufficient(String reason, int count) {
            super(reason);
            this.count = count;
        }
    }
}
