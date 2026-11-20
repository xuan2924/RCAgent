package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Repository
public class MyBatisAgentJournal implements AgentJournal {
    private final AgentMapper mapper;
    private final TaskMapper tasks;
    private final SchedulingProperties scheduling;
    private final ObjectMapper json;
    private org.springframework.context.ApplicationEventPublisher events = event -> {};

    private io.rcagent.alert.AlertMapper alerts;
    private InvocationLedger ledger;

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void modelStart(UUID id,UUID task,UUID run,String role,UUID child,int round,String mode) { fence(task,run,true); ledger.start(id,task,run,role,child,round,mode); }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void modelFinish(UUID id,String state,DiagnosticModel.Usage usage,long ms) { ledger.finish(id,state,usage,ms); }
    @Transactional
    public void event(UUID task,UUID run,String type,String summary,UUID invocation) {
        fence(task,run,true); mapper.toolEvent(task,run,type,summary,invocation); events.publishEvent(new TaskEventCreated(task));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public MyBatisAgentJournal(AgentMapper mapper, TaskMapper tasks, SchedulingProperties scheduling,
            ObjectMapper json, org.springframework.context.ApplicationEventPublisher events, io.rcagent.alert.AlertMapper alerts, InvocationLedger ledger) {
        this(mapper, tasks, scheduling, json, events);
        this.alerts = alerts;
        this.ledger = ledger;
    }

    public List<io.rcagent.alert.AlertMapper.Context> alertContext(UUID task) { return alerts.taskContext(task); }

    public MyBatisAgentJournal(
            AgentMapper mapper,
            TaskMapper tasks,
            SchedulingProperties scheduling,
            ObjectMapper json,
            org.springframework.context.ApplicationEventPublisher events) {
        this(mapper, tasks, scheduling, json);
        this.events = events;
    }

    public MyBatisAgentJournal(
            AgentMapper mapper,
            TaskMapper tasks,
            SchedulingProperties scheduling,
            ObjectMapper json) {
        this.mapper = mapper;
        this.tasks = tasks;
        this.scheduling = scheduling;
        this.json = json;
    }

    public TaskView checkActive(UUID task, UUID run) {
        fence(task, run, false);
        return tasks.find(task).orElseThrow(MyBatisAgentJournal::lost);
    }

    private void fence(UUID task, UUID run, boolean lock) {
        if (Thread.currentThread().isInterrupted()
                || mapper.active(task, run, scheduling.timeoutSeconds(), lock).isEmpty())
            throw lost();
        // Lock acquisition may have waited; evaluate wall-clock expiry again after ownership is
        // locked.
        if (lock && mapper.active(task, run, scheduling.timeoutSeconds(), false).isEmpty())
            throw lost();
    }

    @Transactional
    public void event(UUID task, UUID run, String type, String summary) {
        fence(task, run, true);
        mapper.event(task, run, type, summary);
        events.publishEvent(new TaskEventCreated(task));
    }

    @Transactional
    public UUID evidence(UUID task, UUID run, DiagnosticTools.Result result) {
        fence(task, run, true);
        return saveEvidence(task, run, result, false, null);
    }

    @Transactional
    public UUID evidence(UUID task, UUID run, DiagnosticTools.Result result, boolean checkpoint) {
        fence(task, run, true);
        return saveEvidence(task, run, result, checkpoint, null);
    }

    @Transactional
    public UUID evidence(UUID task, UUID run, DiagnosticTools.Result result, boolean checkpoint, UUID invocation) {
        fence(task, run, true);
        return saveEvidence(task, run, result, checkpoint, invocation);
    }

    private UUID saveEvidence(
            UUID task, UUID run, DiagnosticTools.Result result, boolean checkpoint, UUID invocation) {
        if (checkpoint && !ToolDefinitions.checkpointSource(result.source()))
            throw checkpointFailure();
        UUID id = UUID.randomUUID();
        com.fasterxml.jackson.databind.node.ObjectNode scope=result.scope()==null ? json.createObjectNode() : json.valueToTree(result.scope());
        scope.put("collectedRunId",run.toString());
        mapper.evidence(id, task, run, result.source(), result.content(), result.hasObservations(),invocation,scope.toString());
        if (checkpoint) {
            try {
                mapper.checkpoint(id, task, run, json.writeValueAsString(result));
            } catch (JsonProcessingException e) {
                throw checkpointFailure();
            }
        }
        mapper.toolEvent(
                task,
                run,
                "EVIDENCE_SAVED",
                id + ": " + result.source() + (result.hasObservations() ? " 有观测；覆盖未知" : " 未获得观测")
                       , invocation);
        events.publishEvent(new TaskEventCreated(task));
        return id;
    }

    @Transactional
    public Map<UUID, DiagnosticTools.Result> resume(UUID task, UUID run) {
        fence(task, run, true);
        var source = mapper.resumeFrom(task);
        if (source.isEmpty()) return Map.of();
        // Adoption, copies and checkpoint-used marker share the lease lock and one transaction.
        var results = new LinkedHashMap<UUID, DiagnosticTools.Result>();
        var entries = new ArrayList<AgentMapper.Restored>();
        for (var saved : mapper.checkpoints(task, source.get())) {
            DiagnosticTools.Result result;
            try {
                result = json.readValue(saved.payload(), DiagnosticTools.Result.class);
            } catch (JsonProcessingException e) {
                throw checkpointFailure();
            }
            if (result == null || !ToolDefinitions.checkpointSource(result.source()))
                throw checkpointFailure();
            UUID id = UUID.randomUUID();
            entries.add(new AgentMapper.Restored(id, result, saved.payload(),saved.evidenceId()));
            results.put(id, result);
        }
        if (!entries.isEmpty()) {
            mapper.restoreEvidence(task, run, entries);
            mapper.restoreCheckpoints(task, run, entries);
        }
        if (mapper.adopted(task, run, source.get()) != 1) throw lost();
        mapper.event(
                task,
                run,
                "CHECKPOINT_ADOPTED",
                "采用安全查询检查点 "
                        + source.get()
                        + "；保留最近至多64条中的 "
                        + results.size()
                        + " 条证据；未恢复审批、模型对话或待执行操作");
        events.publishEvent(new TaskEventCreated(task));
        return Map.copyOf(results);
    }

    private static BusinessException checkpointFailure() {
        return new BusinessException(
                "CHECKPOINT_INVALID", "安全查询检查点无法读取或保存；未重放操作", HttpStatus.CONFLICT);
    }

    @Transactional
    public void report(UUID task, UUID run, DiagnosticReport report) {
        fence(task, run, true);
        try {
            mapper.report(task, run, json.writeValueAsString(report));
        } catch (JsonProcessingException e) {
            throw new BusinessException(
                    "REPORT_SERIALIZATION_FAILED", "报告无法保存", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private static BusinessException lost() {
        return new BusinessException("LEASE_LOST", "诊断运行已失去执行权限", HttpStatus.CONFLICT);
    }
}
