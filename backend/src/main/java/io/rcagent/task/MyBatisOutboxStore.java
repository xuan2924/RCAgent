package io.rcagent.task;

import org.springframework.stereotype.Repository;

import java.util.*;

@Repository
public class MyBatisOutboxStore implements OutboxStore {
    private final OutboxMapper mapper;

    public MyBatisOutboxStore(OutboxMapper mapper) {
        this.mapper = mapper;
    }

    public List<OutboxEntry> claim(UUID token) {
        return mapper.claim(token);
    }

    public void sent(List<UUID> ids, UUID token) {
        if (!ids.isEmpty()) mapper.sent(ids, token);
    }

    public void retry(List<UUID> ids, UUID token) {
        if (!ids.isEmpty()) mapper.retry(ids, token);
    }
}
