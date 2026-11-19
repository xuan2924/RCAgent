package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;

import io.rcagent.common.*;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Reuses the same observed data contracts as the UI; model arguments cannot expand task scope. */
@Component
public class MultiSignalDiagnosticTools implements DiagnosticTools {
    private final MetricQueries metrics;
    private final TraceQueries traces;
    private final ServiceTopology topology;
    private final ReadinessChecks readiness;
    private final ObjectMapper json;
    private ObservationDiscovery discovery;

    @org.springframework.beans.factory.annotation.Autowired
    public MultiSignalDiagnosticTools(
            MetricQueries metrics,
            TraceQueries traces,
            ServiceTopology topology,
            ReadinessChecks readiness,
            ObjectMapper json,
            ObservationDiscovery discovery) {
        this(metrics, traces, topology, readiness, json);
        this.discovery = discovery;
    }

    public MultiSignalDiagnosticTools(
            MetricQueries metrics,
            TraceQueries traces,
            ServiceTopology topology,
            ReadinessChecks readiness,
            ObjectMapper json) {
        this.metrics = metrics;
        this.traces = traces;
        this.topology = topology;
        this.readiness = readiness;
        this.json = json;
    }

    public Result execute(TaskView task, DiagnosticModel.Call call, Runnable active) {
        JsonNode args;
        try {
            args = json.readTree(call.arguments());
        } catch (JsonProcessingException e) {
            throw invalid();
        }
        if (args == null || !args.isObject()) throw invalid();
        var start = task.start().truncatedTo(ChronoUnit.MILLIS);
        if (!start.equals(task.start())) start = start.plusMillis(1);
        var end = task.end().truncatedTo(ChronoUnit.MILLIS);
        if (!start.isBefore(end)) throw invalid();
        Object observed;
        DataReadiness.Result availability;
        String path;
        Map<String, String> query =
                new LinkedHashMap<>(
                        Map.of(
                                "service",
                                task.service(),
                                "start",
                                start.toString(),
                                "end",
                                end.toString()));
        Set<String> services = new HashSet<>(), traceIds = new HashSet<>();
        boolean hasObservations;
        switch (call.name()) {
            case "list_metrics" -> {
                fields(args, Set.of());
                // Discovery is metadata only: never counts as an observed anomaly fact supporting a root cause.
                availability = null;
                active.run();
                var result = discovery.metrics(task.service(), start, end);
                observed = result;
                hasObservations = false;
                path = "/evidence";
            }
            case "query_metrics", "compare_metric_baseline", "query_histogram_quantiles" -> {
                fields(args, Set.of("name", "kind", "aggregation", "bucketSeconds", "instance", "labelKey", "labelValue", "start", "end"));
                String name = required(args, "name"), kindValue = required(args, "kind");
                MetricKind kind;
                try {
                    kind = MetricKind.valueOf(kindValue);
                } catch (IllegalArgumentException e) {
                    throw invalid();
                }
                String instance = optionalText(args, "instance", 128);
                String labelKey = optionalText(args, "labelKey", 128);
                String labelValue = optionalText(args, "labelValue", 256);
                if ((labelKey != null) != (labelValue != null)) throw invalid();
                if (labelKey != null && !labelKey.matches("[a-zA-Z0-9._:-]{1,128}")) throw invalid();
                Instant queryStart = optionalSubInstant(args, "start", start, end, true);
                Instant queryEnd = optionalSubInstant(args, "end", start, end, false);
                if (!queryStart.isBefore(queryEnd)) throw invalid();
                availability =
                        await(
                                task.service(),
                                queryStart,
                                queryEnd,
                                DataReadiness.Signal.METRICS,
                                new DataReadiness.MetricSelection(name, kind),
                                active);
                active.run();
                MetricAggregation aggregation;
                try { aggregation=MetricAggregation.valueOf(args.path("aggregation").asText("RAW")); }
                catch(IllegalArgumentException e) { throw invalid(); }
                int bucketSeconds=args.path("bucketSeconds").asInt(60);
                var selection =
                                new MetricQuery(
                                        task.service(),
                                        name,
                                        kind,
                                        instance,
                                        queryStart,
                                        queryEnd,
                                        aggregation,
                                        bucketSeconds,
                                        "query_metrics".equals(call.name()) ? 100 : 2000,
                                        labelKey,
                                        labelValue);
                if ("compare_metric_baseline".equals(call.name())) {
                    var result=metrics.compareBaseline(selection);
                    observed=result;
                    hasObservations=!((List<?>) result.current()).isEmpty();
                } else if ("query_histogram_quantiles".equals(call.name())) {
                    var result=metrics.histogramQuantiles(selection);
                    observed=result;
                    hasObservations=!result.isEmpty();
                } else {
                    var result=metrics.query(selection);
                    observed=result;
                    hasObservations=!result.series().isEmpty();
                }
                if (hasObservations) services.add(task.service());
                query.put("start", queryStart.toString());
                query.put("end", queryEnd.toString());
                query.put("metricName", name);
                query.put("metricKind", kind.name());
                if (instance != null) query.put("instance", ObservationRedaction.redact(instance));
                path = "/evidence";
            }
            case "search_traces" -> {
                fields(args, Set.of("keyword"));
                String keyword = args.has("keyword") ? required(args, "keyword") : null;
                if (keyword != null && keyword.length() > 200) throw invalid();
                availability =
                        await(
                                task.service(),
                                start,
                                end,
                                DataReadiness.Signal.TRACES,
                                null,
                                active);
                active.run();
                var result =
                        traces.search(
                                new TraceSearch(task.service(), null, start, end, keyword, 15));
                observed = result;
                hasObservations = !result.traces().isEmpty();
                if (hasObservations) services.add(task.service());
                result.traces().forEach(trace -> traceIds.add(trace.traceId()));
                path = "/traces";
            }
            case "get_trace" -> {
                fields(args, Set.of("traceId"));
                String traceId = required(args, "traceId");
                if (!TraceId.valid(traceId)) throw invalid();
                availability =
                        await(
                                task.service(),
                                start,
                                end,
                                DataReadiness.Signal.TRACES,
                                null,
                                active);
                active.run();
                var result = traces.trace(new TraceWindow(traceId, start, end));
                // Cross-service spans are allowed only when this observed trace is anchored in the
                // task service.
                if (!result.nodes().isEmpty()
                        && result.nodes().stream()
                                .noneMatch(
                                        node ->
                                                node.span().service().equals(task.service())
                                                        || node.conflictingVariants().stream()
                                                                .anyMatch(
                                                                        variant ->
                                                                                variant.service()
                                                                                        .equals(
                                                                                                task
                                                                                                        .service()))))
                    throw new BusinessException(
                            "AGENT_SCOPE_DENIED", "调用链不包含任务服务，拒绝跨范围读取", HttpStatus.FORBIDDEN);
                observed = result;
                hasObservations = !result.nodes().isEmpty();
                if (hasObservations) traceIds.add(traceId);
                query.put("traceId", traceId);
                path = "/traces";
            }
            case "query_topology" -> {
                fields(args, Set.of());
                availability =
                        await(
                                task.service(),
                                start,
                                end,
                                DataReadiness.Signal.TRACES,
                                null,
                                active);
                active.run();
                var result = topology.query(task.service(), null, start, end, active);
                observed = result;
                hasObservations = !result.nodes().isEmpty();
                path = "/evidence";
            }
            default -> throw invalid();
        }
        active.run();
        var projection = json.valueToTree(observed);
        boolean[] excerpted = {false};
        if (call.name().equals("query_metrics")) {
            for (var series : projection.path("series")) {
                var points = series.path("points");
                var summary = (ObjectNode) series;
                summary.put("totalPoints", points.size());
                summary.put("pointsTruncated", points.size() > 30);
                if (!points.isEmpty()) {
                    var values = new DoubleSummaryStatistics();
                    for (var point : points) values.accept(point.get("value").asDouble());
                    summary.put("windowLatest", points.get(points.size()-1).get("value").asDouble());
                    summary.put("windowMin", values.getMin());
                    summary.put("windowMax", values.getMax());
                }
            }
        }
        sanitize(projection, excerpted);
        // Only retained observations can contribute service and trace references.
        if (projection.has("nodes"))
            for (var node : projection.get("nodes")) {
                var service =
                        node.has("span") ? node.path("span").path("service") : node.path("service");
                if (service.isTextual()) services.add(service.textValue());
                for (var variant : node.path("conflictingVariants")) {
                    var alternativeService = variant.path("service");
                    if (alternativeService.isTextual())
                        services.add(alternativeService.textValue());
                }
            }
        if (projection.has("candidateTraceIds"))
            for (var id : projection.get("candidateTraceIds")) traceIds.add(id.asText());
        for (var edge : projection.path("edges")) {
            if (edge.path("source").isTextual()) services.add(edge.path("source").textValue());
            if (edge.path("target").isTextual()) services.add(edge.path("target").textValue());
            for (var example : edge.path("examples")) {
                if (example.path("traceId").isTextual())
                    traceIds.add(example.path("traceId").textValue());
            }
        }
        for (var issue : projection.path("issues")) {
            if (issue.path("traceId").isTextual()) traceIds.add(issue.path("traceId").textValue());
        }
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("service", task.service());
        envelope.put("start", start.toString());
        envelope.put("end", end.toString());
        envelope.put("readiness", availability == null ? "NOT_CHECKED" : availability.state());
        envelope.put("timeRounding", "INWARD_MILLISECONDS");
        envelope.put("consistency", "INDEPENDENT_QUERIES");
        envelope.put("coverage", "UNKNOWN");
        envelope.put(
                "notice", "时间相关不是因果；Trace可能采样、缺失或存在歧义。计数只表示返回观测，不代表真实请求总量。视图可能进一步截断，导航可查看现有查询页面。");
        envelope.put("agentViewTruncated", excerpted[0]);
        envelope.put("observations", projection);
        envelope.put("navigation", Map.of("path", path, "query", query));
        try {
            String content = json.writeValueAsString(envelope);
            if (content.length() > 24000)
                throw new BusinessException(
                        "AGENT_TOOL_RESULT_LIMIT", "多信号证据超过上下文限制", HttpStatus.UNPROCESSABLE_ENTITY);
            return new Result(
                    ToolDefinitions.require(call.name()).source(),
                    content,
                    hasObservations,
                    services,
                    traceIds);
        } catch (JsonProcessingException e) {
            throw new BusinessException(
                    "TOOL_SERIALIZATION_FAILED", "查询结果无法编码", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private DataReadiness.Result await(
            String service,
            Instant start,
            Instant end,
            DataReadiness.Signal signal,
            DataReadiness.MetricSelection metric,
            Runnable active) {
        try {
            return readiness.await(
                    new DataReadiness.Target(service, start, end, Set.of(signal), metric),
                    active,
                    ignored -> {});
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("AGENT_INTERRUPTED", "诊断已中断", HttpStatus.CONFLICT);
        }
    }

    private static void fields(JsonNode args, Set<String> allowed) {
        args.fieldNames()
                .forEachRemaining(
                        name -> {
                            if (!allowed.contains(name)) throw invalid();
                        });
    }

    private static String required(JsonNode args, String key) {
        var value = args.get(key);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) throw invalid();
        return value.textValue();
    }

    private static String optionalText(JsonNode args, String key, int maxLength) {
        if (!args.has(key) || args.get(key).isNull()) return null;
        var value = args.get(key);
        if (!value.isTextual()) throw invalid();
        String text = value.textValue();
        if (text.isBlank()) return null;
        if (text.length() > maxLength) throw invalid();
        return text;
    }

    private static Instant optionalSubInstant(
            JsonNode args, String key, Instant lowerBound, Instant upperBound, boolean isStart) {
        if (!args.has(key) || args.get(key).isNull()) return isStart ? lowerBound : upperBound;
        var value = args.get(key);
        if (!value.isTextual()) throw invalid();
        Instant parsed;
        try {
            parsed = Instant.parse(value.textValue());
        } catch (DateTimeException e) {
            throw invalid();
        }
        Instant rounded = parsed.truncatedTo(ChronoUnit.MILLIS);
        if (isStart && !rounded.equals(parsed)) rounded = rounded.plusMillis(1);
        if (rounded.isBefore(lowerBound) || rounded.isAfter(upperBound)) throw invalid();
        return rounded;
    }

    private static void sanitize(JsonNode node, boolean[] excerpted) {
        if (node instanceof ArrayNode array) {
            while (array.size() > 30) {
                array.remove(array.size() - 1);
                excerpted[0] = true;
            }
            for (int i = 0; i < array.size(); i++) {
                var value = array.get(i);
                if (value.isTextual()) {
                    String redacted = ObservationRedaction.redact(value.textValue());
                    if (redacted.length() > 2000) {
                        redacted = redacted.substring(0, 2000);
                        excerpted[0] = true;
                    }
                    array.set(i, TextNode.valueOf(redacted));
                } else sanitize(value, excerpted);
            }
        } else if (node instanceof ObjectNode object) {
            var names = new ArrayList<String>();
            object.fieldNames().forEachRemaining(names::add);
            for (String key : names) {
                var value = object.get(key);
                if (ObservationRedaction.isCredentialField(key)) object.put(key, "[REDACTED]");
                else if (value.isTextual()) {
                    String redacted = ObservationRedaction.redact(value.textValue());
                    if (redacted.length() > 2000) {
                        redacted = redacted.substring(0, 2000);
                        excerpted[0] = true;
                    }
                    object.put(key, redacted);
                } else sanitize(value, excerpted);
            }
        }
    }

    private static BusinessException invalid() {
        return new BusinessException("AGENT_TOOL_INVALID", "工具或查询参数不在允许范围", HttpStatus.BAD_REQUEST);
    }
}
