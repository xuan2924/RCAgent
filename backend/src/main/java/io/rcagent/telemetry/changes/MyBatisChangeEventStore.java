package io.rcagent.telemetry.changes;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisChangeEventStore implements ChangeEventStore {
    private final ChangeEventMapper mapper;
    private final ObjectMapper json;

    public MyBatisChangeEventStore(ChangeEventMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Override public boolean insert(ChangeEvent event) {
        try {
            return mapper.insert(event.id(), event.service(), event.environment(), event.changeType().name(),
                    event.title(), event.summary(), event.versionBefore(), event.versionAfter(), event.actor(),
                    event.source(), event.occurredAt(), json.writeValueAsString(event.metadata())) == 1;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("CHANGE_ENCODING_FAILED", "变更事件元数据无法编码", HttpStatus.BAD_REQUEST);
        }
    }

    @Override public List<ChangeEvent> query(String service, Instant start, Instant end, ChangeType type, int limit, int offset) {
        return mapper.query(service, start, end, type == null ? null : type.name(), limit, offset).stream()
                .map(this::event)
                .toList();
    }

    private ChangeEvent event(ChangeEventMapper.Row row) {
        try {
            return new ChangeEvent(row.id(), row.service(), row.environment(), ChangeType.valueOf(row.changeType()),
                    row.title(), row.summary(), row.versionBefore(), row.versionAfter(), row.actor(), row.source(),
                    row.occurredAt(), json.readValue(row.metadata(), Map.class));
        } catch (IllegalArgumentException | java.io.IOException invalid) {
            throw new BusinessException("CHANGE_DATA_INVALID", "变更事件存储内容无效，不视为空结果", HttpStatus.BAD_GATEWAY);
        }
    }
}
