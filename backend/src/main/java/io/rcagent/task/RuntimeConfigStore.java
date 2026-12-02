package io.rcagent.task;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/** Append-only versions of runtime parameters; a claimed task is pinned to the version at claim time. */
@Repository
public class RuntimeConfigStore {
    private static final int MAX_PUBLISH_ATTEMPTS = 100;
    private final RuntimeConfigMapper mapper;
    private final ObjectMapper json = new ObjectMapper();

    public RuntimeConfigStore(RuntimeConfigMapper mapper) {
        this.mapper = mapper;
    }

    public RuntimeConfigVersion publish(RuntimeParameters parameters, String actor) {
        String content;
        try {
            content = json.writeValueAsString(parameters);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        // Each attempt re-reads max(version); a lost race on the primary key simply retries with the next number.
        for (int attempt = 1; ; attempt++) {
            try {
                return new RuntimeConfigVersion(mapper.insertNext(content, actor), parameters);
            } catch (org.springframework.dao.DuplicateKeyException collision) {
                if (attempt >= MAX_PUBLISH_ATTEMPTS) throw collision;
            }
        }
    }

    public RuntimeConfigVersion current() {
        return mapper.current().map(this::decode).orElseThrow(() -> new IllegalStateException("No runtime config published"));
    }

    public RuntimeConfigVersion forTask(UUID taskId) {
        return mapper.forTask(taskId).map(this::decode).orElseThrow(() -> new IllegalStateException("Task has no claimed config version"));
    }

    private RuntimeConfigVersion decode(RuntimeConfigRow row) {
        try {
            return new RuntimeConfigVersion(row.version(), json.readValue(row.content(), RuntimeParameters.class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
