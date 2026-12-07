package io.rcagent.alert;

import com.fasterxml.jackson.databind.JsonNode;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Enterprise webhook: ciName, title, priority, status, startsAt, endsAt, description. */
@Component
public class GenericWebhookAdapter implements AlertSourceAdapter {
    public String type() {
        return "generic";
    }

    public AlertWebhook parse(JsonNode body) {
        if (body == null || !body.isObject()) throw invalid();
        String status = text(body, "status");
        String title = text(body, "title");
        var labels = new LinkedHashMap<String, String>();
        labels.put("service_name", text(body, "ciName"));
        labels.put("alertname", title);
        var annotations = new LinkedHashMap<String, String>();
        String priority = optional(body, "priority");
        if (priority != null) annotations.put("priority", priority);
        String description = optional(body, "description");
        if (description != null) annotations.put("summary", description);
        Instant starts = time(text(body, "startsAt"));
        String endText = optional(body, "endsAt");
        Instant ends = endText == null ? null : time(endText);
        var alert = new AlertWebhook.Alert(status, labels, annotations, starts, ends, null);
        // The alert name is group identity: DiskFull and OOMKill on one service must never silence each other.
        // A caller-supplied groupKey is preserved and joins the group labels, so it can split alerts with one title.
        String customGroupKey = optional(body, "groupKey");
        String groupKey = customGroupKey == null ? title : customGroupKey;
        var groupLabels = new LinkedHashMap<String, String>();
        groupLabels.put("alertname", title);
        if (customGroupKey != null) {
            labels.put("group_key", customGroupKey);
            groupLabels.put("group_key", customGroupKey);
        }
        return new AlertWebhook("4", groupKey, status, "generic", groupLabels, 0L, List.of(alert));
    }

    private static String text(JsonNode body, String field) {
        String value = optional(body, field);
        if (value == null) throw invalid();
        return value;
    }

    private static String optional(JsonNode body, String field) {
        JsonNode node = body.get(field);
        return node == null || node.isNull() || !node.isTextual() || node.asText().isBlank() ? null : node.asText();
    }

    private static Instant time(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException failure) {
            throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException("INVALID_ALERT_WEBHOOK", "告警通知格式、分组、时间或大小无效", HttpStatus.BAD_REQUEST);
    }
}
