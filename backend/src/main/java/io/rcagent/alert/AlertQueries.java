package io.rcagent.alert;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

@Service
public class AlertQueries {
    public record Page<T>(List<T> items, boolean hasMore, String nextCursor) {
        public Page {
            items = List.copyOf(items);
        }
    }

    public record Detail(AlertView alert, Map<String, String> labels) {
        public Detail {
            labels = Map.copyOf(labels);
        }
    }

    public record EventView(
            String id,
            String alertId,
            String groupId,
            String status,
            Instant startsAt,
            Instant endsAt,
            Map<String, String> annotations,
            String groupKey,
            String receiver,
            Instant firstReceivedAt,
            Instant lastReceivedAt,
            long deliveries,
            long truncatedAlerts,
            String taskOutcome) {
        public EventView {
            annotations = Map.copyOf(annotations);
        }
    }

    private final AlertReadMapper mapper;
    private final ObjectMapper json;

    public AlertQueries(AlertReadMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    public Page<AlertView> list(
            String service, AlertLifecycle.Status status, String before, int limit) {
        limit(limit, 100);
        if (service != null && !service.matches("[a-zA-Z0-9._:-]{1,128}")) throw invalid();
        if (before != null) get(before);
        var rows = mapper.list(service, status == null ? null : status.name(), before, limit + 1);
        boolean more = rows.size() > limit;
        var items = assemble(rows.stream().limit(limit).toList());
        return new Page<>(items, more, more ? items.getLast().id() : null);
    }

    public AlertView get(String id) {
        id(id);
        return assemble(List.of(mapper.find(id).orElseThrow(AlertQueries::missing))).getFirst();
    }

    public Detail detail(String id) {
        var alert = get(id);
        return new Detail(alert, fields(mapper.labels(id).orElseThrow(AlertQueries::missing)));
    }

    public Page<EventView> events(String id, String before, int limit) {
        limit(limit, 10);
        get(id);
        if (before != null) {
            id(before);
            if (!mapper.eventCursorExists(id, before)) throw invalid();
        }
        var rows = mapper.events(id, before, limit + 1);
        boolean more = rows.size() > limit;
        var items =
                rows.stream()
                        .limit(limit)
                        .map(
                                event ->
                                        new EventView(
                                                event.id(),
                                                event.alertId(),
                                                event.groupId(),
                                                event.status(),
                                                event.startsAt(),
                                                event.endsAt(),
                                                fields(event.annotations()),
                                                event.groupKey(),
                                                event.receiver(),
                                                event.firstReceivedAt(),
                                                event.lastReceivedAt(),
                                                event.deliveries(),
                                                event.truncatedAlerts(),
                                                event.taskOutcome()))
                        .toList();
        return new Page<>(items, more, more ? items.getLast().id() : null);
    }

    private List<AlertView> assemble(List<AlertView> rows) {
        var ids = new HashSet<UUID>();
        rows.forEach(
                row -> {
                    if (row.taskId() != null) ids.add(row.taskId());
                });
        var states = new HashMap<UUID, String>();
        if (!ids.isEmpty()) {
            mapper.taskStates(ids).forEach(task -> states.put(task.id(), task.status()));
        }
        return rows.stream()
                .map(
                        row ->
                                new AlertView(
                                        row.id(),
                                        row.source(),
                                        row.service(),
                                        row.name(),
                                        row.status(),
                                        row.startsAt(),
                                        row.endsAt(),
                                        row.createdAt(),
                                        row.lastReceivedAt(),
                                        row.taskId(),
                                        states.get(row.taskId())))
                .toList();
    }

    private Map<String, String> fields(String value) {
        try {
            Map<String, String> fields =
                    json.readValue(value, new TypeReference<Map<String, String>>() {});
            if (fields == null || fields.values().stream().anyMatch(Objects::isNull))
                throw archiveInvalid();
            return fields;
        } catch (JsonProcessingException invalidData) {
            throw archiveInvalid();
        }
    }

    private static BusinessException archiveInvalid() {
        return new BusinessException(
                "ALERT_ARCHIVE_INVALID", "告警归档字段无法读取", HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private static void id(String id) {
        if (id == null || !id.matches("[0-9a-f]{64}")) throw invalid();
    }

    private static void limit(int limit, int max) {
        if (limit < 1 || limit > max) throw invalid();
    }

    private static BusinessException invalid() {
        return new BusinessException("INVALID_ALERT_QUERY", "告警查询参数或游标无效", HttpStatus.BAD_REQUEST);
    }

    private static BusinessException missing() {
        return new BusinessException("ALERT_NOT_FOUND", "告警归档不存在", HttpStatus.NOT_FOUND);
    }
}
