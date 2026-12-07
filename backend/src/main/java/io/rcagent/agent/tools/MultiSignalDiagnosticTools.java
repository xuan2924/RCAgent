package io.rcagent.agent.tools;

import io.rcagent.agent.model.DiagnosticModel;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;

import io.rcagent.common.*;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.ingest.IngestionWatermark;
import io.rcagent.telemetry.metrics.MetricAggregation;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.metrics.MetricQueries;
import io.rcagent.telemetry.metrics.MetricQuery;
import io.rcagent.telemetry.signals.ObservationDiscovery;
import io.rcagent.telemetry.read.ReadBulkheads;
import io.rcagent.telemetry.signals.ServiceTopology;
import io.rcagent.telemetry.traces.SpanStatus;
import io.rcagent.telemetry.traces.TraceId;
import io.rcagent.telemetry.traces.TraceQueries;
import io.rcagent.telemetry.traces.TraceSearch;
import io.rcagent.telemetry.traces.TraceWindow;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;

/** Reuses the same observed data contracts as the UI; model arguments cannot expand task scope. */
@Component
public class MultiSignalDiagnosticTools implements DiagnosticTools {
    private final MetricQueries metrics;
    private final TraceQueries traces;
    private final ServiceTopology topology;
    private final IngestionWatermark watermark;
    private final ObjectMapper json;
    private ObservationDiscovery discovery;
    private ReadBulkheads bulkheads = new ReadBulkheads();

    @org.springframework.beans.factory.annotation.Autowired
    public MultiSignalDiagnosticTools(
            MetricQueries metrics,
            TraceQueries traces,
            ServiceTopology topology,
            IngestionWatermark watermark,
            ObjectMapper json,
            ObservationDiscovery discovery,
            ReadBulkheads bulkheads) {
        this(metrics, traces, topology, watermark, json, discovery);
        this.bulkheads = bulkheads;
    }

    public MultiSignalDiagnosticTools(
            MetricQueries metrics,
            TraceQueries traces,
            ServiceTopology topology,
            IngestionWatermark watermark,
            ObjectMapper json,
            ObservationDiscovery discovery) {
        this(metrics, traces, topology, watermark, json);
        this.discovery = discovery;
    }

    public MultiSignalDiagnosticTools(
            MetricQueries metrics,
            TraceQueries traces,
            ServiceTopology topology,
            IngestionWatermark watermark,
            ObjectMapper json) {
        this.metrics = metrics;
        this.traces = traces;
        this.topology = topology;
        this.watermark = watermark;
        this.json = json;
    }

