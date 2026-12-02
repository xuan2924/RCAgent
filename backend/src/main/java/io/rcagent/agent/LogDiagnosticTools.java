package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.common.ObservationRedaction;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.*;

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
        String keyword = null, severity = null, traceId = null, instance = null;
        int offset = 0;
        ObservationWindow window;
        try {
            var args = json.readTree(call.arguments());
            if (args == null || !args.isObject() || args.size() > 7) throw invalid();
            window = ObservationWindow.resolve(task,args);
            var names = args.fieldNames();
            while (names.hasNext())
                if (!Set.of("keyword", "offset", "severity", "traceId", "instance", "start", "end").contains(names.next())) throw invalid();
            if (args.has("keyword")) {
                if (!args.get("keyword").isTextual()
                        || args.get("keyword").textValue().length() > 256) throw invalid();
                keyword = args.get("keyword").textValue();
            }
            for (String key : List.of("severity", "traceId", "instance"))
                if (args.has(key) && !args.get(key).isTextual()) throw invalid();
            severity = args.has("severity") ? args.get("severity").textValue() : null;
            traceId = args.has("traceId") ? args.get("traceId").textValue() : null;
            instance = args.has("instance") ? args.get("instance").textValue() : null;
            if (args.has("offset")) {
                if (!args.get("offset").isIntegralNumber() || !args.get("offset").canConvertToInt())
                    throw invalid();
                offset = args.get("offset").intValue();
                if (offset < 0 || offset > 10000) throw invalid();
            }
        } catch (JsonProcessingException e) {
            throw invalid();
        }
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
        do {
            data.put("truncated", page.hasMore() || rows.size() < page.rows().size());
            data.put(
                    "nextOffset",
                    !rows.isEmpty()
                                    && (page.hasMore() || rows.size() < page.rows().size())
                                    && offset + rows.size() <= 10000
                            ? offset + rows.size()
                            : null);
            content = encode(data);
            if (content.length() <= 12000) break;
            if (rows.isEmpty()) throw invalid();
            rows.removeLast();
        } while (true);
        data.put("returnedRowsOmitted", !page.rows().isEmpty() && rows.isEmpty());
        var scope=new EvidenceScope(task.service(),start.toString(),end.toString(),null,null,navQuery.get("instance"),null,null,page.hasMore(),rows.size()<page.rows().size() || rows.stream().anyMatch(row -> Boolean.TRUE.equals(row.get("messageTruncated"))));
        data.put("scope",scope);
        data.put("navigation", Map.of("path", "/logs", "query", navQuery));
        Set<String> traceIds = new HashSet<>();
        rows.forEach(
                row -> {
                    if (row.get("traceId") instanceof String id
                            && id.matches("(?!0{32}$)[0-9a-f]{32}")) traceIds.add(id);
                });
        return new Result(
                "CLICKHOUSE_LOGS",
                encode(data),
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
