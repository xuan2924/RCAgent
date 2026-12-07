package io.rcagent.telemetry.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Contract tests against a real HTTP surface: only PromQL and URL encoding cross the seam. */
class PrometheusMetricStoreTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z"), END = START.plusSeconds(60);
    private final List<URI> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private PrometheusMetricStore store;
    private Function<String, String> responder = query -> matrix("{\"service_name\":\"orders\",\"service_instance_id\":\"i-1\",\"route\":\"/orders\",\"state\":\"used\"}", "2");

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI());
            byte[] body = responder.apply(exchange.getRequestURI().getRawQuery()).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        store = new PrometheusMetricStore(URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                Duration.ofSeconds(2), new ObjectMapper());
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void queryRangeUsesPromQlWithEscapedLabelsAndParsesMatrix() {
        var query = new MetricQuery("orders", "latency", MetricKind.GAUGE, "i-1", START, END,
                MetricAggregation.AVG, 60, 100, "route", "/orders", Map.of("state", "used"), false);
        var rows = store.query(query);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.value()).isEqualTo(2.0);
            assertThat(row.identity().service()).isEqualTo("orders");
            assertThat(row.identity().instance()).isEqualTo("i-1");
            assertThat(row.identity().labels()).containsEntry("route", "/orders").containsEntry("state", "used")
                    .doesNotContainKeys("service_name", "service_instance_id");
        });
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst().getPath()).isEqualTo("/api/v1/query_range");
        String promQl = decodedQuery(requests.getFirst());
        assertThat(promQl).contains("avg_over_time(latency{service_name=\"orders\",service_instance_id=\"i-1\"")
                .contains("route=\"/orders\"").contains("state=\"used\"");
    }

    @Test void labelValuesCannotBreakOutOfThePromQlStringLiteral() {
        var query = new MetricQuery("orders", "latency", MetricKind.GAUGE, null, START, END,
                MetricAggregation.RAW, 60, 100, "route", "x\" or vector(1)", Map.of("k8s.pod.name", "pod\"7"), false);
        store.query(query);
        String promQl = decodedQuery(requests.getFirst());
        assertThat(promQl).contains("route=\"x\\\" or vector(1)\"").contains("k8s_pod_name=\"pod\\\"7\"");
    }

    @Test void counterChangesPushIncreaseResetsAndSampleCountToPrometheus() {
        responder = query -> {
            if (query.contains("count_over_time")) return vector("{\"service_name\":\"orders\",\"service_instance_id\":\"i-1\"}", "3");
            if (query.contains("resets")) return vector("{\"service_name\":\"orders\",\"service_instance_id\":\"i-1\"}", "1");
            return vector("{\"service_name\":\"orders\",\"service_instance_id\":\"i-1\"}", "5");
        };
        var query = new MetricQuery("orders", "requests_total", MetricKind.COUNTER, null, START, END,
                MetricAggregation.RAW, 60, 100);
        var changes = store.counterChanges(query);
        assertThat(changes).singleElement().satisfies(change -> {
            assertThat(change.increase()).isEqualTo(5.0);
            assertThat(change.rate()).isEqualTo(5.0 / 60);
            assertThat(change.resets()).isEqualTo(1);
            assertThat(change.samples()).isEqualTo(3);
        });
        assertThat(requests).hasSize(3);
        assertThat(requests).allSatisfy(request -> assertThat(request.getPath()).isEqualTo("/api/v1/query"));
        assertThat(decodedQuery(requests.get(0))).contains("increase(requests_total{service_name=\"orders\"}[60s])");
    }

    @Test void bucketIncreasesKeepLeAndQuantilesUseHistogramQuantile() {
        responder = query -> query.contains("histogram_quantile")
                ? vector("{\"service_name\":\"orders\",\"le\":\"1.0\"}", "0.7")
                : vector("{\"service_name\":\"orders\",\"le\":\"+Inf\"}", "4");
        var query = new MetricQuery("orders", "duration.bucket", MetricKind.COUNTER, null, START, END,
                MetricAggregation.RAW, 60, 100);
        var buckets = store.bucketIncreases(query);
        assertThat(buckets).singleElement().satisfies(bucket -> {
            assertThat(bucket.identity().labels()).containsEntry("le", "+Inf");
            assertThat(bucket.increase()).isEqualTo(4.0);
        });
        var quantiles = store.histogramQuantiles(query);
        assertThat(quantiles).singleElement().satisfies(value -> assertThat(value.p50()).isEqualTo(0.7));
        assertThat(requests).anySatisfy(request -> assertThat(decodedQuery(request))
                .contains("histogram_quantile(0.5, sum by (le, service_name, service_instance_id)"));
    }

    @Test void batchFansOutAllSelections() {
        responder = query -> matrix("{\"service_name\":\"orders\",\"service_instance_id\":\"i-1\"}", "1");
        var query = new MetricQuery("orders", "latency", MetricKind.GAUGE, null, START, END, MetricAggregation.RAW, 60, 10);
        var result = store.queryBatch(List.of(query, query, query));
        assertThat(result).hasSize(3);
        assertThat(requests).hasSize(3);
    }

    private static String decodedQuery(URI uri) {
        return URLDecoder.decode(uri.getRawQuery(), StandardCharsets.UTF_8);
    }
    private static String matrix(String labels, String value) {
        return "{\"status\":\"success\",\"data\":{\"resultType\":\"matrix\",\"result\":[{\"metric\":" + labels
                + ",\"values\":[[1767225600.000,\"" + value + "\"]]}]}}";
    }
    private static String vector(String labels, String value) {
        return "{\"status\":\"success\",\"data\":{\"resultType\":\"vector\",\"result\":[{\"metric\":" + labels
                + ",\"value\":[1767225600.000,\"" + value + "\"]}]}}";
    }
}