    public Result execute(TaskView task, DiagnosticModel.Call call, Runnable active) {
        ObservationWindow window;
        String metricName = null, metricKind = null, instance = null, labelKey = null, labelValue = null;
        String traceId = null;
        Object observed;
        boolean lagging;
        String path;
        Map<String, String> query = new LinkedHashMap<>();
        query.put("service", task.service());
        Set<String> services = new HashSet<>(), traceIds = new HashSet<>();
        boolean hasObservations;
        switch (call.name()) {
            case "list_metrics" -> {
                var args =
                        ToolArguments.bind(
                                call.name(), call.arguments(), ToolArguments.ListMetrics.class);
                if (args.service() != null) throw invalid();
                window = new ObservationWindow(task.start(), task.end());
                // Discovery is metadata only: never counts as an observed anomaly fact supporting a root cause.
                lagging = false;
                active.run();
                var result =
                        bulkheads.agent(
                                () ->
                                        discovery.metrics(
                                                task.service(), window.start(), window.end()));
                observed = result;
                hasObservations = false;
                path = "/evidence";
            }
            case "query_metrics", "compare_metric_baseline", "query_histogram_quantiles" -> {
                var args =
                        ToolArguments.bind(
                                call.name(), call.arguments(), ToolArguments.Metrics.class);
                if (args.service() != null) throw invalid();
                window = ObservationWindow.resolve(task, args.start(), args.end());
                metricName = args.name();
                metricKind = args.kind();
                MetricKind kind = MetricKind.valueOf(metricKind);
                instance = ToolArguments.blankToNull(args.instance());
                labelKey = ToolArguments.blankToNull(args.labelKey());
                labelValue = ToolArguments.blankToNull(args.labelValue());
                if ((labelKey != null) != (labelValue != null)) throw invalid();
                if (labelKey != null && !labelKey.matches("[a-zA-Z0-9._:-]{1,128}")) throw invalid();
                lagging = !watermark.covers(IngestionWatermark.Signal.METRICS, window.end());
                active.run();
                MetricAggregation aggregation =
                        args.aggregation() == null
                                ? MetricAggregation.RAW
                                : MetricAggregation.valueOf(args.aggregation());
                int bucketSeconds = args.bucketSeconds() == null ? 60 : args.bucketSeconds();
                var selection =
                                new MetricQuery(
                                        task.service(),
                                        metricName,
                                        kind,
                                        instance,
                                        window.start(),
                                        window.end(),
                                        aggregation,
                                        bucketSeconds,
                                        "query_metrics".equals(call.name()) ? 100 : 2000,
                                        labelKey,
                                        labelValue);
                if ("compare_metric_baseline".equals(call.name())) {
                    var result=bulkheads.agent(() -> metrics.compareBaseline(selection));
                    observed=result;
                    hasObservations=!((List<?>) result.current()).isEmpty();
                } else if ("query_histogram_quantiles".equals(call.name())) {
                    var result=bulkheads.agent(() -> metrics.histogramQuantiles(selection));
                    observed=result;
                    hasObservations=!result.isEmpty();
                } else {
                    var result=bulkheads.agent(() -> metrics.query(selection));
                    observed=result;
                    hasObservations=!result.series().isEmpty();
                }
                if (hasObservations) services.add(task.service());
                query.put("metricName", metricName);
                query.put("metricKind", metricKind);
                if (instance != null) query.put("instance", ObservationRedaction.redact(instance));
                if (labelKey != null) { query.put("labelKey", labelKey); query.put("labelValue", ObservationRedaction.isCredentialField(labelKey)?"[REDACTED]":ObservationRedaction.redact(labelValue)); }
                path = "/metrics";
            }
            case "search_traces" -> {
                var args =
                        ToolArguments.bind(
                                call.name(), call.arguments(), ToolArguments.SearchTraces.class);
                if (args.service() != null) throw invalid();
                window = ObservationWindow.resolve(task, args.start(), args.end());
                String keyword = ToolArguments.blankToNull(args.keyword());
                SpanStatus status = null;
                if (args.status() != null && !args.status().isBlank()) {
                    try {
                        status = SpanStatus.valueOf(args.status());
                    } catch (IllegalArgumentException unknown) {
                        throw invalid();
                    }
                }
                lagging = !watermark.covers(IngestionWatermark.Signal.TRACES, window.end());
                active.run();
                var search =
                        new TraceSearch(
                                task.service(),
                                null,
                                window.start(),
                                window.end(),
                                keyword,
                                15,
                                status,
                                args.minDurationMs(),
                                null);
                if (status != null) query.put("status", status.name());
                if (args.minDurationMs() != null)
                    query.put("minDurationMs", args.minDurationMs().toString());
                var result = bulkheads.agent(() -> traces.search(search));
                observed = result;
                hasObservations = !result.traces().isEmpty();
                if (hasObservations) services.add(task.service());
                result.traces().forEach(trace -> traceIds.add(trace.traceId()));
                path = "/traces";
            }
            case "get_trace" -> {
                var args =
                        ToolArguments.bind(
                                call.name(), call.arguments(), ToolArguments.GetTrace.class);
                window = ObservationWindow.resolve(task, args.start(), args.end());
                traceId = args.traceId();
                if (!TraceId.valid(traceId)) throw invalid();
                lagging = !watermark.covers(IngestionWatermark.Signal.TRACES, window.end());
                active.run();
                var traceWindow = new TraceWindow(traceId, window.start(), window.end());
                var result = bulkheads.agent(() -> traces.trace(traceWindow));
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
                var args =
                        ToolArguments.bind(
                                call.name(), call.arguments(), ToolArguments.Topology.class);
                if (args.service() != null) throw invalid();
                window = ObservationWindow.resolve(task, args.start(), args.end());
                lagging = !watermark.covers(IngestionWatermark.Signal.TRACES, window.end());
                active.run();
                var result = bulkheads.agent(() -> topology.query(task.service(), null, window.start(), window.end(), active));
                observed = result;
                hasObservations = !result.nodes().isEmpty();
                path = "/evidence";
            }
            default -> throw invalid();
        }
        var start = window.start();
        var end = window.end();
        query.put("start", start.toString());
        query.put("end", end.toString());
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
        envelope.put("ingestion", lagging ? "INGESTION_LAGGING" : "CAUGHT_UP");
        envelope.put("timeRounding", "INWARD_MILLISECONDS");
        envelope.put("consistency", "INDEPENDENT_QUERIES");
        envelope.put("coverage", "UNKNOWN");
        envelope.put(
                "notice", "时间相关不是因果；Trace可能采样、缺失或存在歧义。计数只表示返回观测，不代表真实请求总量。视图可能进一步截断，导航可查看现有查询页面。");
        boolean baseline="compare_metric_baseline".equals(call.name());
        var scope=new EvidenceScope(task.service(),start.toString(),end.toString(),baseline?start.minus(Duration.between(start,end)).toString():null,
                baseline?start.toString():null,query.get("instance"),query.get("labelKey"),query.get("labelValue"),projection.path("truncated").asBoolean(false),excerpted[0]);
        envelope.put("scope",scope);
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
                    traceIds,scope,lagging);
        } catch (JsonProcessingException e) {
            throw new BusinessException(
                    "TOOL_SERIALIZATION_FAILED", "查询结果无法编码", HttpStatus.INTERNAL_SERVER_ERROR);
        }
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
