package io.rcagent.agent.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.common.BusinessException;
import io.rcagent.common.ObservationRedaction;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.changes.ChangeEventStore;
import io.rcagent.telemetry.changes.ChangeType;
import io.rcagent.telemetry.read.ReadBulkheads;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.*;

/** Read-only fourth signal: deploy/config/K8s changes for services the run is authorized to query. */
@Component
public class ChangeEventDiagnosticTools implements DiagnosticTools {
    static final int MAX_EVENTS = 20;
    private final ChangeEventStore changes;
    private final ReadBulkheads bulkheads;
    private final ObjectMapper json;

    public ChangeEventDiagnosticTools(
            ChangeEventStore changes, ReadBulkheads bulkheads, ObjectMapper json) {
        this.changes = Objects.requireNonNull(changes);
        this.bulkheads = Objects.requireNonNull(bulkheads);
        this.json = Objects.requireNonNull(json);
    }

    @Override
    public Result execute(TaskView task, DiagnosticModel.Call call, Runnable active) {
        if (!call.name().equals("query_change_events")) throw invalid();
        var args = ToolArguments.bind(call.name(), call.arguments(), ToolArguments.ChangeEvents.class);
        // The runtime removes any requested service and re-dispatches with the authorized scope.
        if (args.service() != null) throw invalid();
        ChangeType type = null;
        if (args.changeType() != null && !args.changeType().isBlank()) {
            try {
                type = ChangeType.valueOf(args.changeType());
            } catch (IllegalArgumentException unknown) {
                throw invalid();
            }
        }
        ObservationWindow window = ObservationWindow.resolve(task, args.start(), args.end());
        int limit = args.limit() == null ? MAX_EVENTS : Math.min(args.limit(), MAX_EVENTS);
        final ChangeType selectedType = type;
        active.run();
        var page =
                bulkheads.agent(
                        () ->
                                changes.query(
                                        task.service(),
                                        window.start(),
                                        window.end(),
                                        selectedType,
                                        limit + 1,
                                        0));
        active.run();
        boolean truncated = page.size() > limit;
        var events = new ArrayList<Map<String, Object>>();
        for (var event : page.stream().limit(limit).toList()) {
            var row = new LinkedHashMap<String, Object>();
            row.put("id", event.id().toString());
            row.put("service", event.service());
            row.put("environment", ObservationRedaction.redact(event.environment()));
            row.put("changeType", event.changeType().name());
            row.put("title", text(event.title(), 512));
            row.put("summary", text(event.summary(), 2000));
            row.put("versionBefore", text(event.versionBefore(), 128));
            row.put("versionAfter", text(event.versionAfter(), 128));
            row.put("actor", text(event.actor(), 128));
            row.put("source", text(event.source(), 64));
            row.put("occurredAt", event.occurredAt().toString());
            row.put("metadata", sanitize(json.valueToTree(event.metadata())));
            events.add(row);
        }
        var envelope = new LinkedHashMap<String, Object>();
        envelope.put("service", task.service());
        envelope.put("start", window.start().toString());
        envelope.put("end", window.end().toString());
        envelope.put("state", events.isEmpty() ? "NO_DATA" : "READY");
        envelope.put("events", events);
        envelope.put("truncated", truncated);
        envelope.put(
                "notice",
                "变更是外部发布的观测信号，时间接近不是因果；空结果不代表没有变更，只表示当前授权服务与窗口内未返回记录。");
        try {
            return new Result(
                    "CHANGE_EVENTS",
                    json.writeValueAsString(envelope),
                    !events.isEmpty(),
                    events.isEmpty() ? Set.of() : Set.of(task.service()));
        } catch (JsonProcessingException failure) {
            throw new BusinessException(
                    "TOOL_SERIALIZATION_FAILED", "变更事件无法编码", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private static String text(String value, int maximum) {
        String safe = ObservationRedaction.redact(value == null ? "" : value);
        return safe.length() <= maximum ? safe : safe.substring(0, maximum);
    }

    private JsonNode sanitize(JsonNode node) {
        if (node.isArray()) {
            ArrayNode copy = json.createArrayNode();
            int count = 0;
            for (JsonNode item : node) {
                if (count++ >= 20) break;
                copy.add(sanitize(item));
            }
            return copy;
        }
        if (node.isObject()) {
            ObjectNode copy = json.createObjectNode();
            var names = node.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (ObservationRedaction.isCredentialField(name)) copy.put(name, "[REDACTED]");
                else copy.set(name, sanitize(node.get(name)));
            }
            return copy;
        }
        if (node.isTextual()) return TextNode.valueOf(text(node.textValue(), 2000));
        return node;
    }

    private static BusinessException invalid() {
        return new BusinessException(
                "AGENT_TOOL_INVALID", "变更事件查询参数无效", HttpStatus.BAD_REQUEST);
    }
}
