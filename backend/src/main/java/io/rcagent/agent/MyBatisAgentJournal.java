package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.*;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class MyBatisAgentJournal implements AgentJournal {
    private final AgentMapper mapper;
    private final TaskMapper tasks;
    private final SchedulingProperties scheduling;
    private final ObjectMapper json;
    public MyBatisAgentJournal(AgentMapper mapper, TaskMapper tasks, SchedulingProperties scheduling, ObjectMapper json) {
        this.mapper = mapper; this.tasks = tasks; this.scheduling = scheduling; this.json = json;
    }
    public TaskView checkActive(UUID task, UUID run) {
        fence(task, run, false);
        return tasks.find(task).orElseThrow(MyBatisAgentJournal::lost);
    }
    private void fence(UUID task, UUID run, boolean lock) {
        if (Thread.currentThread().isInterrupted() || mapper.active(task, run, scheduling.timeoutSeconds(), lock).isEmpty()) throw lost();
        // Lock acquisition may have waited; evaluate wall-clock expiry again after ownership is locked.
        if (lock && mapper.active(task, run, scheduling.timeoutSeconds(), false).isEmpty()) throw lost();
    }
    @Transactional
    public void event(UUID task, UUID run, String type, String summary) {
        fence(task, run, true);
        mapper.event(task, run, type, summary);
    }
    @Transactional
    public UUID evidence(UUID task, UUID run, DiagnosticTools.Result result) {
        fence(task, run, true);
        UUID id = UUID.randomUUID();
        mapper.evidence(id, task, run, result.source(), result.content(), result.hasObservations());
        mapper.event(task, run, "EVIDENCE_SAVED", id + ": " + result.source() + (result.hasObservations() ? " 有观测；覆盖未知" : " 未获得观测"));
        return id;
    }
    @Transactional
    public void report(UUID task, UUID run, DiagnosticReport report) {
        fence(task, run, true);
        try { mapper.report(task, run, json.writeValueAsString(report)); }
        catch (JsonProcessingException e) { throw new BusinessException("REPORT_SERIALIZATION_FAILED", "报告无法保存", HttpStatus.INTERNAL_SERVER_ERROR); }
    }
    private static BusinessException lost() { return new BusinessException("LEASE_LOST", "诊断运行已失去执行权限", HttpStatus.CONFLICT); }
}
