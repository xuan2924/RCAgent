package io.rcagent.workspace;

import io.rcagent.agent.AgentMapper;
import io.rcagent.task.SchedulingProperties;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkspaceSessionStoreTest {
    @Test void expiredLeaseAfterLockDoesNotAllocateAndCleanupSelectionRotatesPersistently() throws Exception {
        UUID task=UUID.randomUUID(),run=UUID.randomUUID();
        var mapper=mock(WorkspaceSessionMapper.class); var leases=mock(AgentMapper.class);
        when(leases.active(task,run,600,true)).thenReturn(Optional.of(task));
        when(leases.active(task,run,600,false)).thenReturn(Optional.empty());
        var store=new WorkspaceSessionStore(mapper,leases,new SchedulingProperties(60,600,3,"tasks"));
        assertThatThrownBy(() -> store.reserve(task,run)).extracting("code").isEqualTo("WORKSPACE_SESSION_UNAVAILABLE");
        verifyNoInteractions(mapper);
        var config=new org.apache.ibatis.session.Configuration(); config.getTypeHandlerRegistry().register(io.rcagent.common.mybatis.UuidTypeHandler.class);
        try(var stream=getClass().getClassLoader().getResourceAsStream("mappers/WorkspaceSessionMapper.xml")) {
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(stream,config,"mappers/WorkspaceSessionMapper.xml",config.getSqlFragments()).parse();
        }
        assertThat(config.getMappedStatement(WorkspaceSessionMapper.class.getName()+".expired").getBoundSql(Map.of()).getSql())
            .contains("ORDER BY COALESCE(s.cleanup_attempted_at,s.created_at),s.run_id", "LIMIT 2", "t.lease_token IS DISTINCT FROM s.run_id");
        assertThat(config.getMappedStatement(WorkspaceSessionMapper.class.getName()+".state").getBoundSql(Map.of()).getSql())
            .contains("cleanup_attempted_at=CASE", "clock_timestamp()");
    }
}
