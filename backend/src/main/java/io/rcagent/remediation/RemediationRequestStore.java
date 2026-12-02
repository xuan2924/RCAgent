package io.rcagent.remediation;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Short transactions around conditional SQL; approval waiting itself never holds a thread or transaction. */
@Service
public class RemediationRequestStore {
    private final RemediationRequestMapper mapper;

    public RemediationRequestStore(RemediationRequestMapper mapper) {
        this.mapper = mapper;
    }

    public Optional<UUID> publishedRun(UUID task) {
        return mapper.publishedRun(task);
    }

    public Optional<RemediationRequestMapper.Row> find(UUID task, UUID id) {
        return mapper.find(task, id);
    }

    public List<RemediationRequestMapper.Row> list(UUID task) {
        return mapper.list(task);
    }

    @Transactional
    public boolean insert(
            UUID id,
            UUID task,
            UUID run,
            String action,
            String parameters,
            String fingerprint,
            String actor,
            int ttlSeconds) {
        return mapper.insert(id, task, run, action, parameters, fingerprint, actor, ttlSeconds) == 1;
    }

    @Transactional
    public int decide(UUID task, UUID id, String decision, String actor, String fingerprint) {
        String state = "APPROVE".equals(decision) ? "APPROVED" : "REJECTED";
        return mapper.decide(task, id, state, actor, fingerprint);
    }

    @Transactional
    public int expireOverdue(UUID task, UUID id) {
        return mapper.expireOverdue(task, id);
    }

    @Transactional
    public int consume(UUID task, UUID id, String fingerprint) {
        return mapper.consume(task, id, fingerprint);
    }

    @Transactional
    public int complete(
            UUID task, UUID id, long version, String state, String receipt, String failure) {
        return mapper.complete(task, id, version, state, receipt, failure);
    }
}
