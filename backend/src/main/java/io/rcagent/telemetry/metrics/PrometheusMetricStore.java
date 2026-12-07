package io.rcagent.telemetry.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.springframework.http.HttpStatus;

/**
 * Federated observability adapter: queries an existing Prometheus/VictoriaMetrics/Thanos through its HTTP API.
 * Every label value is escaped into a PromQL string literal; rate/quantile work runs on the remote server.
 */
public class PrometheusMetricStore implements MetricStore {
    private static final String SERVICE_LABEL = "service_name", INSTANCE_LABEL = "service_instance_id";
    private final URI base;
    private final Duration timeout;
    private final ObjectMapper json;
    private final HttpClient http;

    public PrometheusMetricStore(URI base, Duration timeout, ObjectMapper json) {
        if (base == null || !Set.of("http", "https").contains(base.getScheme()) || base.getHost() == null
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null)
            throw new IllegalArgumentException("Prometheus endpoint must be an HTTP(S) URL without credentials, query or fragment");
        this.base = URI.create(base.toString().replaceAll("/+$", ""));
        this.timeout = timeout == null ? Duration.ofSeconds(5) : timeout;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(this.timeout).build();
    }

    @Override public List<MetricObservation> query(MetricQuery query) {
        String expression = expression(query);
        var data = get("/api/v1/query_range", Map.of("query", expression,
                "start", seconds(query.start()), "end", seconds(query.end()),
                "step", Long.toString(Math.max(1, query.bucketSeconds()))));
        var result = new ArrayList<MetricObservation>();
        for (var series : matrix(data)) {
            var identity = identity(series.labels(), query);
            for (var point : series.points()) {
                if (!Double.isFinite(point.value())) continue;
                result.add(new MetricObservation(point.timestamp(), identity, point.value(), 1));
                if (result.size() > query.limit()) return List.copyOf(result);
            }
        }
        return List.copyOf(result);
    }

