package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;

/** Shared observed materials, not shared model conversation or private reasoning. */
public final class RunEvidence {
    private final UUID task, run;
    private final Map<UUID, DiagnosticTools.Result> records = new ConcurrentHashMap<>();
    public RunEvidence(UUID task, UUID run) { this.task = task; this.run = run; }
    public void requireOwner(UUID task, UUID run) {
        if (!this.task.equals(task) || !this.run.equals(run)) throw new BusinessException("EVIDENCE_RUN_MISMATCH", "证据账本不属于当前运行", HttpStatus.CONFLICT);
    }
    public void saved(UUID id, DiagnosticTools.Result result) { records.put(id, result); }
    public Map<UUID, DiagnosticTools.Result> snapshot() { return Map.copyOf(records); }
    private static boolean observationQuery(DiagnosticTools.Result result) {
        return !Set.of("KNOWLEDGE", "ROLE_SUMMARIES", "WORKSPACE").contains(result.source());
    }
    public boolean hasObservationQuery() { return records.values().stream().anyMatch(RunEvidence::observationQuery); }
    public void validate(DiagnosticReport report) {
        report.validateRecommendations();
        var snapshot = snapshot();
        Map<UUID, Boolean> observed = new HashMap<>();
        Map<UUID, Set<String>> traces = new HashMap<>();
        Set<String> services = new HashSet<>();
        snapshot.forEach((id, result) -> {
            observed.put(id, result.hasObservations()); traces.put(id, result.traceIds()); services.addAll(result.services());
        });
        report.validate(observed, services, traces);
        for (var observation : report.observations()) {
            if (observation.evidenceIds().stream().noneMatch(id -> observationQuery(snapshot.get(id))))
                throw new BusinessException("REPORT_OBSERVATION_REFERENCE_INVALID", "关键观测必须引用当前运行的观测查询，不能仅引用知识或委派摘要", HttpStatus.UNPROCESSABLE_ENTITY);
        }
    }
}
