package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.common.ObservationRedaction;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.temporal.ChronoUnit;
import java.util.*;

@Component
public class LogDiagnosticTools implements DiagnosticTools {
    private final LogQueries logs;
    private final ReadinessChecks readiness;
    private final ObjectMapper json;

    public LogDiagnosticTools(LogQueries logs, ReadinessChecks readiness, ObjectMapper json) {
        this.logs = logs;
        this.readiness = readiness;
        this.json = json;
    }

    public Result execute(TaskView task, DiagnosticModel.Call call, Runnable checkActive) {
        if (!"query_logs".equals(call.name())) throw invalid();
        String keyword = null;
        int offset = 0;
        try {
            var args = json.readTree(call.arguments());
            if (args == null || !args.isObject() || args.size() > 2) throw invalid();
            var names = args.fieldNames();
            while (names.hasNext())
                if (!Set.of("keyword", "offset").contains(names.next())) throw invalid();
            if (args.has("keyword")) {
                if (!args.get("keyword").isTextual()
                        || args.get("keyword").textValue().length() > 256) throw invalid();
                keyword = args.get("keyword").textValue();
            }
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
        var start = task.start().truncatedTo(ChronoUnit.MILLIS);
        if (!start.equals(task.start())) start = start.plusMillis(1);
        var end = task.end().truncatedTo(ChronoUnit.MILLIS);
        if (!start.isBefore(end)) throw invalid();
        var target =
                new DataReadiness.Target(
                        task.service(), start, end, Set.of(DataReadiness.Signal.LOGS), null);
        DataReadiness.Result available;
        try {
            available = readiness.await(target, checkActive, ignored -> {});
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("AGENT_INTERRUPTED", "诊断已中断", HttpStatus.CONFLICT);
        }
        checkActive.run();
        var page =
                logs.query(
                        new LogQuery(task.service(), null, start, end, keyword, null, 20, offset));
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
        data.put("readiness", available.state());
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
        data.put(
                "navigation",
                Map.of(
                        "path",
                        "/logs",
                        "query",
                        Map.of(
                                "service",
                                task.service(),
                                "start",
                                start.toString(),
                                "end",
                                end.toString())));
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
                traceIds);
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
