package io.rcagent.telemetry.changes;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.telemetry.read.TelemetryTime;
import jakarta.validation.Validator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Bounded ingestion and querying of the change-event signal. */
@Service
public class ChangeEventService {
    private static final int MAX_METADATA_BYTES = 64 * 1024;
    private final ChangeEventStore store;
    private final Validator validator;
    private final ObjectMapper json;

    public ChangeEventService(ChangeEventStore store, Validator validator, ObjectMapper json) {
        this.store = store;
        this.validator = validator;
        this.json = json;
    }

    public record Page(List<ChangeEvent> events, boolean hasMore, Integer nextOffset, String state) {}

    public UUID record(ChangeEventRequest request) {
        var event = request.toEvent();
        if (!validator.validate(request).isEmpty() || !TelemetryTime.supported(event.occurredAt()))
            throw new BusinessException("INVALID_CHANGE", "变更事件须有合法服务、类型、标题、来源与 1970–2105 年发生时间", HttpStatus.BAD_REQUEST);
        try {
            if (json.writeValueAsBytes(event.metadata()).length > MAX_METADATA_BYTES)
                throw new BusinessException("CHANGE_METADATA_TOO_LARGE", "变更事件元数据超过 64 KiB", HttpStatus.PAYLOAD_TOO_LARGE);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("INVALID_CHANGE", "变更事件元数据无法编码", HttpStatus.BAD_REQUEST);
        }
        store.insert(event);
        return event.id();
    }

    public Page query(String service, Instant start, Instant end, ChangeType type, int limit, int offset) {
        validateQuery(service, start, end, limit, offset);
        var found = store.query(service, start, end, type, limit + 1, offset);
        boolean more = found.size() > limit;
        var events = List.copyOf(found.subList(0, Math.min(found.size(), limit)));
        return new Page(events, more, more && offset + limit <= 10000 ? offset + limit : null,
                events.isEmpty() ? "NO_DATA" : "READY");
    }

    private void validateQuery(String service, Instant start, Instant end, int limit, int offset) {
        if (service != null && !service.matches("[a-zA-Z0-9._:-]{1,128}") || start == null || end == null
                || !TelemetryTime.supported(start) || !TelemetryTime.supportedEnd(end)
                || start.getNano() % 1000000 != 0 || end.getNano() % 1000000 != 0 || !start.isBefore(end)
                || Duration.between(start, end).compareTo(Duration.ofHours(24)) > 0
                || limit < 1 || limit > 200 || offset < 0 || offset > 10000)
            throw new BusinessException("INVALID_QUERY", "变更查询须为毫秒精度、递增且最长 24 小时，每页 1–200 条", HttpStatus.BAD_REQUEST);
    }
}
