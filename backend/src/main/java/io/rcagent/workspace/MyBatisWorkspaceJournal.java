package io.rcagent.workspace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.agent.AgentMapper;
import io.rcagent.common.*;
import io.rcagent.task.SchedulingProperties;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class MyBatisWorkspaceJournal implements WorkspaceResourceJournal {
    private final WorkspaceMapper mapper;
    private final AgentMapper leases;
    private final SchedulingProperties scheduling;
    private final ObjectMapper json;
    public MyBatisWorkspaceJournal(WorkspaceMapper mapper,AgentMapper leases,SchedulingProperties scheduling,ObjectMapper json) {
        this.mapper=mapper; this.leases=leases; this.scheduling=scheduling; this.json=json;
    }
    /** The orchestrator must consume an exact-parameter approval before calling this method. */
    @Transactional public void prepare(UUID task,UUID run,UUID operation,WorkspaceOperation request) {
        active(task,run);
        if(mapper.unsafe(task,run)!=1) throw failure("LEASE_LOST");
        mapper.prepare(operation,task,run,request.kind().name(),request.path().value(),ObservationRedaction.redact(encode(request.auditRequest())));
        leases.event(task,run,"WORKSPACE_PREPARED",operation+" "+request.kind()+" "+request.path().value()+"；副作用未确认完成前不可自动恢复");
    }
    @Transactional public void reserve(UUID task,UUID run,UUID operation,String name) {
        active(task,run);
        if(!("rcagent-job-"+operation).equals(name) || mapper.reserve(task,run,operation,name)!=1) throw failure("WORKSPACE_RESERVATION_CONFLICT");
    }
    @Transactional public void beginCreate(UUID operation) {
        if(mapper.beginCreate(operation)!=1) throw failure("WORKSPACE_RESERVATION_CONFLICT");
    }
    public boolean creationStarted(UUID operation) {
        return mapper.creationStarted(operation).orElseThrow(() -> failure("WORKSPACE_RESERVATION_CONFLICT"));
    }
    @Transactional public void created(UUID operation,String containerId) {
        if(containerId==null || containerId.isBlank() || containerId.length()>128 || mapper.created(operation,containerId)!=1)
            throw failure("WORKSPACE_RESOURCE_CONFLICT");
    }
    @Transactional public void cleaned(UUID operation,String containerId) {
        if(mapper.cleanup(operation,containerId,"CLEANED")!=1) throw failure("WORKSPACE_CLEANUP_CONFLICT");
    }
    @Transactional public void cleanupPending(UUID operation,String containerId) {
        mapper.cleanup(operation,containerId,"PENDING");
    }
    @Transactional public void finish(UUID task,UUID run,UUID operation,WorkspaceExecutor.Result result) {
        // A late result is auditable, but cannot revive a cancelled or recovered task.
        boolean known=result.cleaned() && Set.of("EXITED","OUTPUT_LIMIT","TIMEOUT","MEMORY_LIMIT").contains(result.termination());
        if(mapper.finish(operation,task,run,encode(result),known?"COMPLETED":"UNCERTAIN")!=1) throw failure("WORKSPACE_RESULT_CONFLICT");
        if(known) mapper.safe(task,run);
    }
    private void active(UUID task,UUID run) {
        if(Thread.currentThread().isInterrupted() || leases.active(task,run,scheduling.timeoutSeconds(),true).isEmpty()
            || leases.active(task,run,scheduling.timeoutSeconds(),false).isEmpty()) throw failure("LEASE_LOST");
    }
    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch(JsonProcessingException invalid) { throw failure("WORKSPACE_RECORD_INVALID"); }
    }
    private static BusinessException failure(String code) {
        return new BusinessException(code,"工作区操作记录或租约不再有效；不会自动重放",HttpStatus.CONFLICT);
    }
}
