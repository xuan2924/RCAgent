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
    public void validate(DiagnosticReport report) {
        var snapshot = snapshot();
        Map<UUID, Boolean> observed = new HashMap<>();
        Map<UUID, Set<String>> traces = new HashMap<>();
        Set<String> services = new HashSet<>();
        snapshot.forEach((id, result) -> {
            observed.put(id, result.hasObservations()); traces.put(id, result.traceIds()); services.addAll(result.services());
        });
        report.validate(observed, services, traces);
    }
}
