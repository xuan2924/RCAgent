package io.rcagent.telemetry.logs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 读取时把日志 message 解析为 body、业务属性与协议字段；存储格式不变，无法解析的文本只填 body。 */
public final class LogPayloadParser {
    static final int MAX_DEPTH = 4;
    private static final Set<String> ENVELOPE_KEYS = Set.of("body", "attributes", "scope", "scopeVersion", "scopeAttributes",
            "scopeSchemaUrl", "eventName", "flags", "eventTimeUnixNano", "observedTimeUnixNano", "timestampBasis",
            "severityText", "droppedAttributes");
    private static final List<String> BODY_KEYS = List.of("body", "message", "msg", "error", "err", "detail", "summary");

    record Field(String key, String value, boolean empty) {}
    record Parsed(String body, boolean structured, List<Field> attributes, List<Field> protocol) {}

    private final ObjectMapper json;

    public LogPayloadParser(ObjectMapper json) { this.json = json; }

    public Parsed parse(String message) {
        JsonNode node = unwrap(message, MAX_DEPTH);
        if (node == null || !(node.isObject() || node.isArray())) {
            String body = node != null && node.isTextual() ? node.asText() : message;
            return new Parsed(body, false, List.of(), List.of());
        }
        if (node.isArray()) {
            return new Parsed("JSON 数组（" + node.size() + " 项）", true,
                    List.of(new Field("items", node.toString(), false)), List.of());
        }
        boolean envelope = node.has("body") || node.has("attributes") || node.has("eventTimeUnixNano") || node.has("timestampBasis");
        var attributes = new ArrayList<Field>();
        var protocol = new ArrayList<Field>();
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            String key = entry.getKey();
            JsonNode value = entry.getValue();
            if (envelope) {
                if (key.equals("body")) continue;
                if (key.equals("attributes")) { flatten(attributes, "", value); continue; }
                if (key.equals("scopeAttributes")) { if (value.isObject() && value.size() > 0) flatten(attributes, key, value); continue; }
                if (ENVELOPE_KEYS.contains(key)) { protocol.add(new Field(key, scalar(value), emptyNoise(key, value))); continue; }
            } else if (key.equals("body") || key.equals("message") || key.equals("msg")) {
                continue;
            }
            flatten(attributes, key, value, true);
        }
        return new Parsed(extractBody(node, message), true, List.copyOf(attributes), List.copyOf(protocol));
    }

    private void flatten(List<Field> out, String prefix, JsonNode value) { flatten(out, prefix, value, false); }

    private void flatten(List<Field> out, String prefix, JsonNode value, boolean keyed) {
        if (value.isObject() && !(prefix.isEmpty() && keyed)) {
            Iterator<Map.Entry<String, JsonNode>> it = value.fields();
            if (!it.hasNext()) { return; }
            while (it.hasNext()) {
                var entry = it.next();
                flatten(out, prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey(), entry.getValue(), true);
            }
            return;
        }
        if (prefix.isEmpty() || isEmpty(value)) return;
        out.add(new Field(prefix, scalar(value), false));
    }

    private String extractBody(JsonNode node, String fallback) {
        for (String key : BODY_KEYS) {
            JsonNode value = node.get(key);
            if (value == null) continue;
            if (value.isTextual() && !value.asText().isBlank()) return value.asText();
            if (value.isObject()) {
                String inner = extractBody(value, "");
                return inner.isEmpty() ? value.toString() : inner;
            }
            if (!isEmpty(value)) return scalar(value);
        }
        return fallback;
    }

    private static boolean isEmpty(JsonNode value) {
        return value == null || value.isNull() || value.isMissingNode() || value.isTextual() && value.asText().isEmpty()
                || (value.isArray() || value.isObject()) && value.isEmpty();
    }

    private static boolean emptyNoise(String key, JsonNode value) {
        return isEmpty(value) || key.equals("droppedAttributes") && value.asLong(-1) == 0;
    }

    private static String scalar(JsonNode value) {
        if (value == null || value.isMissingNode()) return "-";
        if (value.isNull()) return "null";
        return value.isTextual() ? value.asText() : value.toString();
    }

    /** 递归解开被多层转义的 JSON 字符串，失败时返回 null，绝不抛出。 */
    private JsonNode unwrap(String raw, int depth) {
        if (raw == null || depth <= 0) return null;
        String trimmed = raw.trim();
        boolean structured = trimmed.startsWith("{") || trimmed.startsWith("[")
                || trimmed.startsWith("\"") && (trimmed.contains("{\\\"") || trimmed.contains("{\"") || trimmed.contains("[\\\""));
        if (!structured) return null;
        try {
            JsonNode parsed = json.readTree(trimmed);
            if (parsed != null && parsed.isTextual()) {
                JsonNode inner = unwrap(parsed.asText(), depth - 1);
                return inner != null ? inner : parsed;
            }
            return parsed;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return null;
        }
    }
}
