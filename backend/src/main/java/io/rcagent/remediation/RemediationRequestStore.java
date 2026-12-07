package io.rcagent.remediation;

import io.rcagent.outbox.OutboundEventRecorder;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Short transactions around conditional SQL; approval waiting itself never holds a thread or transaction. */
@Service
public class RemediationRequestStore {
    static final String AGGREGATE_TYPE = "REMEDIATION_REQUEST";

    private final RemediationRequestMapper mapper;
    private final OutboundEventRecorder events;

    public RemediationRequestStore(RemediationRequestMapper mapper, OutboundEventRecorder events) {
        this.mapper = mapper;
        this.events = events;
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
        if (mapper.insert(id, task, run, action, parameters, fingerprint, actor, ttlSeconds) != 1) {
            return false;
        }
        record(id, task, "REMEDIATION_REQUESTED");
        return true;
    }

    @Transactional
    public int decide(UUID task, UUID id, String decision, String actor, String fingerprint) {
        RemediationState state = RemediationState.decided(decision);
        int updated = mapper.decide(task, id, state.wire(), actor, fingerprint);
        if (updated == 1) record(id, task, "REMEDIATION_" + state.wire());
        return updated;
    }

    @Transactional
    public int expireOverdue(UUID task, UUID id) {
        int updated = mapper.expireOverdue(task, id);
        if (updated == 1) record(id, task, "REMEDIATION_EXPIRED");
        return updated;
    }

    /** Proactive orphan sweep: expired approvals no longer wait for a lazy read to surface. */
    @Transactional
    public int expireOverdue(int limit) {
        var rows = mapper.expireOverdueBatch(limit);
        rows.forEach(row -> record(row.id(), row.taskId(), "REMEDIATION_EXPIRED"));
        return rows.size();
    }

    /**
     * A CONSUMED row whose dispatch never settled means the worker crashed between the consume CAS
     * and the completion write. It becomes UNCERTAIN with an audit event instead of hanging forever.
     */
    @Transactional
    public int reconcileStaleConsumed(int timeoutSeconds, int limit) {
        var rows = mapper.markStaleConsumed(timeoutSeconds, limit);
        rows.forEach(row -> record(row.id(), row.taskId(), "REMEDIATION_DISPATCH_UNCERTAIN"));
        return rows.size();
    }

    @Transactional
    public int consume(UUID task, UUID id, String fingerprint) {
        int updated = mapper.consume(task, id, fingerprint);
        if (updated == 1) record(id, task, "REMEDIATION_CONSUMED");
        return updated;
    }

    @Transactional
    public int complete(
            UUID task, UUID id, long version, String state, String receipt, String failure) {
        int updated = mapper.complete(task, id, version, state, receipt, failure);
        if (updated == 1) record(id, task, dispatchEventType(state));
        return updated;
    }

    private void record(UUID id, UUID task, String eventType) {
        RemediationRequestMapper.Row row =
                mapper.find(task, id)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Remediation request disappeared inside its transaction"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", row.taskId().toString());
        payload.put("requestId", row.id().toString());
        payload.put("runId", row.runId().toString());
        payload.put("action", row.action());
        payload.put("state", row.state());
        payload.put("requestedBy", row.requestedBy());
        payload.put("decidedBy", row.decidedBy());
        payload.put("decidedAt", row.decidedAt() == null ? null : row.decidedAt().toString());
        payload.put("deadlineAt", row.deadlineAt().toString());
        payload.put("fingerprint", row.fingerprint());
        payload.put("failure", row.failure());
        payload.put("receipt", row.receipt());
        events.record(AGGREGATE_TYPE, id.toString(), eventType, payload);
    }

    private static String dispatchEventType(String state) {
        var value = RemediationState.fromWire(state);
        if (value == RemediationState.DISPATCHED) return "REMEDIATION_DISPATCHED";
        if (value == RemediationState.FAILED) return "REMEDIATION_DISPATCH_FAILED";
        return "REMEDIATION_DISPATCH_UNCERTAIN";
    }
}
