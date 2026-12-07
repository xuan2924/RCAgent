package io.rcagent.agent.tools;

import io.rcagent.agent.model.DiagnosticModel;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.common.ObservationRedaction;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.ingest.IngestionWatermark;
import io.rcagent.telemetry.logs.LogQueries;
import io.rcagent.telemetry.logs.LogQuery;
import io.rcagent.telemetry.read.ReadBulkheads;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class LogDiagnosticTools implements DiagnosticTools {
    private final LogQueries logs;
    private final IngestionWatermark watermark;
    private final ObjectMapper json;
    private final ReadBulkheads bulkheads;

    public LogDiagnosticTools(LogQueries logs, IngestionWatermark watermark, ObjectMapper json) {
        this(logs, watermark, json, new ReadBulkheads());
    }

    /** Agent log reads take Agent read-bulkhead permits only, so a busy Agent cannot starve UI log reads. */
    @org.springframework.beans.factory.annotation.Autowired
    public LogDiagnosticTools(LogQueries logs, IngestionWatermark watermark, ObjectMapper json, ReadBulkheads bulkheads) {
        this.logs = logs;
        this.watermark = watermark;
        this.json = json;
        this.bulkheads = bulkheads;
    }

    public Result execute(TaskView task, DiagnosticModel.Call call, Runnable checkActive) {
        if (!Set.of("query_logs", "aggregate_log_patterns").contains(call.name())) throw invalid();
        String keyword, severity, traceId, instance, startText, endText;
        int offset;
        if (call.name().equals("query_logs")) {
            var args = ToolArguments.bind(call.name(), call.arguments(), ToolArguments.QueryLogs.class);
            if (args.service() != null) throw invalid();
            keyword = ToolArguments.blankToNull(args.keyword());
            severity = ToolArguments.blankToNull(args.severity());
            traceId = ToolArguments.blankToNull(args.traceId());
            instance = ToolArguments.blankToNull(args.instance());
            startText = args.start();
            endText = args.end();
            offset = args.offset() == null ? 0 : args.offset();
        } else {
            var args =
                    ToolArguments.bind(
                            call.name(), call.arguments(), ToolArguments.LogPatterns.class);
            if (args.service() != null) throw invalid();
            keyword = ToolArguments.blankToNull(args.keyword());
            severity = ToolArguments.blankToNull(args.severity());
            traceId = ToolArguments.blankToNull(args.traceId());
            instance = ToolArguments.blankToNull(args.instance());
            startText = args.start();
            endText = args.end();
            offset = 0;
        }
        ObservationWindow window = ObservationWindow.resolve(task, startText, endText);
        // Round inward, never expand the task's authorized time window.
        var start = window.start();
        var end = window.end();
        boolean lagging = !watermark.covers(IngestionWatermark.Signal.LOGS, end);
        String ingestion = lagging ? "INGESTION_LAGGING" : "CAUGHT_UP";
        checkActive.run();
        var navQuery = new LinkedHashMap<String, String>();
        navQuery.put("service", task.service());
        navQuery.put("start", start.toString());
        navQuery.put("end", end.toString());
        if (keyword != null && !keyword.isBlank()) navQuery.put("keyword", ObservationRedaction.redact(keyword));
        if (instance != null && !instance.isBlank()) navQuery.put("instance", ObservationRedaction.redact(instance));
        if (traceId != null && !traceId.isBlank()) navQuery.put("traceId", traceId);
        if (severity != null && !severity.isBlank()) navQuery.put("severity", severity);
        if ("aggregate_log_patterns".equals(call.name())) {
            if (offset != 0) throw invalid();
            var patternQuery = new LogQuery(task.service(), instance, start, end, keyword, traceId, 20, 0, severity);
            var patterns = bulkheads.agent(() -> logs.patterns(patternQuery));
            var safe = patterns.stream().map(p -> Map.of("pattern", excerpt(p.pattern()),
                    "count", p.count(), "example", excerpt(p.example()),
                    "textTruncated", p.pattern().length()>400 || p.example().length()>400)).toList();
            var scope=new EvidenceScope(task.service(),start.toString(),end.toString(),null,null,navQuery.get("instance"),null,null,patterns.size()>=20,safe.stream().anyMatch(p -> Boolean.TRUE.equals(p.get("textTruncated"))));
            return new Result("CLICKHOUSE_LOG_PATTERNS", encode(Map.of("scope",scope,"patterns", safe, "coverage", "UNKNOWN",
                    "topN", 20, "ingestion", ingestion, "navigation", Map.of("path", "/logs", "query", navQuery))), !patterns.isEmpty(),
                    patterns.isEmpty() ? Set.of() : Set.of(task.service()), Set.of(),scope,lagging);
        }
        var pageQuery = new LogQuery(task.service(), instance, start, end, keyword, traceId, 20, offset, severity);
        var page = bulkheads.agent(() -> logs.query(pageQuery));
        var rows =
                new ArrayList<>(
                        page.rows().stream()
                                .map(
                                        entry -> {
                                            Map<String, Object> row = new LinkedHashMap<>();
                                            row.put("eventId", entry.eventId());
                                            row.put("timestamp", entry.timestamp().toString());
                                            row.put("service", entry.service());
                                            row.put(
                                                    "instance",
                                                    ObservationRedaction.redact(entry.instance()));
                                            row.put("severity", entry.severity());
                                            row.put("traceId", entry.traceId());
                                            row.put("spanId", entry.spanId());
                                            String redacted =
                                                    ObservationRedaction.redact(entry.message());
                                            row.put(
                                                    "message",
                                                    redacted.substring(
                                                            0, Math.min(3000, redacted.length())));
                                            row.put("messageTruncated", redacted.length() > 3000);
                                            return row;
                                        })
                                .toList());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("service", task.service());
        data.put("start", start.toString());
        data.put("end", end.toString());
        data.put("timeRounding", "INWARD_MILLISECONDS");
        data.put("coverage", "UNKNOWN");
        data.put("ingestion", ingestion);
        data.put("queryState", page.state());
        data.put("keyword", keyword == null ? "" : ObservationRedaction.redact(keyword));
        data.put("offset", offset);
        data.put("rows", rows);
        String content;
        EvidenceScope scope;
        // The length check must include scope and navigation: appending them after trimming could
        // silently exceed the documented bound. Trim rows until the complete envelope fits.
        do {
            boolean rowsOmitted = !page.rows().isEmpty() && rows.isEmpty();
            boolean truncated = page.hasMore() || rows.size() < page.rows().size();
            data.put("truncated", truncated);
            data.put(
                    "nextOffset",
                    !rows.isEmpty()
                                    && truncated
                                    && offset + rows.size() <= 10000
                            ? offset + rows.size()
                            : null);
            data.put("returnedRowsOmitted", rowsOmitted);
            scope = new EvidenceScope(
                    task.service(),
                    start.toString(),
                    end.toString(),
                    null,
                    null,
                    navQuery.get("instance"),
                    null,
                    null,
                    page.hasMore(),
                    rows.size() < page.rows().size()
                            || rows.stream()
                                    .anyMatch(
                                            row ->
                                                    Boolean.TRUE.equals(
                                                            row.get("messageTruncated"))));
            data.put("scope", scope);
            data.put("navigation", Map.of("path", "/logs", "query", navQuery));
            content = encode(data);
            if (content.length() <= 12000) break;
            if (rows.isEmpty())
                throw new BusinessException(
                        "AGENT_TOOL_RESULT_LIMIT",
                        "日志结果超过上下文限制，请缩小时间窗或增加过滤条件",
                        HttpStatus.UNPROCESSABLE_ENTITY);
            rows.removeLast();
        } while (true);
        Set<String> traceIds = new HashSet<>();
        rows.forEach(
                row -> {
                    if (row.get("traceId") instanceof String id
                            && id.matches("(?!0{32}$)[0-9a-f]{32}")) traceIds.add(id);
                });
        return new Result(
                "CLICKHOUSE_LOGS",
                content,
                !rows.isEmpty(),
                rows.isEmpty() ? Set.of() : Set.of(task.service()),
                traceIds,scope,lagging);
    }

    private static String excerpt(String value) {
        String safe=ObservationRedaction.redact(value);
        return safe.substring(0,Math.min(400,safe.length()));
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new BusinessException(
                    "TOOL_SERIALIZATION_FAILED", "查询结果无法编码", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private static BusinessException invalid() {
        return new BusinessException("AGENT_TOOL_INVALID", "查询参数或工具不在允许范围", HttpStatus.BAD_REQUEST);
    }
}