    /** Prometheus has no batch endpoint; the bounded batch is fanned out concurrently instead of serially. */
    @Override public List<List<MetricObservation>> queryBatch(List<MetricQuery> queries) {
        if (queries.isEmpty() || queries.size() > 10) throw new IllegalArgumentException("Invalid metric batch size");
        var futures = queries.stream().map(query -> CompletableFuture.supplyAsync(() -> query(query))).toList();
        var results = new ArrayList<List<MetricObservation>>(queries.size());
        for (var future : futures) {
            try { results.add(future.get(timeout.toSeconds() + 1, java.util.concurrent.TimeUnit.SECONDS)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw unavailable(); }
            catch (ExecutionException | TimeoutException e) { throw unavailable(); }
        }
        return List.copyOf(results);
    }

    @Override public List<MetricQueries.CounterChange> counterChanges(MetricQuery query) {
        long range = Math.max(1, Duration.between(query.start(), query.end()).getSeconds());
        String selector = selector(query);
        var increases = instant("increase(" + selector + "[" + range + "s])");
        var resets = instant("resets(" + selector + "[" + range + "s])");
        var samples = instant("count_over_time(" + selector + "[" + range + "s])");
        var byLabels = new LinkedHashMap<String, PrometheusMetricStore.Sample>();
        increases.forEach(sample -> byLabels.put(labelKey(sample.labels()), sample));
        var resetByLabels = new LinkedHashMap<String, PrometheusMetricStore.Sample>();
        resets.forEach(sample -> resetByLabels.put(labelKey(sample.labels()), sample));
        var sampleByLabels = new LinkedHashMap<String, PrometheusMetricStore.Sample>();
        samples.forEach(sample -> sampleByLabels.put(labelKey(sample.labels()), sample));
        var changes = new ArrayList<MetricQueries.CounterChange>();
        for (var entry : byLabels.entrySet()) {
            double increase = entry.getValue().value();
            var sample = sampleByLabels.get(entry.getKey());
            int count = sample == null ? 0 : (int) sample.value();
            var reset = resetByLabels.get(entry.getKey());
            var identity = identity(entry.getValue().labels(), query);
            changes.add(count < 2 ? new MetricQueries.CounterChange(identity, null, null, 0, count)
                    : new MetricQueries.CounterChange(identity, increase, increase / range, reset == null ? 0 : (int) reset.value(), count));
        }
        return List.copyOf(changes);
    }

    @Override public List<MetricQueries.GaugeMean> gaugeMeans(MetricQuery query) {
        long range = Math.max(1, Duration.between(query.start(), query.end()).getSeconds());
        return instant("avg_over_time(" + selector(query) + "[" + range + "s])").stream()
                .map(sample -> new MetricQueries.GaugeMean(identity(sample.labels(), query), sample.value(), 1))
                .toList();
    }

    @Override public List<BucketIncrease> bucketIncreases(MetricQuery query) {
        long range = Math.max(1, Duration.between(query.start(), query.end()).getSeconds());
        return instant("increase(" + selector(query) + "[" + range + "s])").stream()
                .map(sample -> new BucketIncrease(identity(sample.labels(), query), sample.value(), 1, query.start(), query.end()))
                .toList();
    }

    @Override public List<MetricQueries.Quantiles> histogramQuantiles(MetricQuery query) {
        if (!query.name().endsWith(".bucket"))
            throw new BusinessException("INVALID_QUERY", "分位数需要.bucket累计桶", HttpStatus.BAD_REQUEST);
        long range = Math.max(1, Duration.between(query.start(), query.end()).getSeconds());
        String base = query.name().substring(0, query.name().length() - ".bucket".length());
        String selector = selector(query, prometheusName(base) + "_bucket");
        var merged = new LinkedHashMap<String, double[]>();
        var identities = new LinkedHashMap<String, MetricIdentity>();
        for (int i = 0; i < 3; i++) {
            double quantile = i == 0 ? 0.5 : i == 1 ? 0.95 : 0.99;
            String expression = "histogram_quantile(" + quantile + ", sum by (le, " + SERVICE_LABEL + ", " + INSTANCE_LABEL
                    + ") (increase(" + selector + "[" + range + "s])))";
            for (var sample : instant(expression)) {
                var labelsWithoutLe = new TreeMap<>(sample.labels());
                labelsWithoutLe.remove("le");
                var identity = identity(labelsWithoutLe, query);
                identities.putIfAbsent(labelKey(sample.labels()), identity);
                merged.computeIfAbsent(labelKey(sample.labels()), key -> new double[]{Double.NaN, Double.NaN, Double.NaN})[i] = sample.value();
            }
        }
        return identities.entrySet().stream().map(entry -> {
            double[] values = merged.get(entry.getKey());
            return new MetricQueries.Quantiles(entry.getValue(), finite(values[0]), finite(values[1]), finite(values[2]));
        }).toList();
    }

    private static Double finite(double value) { return Double.isFinite(value) ? value : null; }

    private String expression(MetricQuery query) {
        String selector = selector(query);
        String overTime = switch (query.aggregation()) {
            case RAW -> selector;
            case AVG -> "avg_over_time(" + selector + "[" + Math.max(1, query.bucketSeconds()) + "s])";
            case MIN -> "min_over_time(" + selector + "[" + Math.max(1, query.bucketSeconds()) + "s])";
            case MAX -> "max_over_time(" + selector + "[" + Math.max(1, query.bucketSeconds()) + "s])";
            case LAST -> "last_over_time(" + selector + "[" + Math.max(1, query.bucketSeconds()) + "s])";
            case SUM -> "sum_over_time(" + selector + "[" + Math.max(1, query.bucketSeconds()) + "s])";
        };
        if (query.acrossInstances()) {
            overTime = switch (query.aggregation()) {
                case AVG -> "avg(" + overTime + ")";
                case MIN -> "min(" + overTime + ")";
                case MAX -> "max(" + overTime + ")";
                case SUM -> "sum(" + overTime + ")";
                default -> overTime;
            };
        }
        return overTime;
    }

    private String selector(MetricQuery query) { return selector(query, prometheusName(query.name())); }

    private String selector(MetricQuery query, String metricName) {
        var matchers = new ArrayList<String>();
        matchers.add(SERVICE_LABEL + "=" + quote(query.service()));
        if (query.instance() != null && !query.instance().isBlank())
            matchers.add(INSTANCE_LABEL + "=" + quote(query.instance()));
        if (query.labelKey() != null && !query.labelKey().isBlank())
            matchers.add(prometheusLabel(query.labelKey()) + "=" + quote(query.labelValue()));
        for (var entry : query.labelFilters().entrySet())
            matchers.add(prometheusLabel(entry.getKey()) + "=" + quote(entry.getValue()));
        return metricName + "{" + String.join(",", matchers) + "}";
    }

    private record MatrixSeries(Map<String, String> labels, List<MetricQueries.Point> points) {}
    private record Sample(Map<String, String> labels, double value) {}

    private List<MatrixSeries> matrix(JsonNode data) {
        var result = new ArrayList<MatrixSeries>();
        for (var series : data.path("result")) {
            var points = new ArrayList<MetricQueries.Point>();
            for (var value : series.path("values")) {
                double number = value.path(1).asDouble(Double.NaN);
                if (Double.isFinite(number)) points.add(new MetricQueries.Point(
                        Instant.ofEpochMilli((long) (value.path(0).asDouble() * 1000)), number, 1, false));
            }
            result.add(new MatrixSeries(labels(series.path("metric")), List.copyOf(points)));
        }
        return result;
    }

    private List<Sample> instant(String expression) {
        var data = get("/api/v1/query", Map.of("query", expression, "time", seconds(Instant.now())));
        var result = new ArrayList<Sample>();
        for (var series : data.path("result")) {
            double number = series.path("value").path(1).asDouble(Double.NaN);
            if (Double.isFinite(number)) result.add(new Sample(labels(series.path("metric")), number));
        }
        return result;
    }

    private JsonNode get(String path, Map<String, String> parameters) {
        String query = parameters.entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(java.util.stream.Collectors.joining("&"));
        var request = HttpRequest.newBuilder(URI.create(base + path + "?" + query))
                .timeout(timeout).header("Accept", "application/json").GET().build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw unavailable();
            JsonNode root = json.readTree(response.body());
            if (!"success".equals(root.path("status").asText())) throw unavailable();
            return root.path("data");
        } catch (java.io.IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static String seconds(Instant time) { return String.format(Locale.ROOT, "%.3f", time.toEpochMilli() / 1000.0); }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }
    private static String prometheusName(String name) { return name.replaceAll("[^a-zA-Z0-9_:]", "_"); }
    private static String prometheusLabel(String key) { return key.replaceAll("[^a-zA-Z0-9_]", "_"); }

    private static Map<String, String> labels(JsonNode node) {
        var labels = new TreeMap<String, String>();
        node.fields().forEachRemaining(entry -> labels.put(entry.getKey(), entry.getValue().asText()));
        labels.remove("__name__");
        return labels;
    }

    private MetricIdentity identity(Map<String, String> labels, MetricQuery query) {
        String service = labels.getOrDefault(SERVICE_LABEL, query.service());
        String instance = query.acrossInstances() ? "*" : labels.getOrDefault(INSTANCE_LABEL,
                query.instance() == null ? "" : query.instance());
        String unit = labels.getOrDefault("otel_source_unit", "unspecified");
        var remaining = new TreeMap<>(labels);
        remaining.remove(SERVICE_LABEL); remaining.remove(INSTANCE_LABEL); remaining.remove("otel_source_unit");
        return new MetricIdentity(service, instance, query.name(), query.kind(), unit, remaining);
    }

    private static String labelKey(Map<String, String> labels) { return new TreeMap<>(labels).toString(); }

    private static BusinessException unavailable() {
        return new BusinessException("PROMETHEUS_UNAVAILABLE", "联邦观测存储暂不可用，请稍后重试", HttpStatus.SERVICE_UNAVAILABLE);
    }
}
