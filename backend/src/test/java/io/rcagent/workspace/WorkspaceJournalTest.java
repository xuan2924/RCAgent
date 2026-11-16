package io.rcagent.workspace;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.agent.AgentMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.SchedulingProperties;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkspaceJournalTest {
    final WorkspaceMapper mapper=mock(WorkspaceMapper.class);
    final AgentMapper leases=mock(AgentMapper.class);
    final UUID task=UUID.randomUUID(),run=UUID.randomUUID(),operation=UUID.randomUUID();
    final MyBatisWorkspaceJournal journal=new MyBatisWorkspaceJournal(mapper,leases,new SchedulingProperties(60,600,3,"tasks"),new ObjectMapper());
    @Test void marksUnsafeBeforePersistingOperationAndRequiresLiveLease() {
        when(leases.active(task,run,600,true)).thenReturn(Optional.of(task));
        when(leases.active(task,run,600,false)).thenReturn(Optional.of(task));
        when(mapper.unsafe(task,run)).thenReturn(1);
        journal.prepare(task,run,operation,new WorkspaceOperation(WorkspaceOperation.Kind.SHELL,new WorkspacePath("artifacts"),"echo test",1));
        var order=inOrder(mapper); order.verify(mapper).unsafe(task,run); order.verify(mapper).prepare(eq(operation),eq(task),eq(run),eq("SHELL"),eq("artifacts"),contains("echo test"));
        when(leases.active(task,run,600,false)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> journal.reserve(task,run,operation,"rcagent-job-"+operation)).isInstanceOf(BusinessException.class);
        verify(mapper,never()).reserve(any(),any(),any(),anyString());
    }
    @Test void unknownResultOrFailedCleanupDoesNotClearReplayGuard() {
        when(mapper.finish(eq(operation),eq(task),eq(run),anyString(),anyString())).thenReturn(1);
        journal.finish(task,run,operation,new WorkspaceExecutor.Result(0,"","",false,"EXITED",false));
        verify(mapper).finish(eq(operation),eq(task),eq(run),anyString(),eq("UNCERTAIN"));
        verify(mapper,never()).safe(any(),any());
    }
    @Test void knownResultCanOnlyClearGuardThroughPersistedOutstandingSetCheck() throws Exception {
        when(mapper.finish(eq(operation),eq(task),eq(run),anyString(),anyString())).thenReturn(1);
        journal.finish(task,run,operation,new WorkspaceExecutor.Result(0,"","",false,"EXITED",true));
        verify(mapper).safe(task,run);
        var configuration=new org.apache.ibatis.session.Configuration();
        configuration.getTypeHandlerRegistry().register(io.rcagent.common.mybatis.UuidTypeHandler.class);
        try(var stream=getClass().getClassLoader().getResourceAsStream("mappers/WorkspaceMapper.xml")) {
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(stream,configuration,"mappers/WorkspaceMapper.xml",configuration.getSqlFragments()).parse();
        }
        String safe=configuration.getMappedStatement(WorkspaceMapper.class.getName()+".safe").getBoundSql(Map.of("task",task,"run",run)).getSql();
        assertThat(safe).contains("NOT EXISTS", "'PREPARED','EXECUTING','UNCERTAIN'", "cleanup_state='PENDING'", "lease_token=?", "status='RUNNING'", "lease_until>clock_timestamp()");
    }
}
