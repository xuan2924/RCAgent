package io.rcagent.workspace;

import io.rcagent.agent.AgentMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.SchedulingProperties;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class WorkspaceSessionStore {
    public record Reserved(WorkspaceSessionMapper.Session session,boolean create,List<WorkspaceSessionMapper.Material> materials) {}
    private final WorkspaceSessionMapper mapper;
    private final AgentMapper leases;
    private final SchedulingProperties settings;
    public WorkspaceSessionStore(WorkspaceSessionMapper mapper,AgentMapper leases,SchedulingProperties settings) { this.mapper=mapper; this.leases=leases; this.settings=settings; }
    @Transactional public Reserved reserve(UUID task,UUID run) {
        if(leases.active(task,run,settings.timeoutSeconds(),true).isEmpty() || leases.active(task,run,settings.timeoutSeconds(),false).isEmpty()) throw failure();
        var existing=mapper.find(task,run);
        if(existing.isPresent()) {
            if(!existing.get().state().equals("READY")) throw failure();
            return new Reserved(existing.get(),false,List.of());
        }
        var spec=new WorkspaceContainerSpec(task,run);
        if(mapper.reserve(task,run,"rcagent-holder-"+run,spec.materialsVolume(),spec.artifactsVolume())!=1) throw failure();
        return new Reserved(mapper.find(task,run).orElseThrow(WorkspaceSessionStore::failure),true,mapper.materials(task));
    }
    @Transactional public void anchor(UUID run,String id) { if(mapper.anchor(run,id)!=1) throw failure(); }
    @Transactional public void state(UUID run,String state) {
        if(!Set.of("READY","CLEANUP_PENDING","CLEANED").contains(state) || mapper.state(run,state)!=1) throw failure();
    }
    public List<WorkspaceSessionMapper.Session> expired() { return mapper.expired(); }
    public Optional<WorkspaceSessionMapper.Session> find(UUID task,UUID run) { return mapper.find(task,run); }
    static BusinessException failure() { return new BusinessException("WORKSPACE_SESSION_UNAVAILABLE","工作区会话未就绪或租约无效，须核对资源状态",HttpStatus.CONFLICT); }
}
