package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.*;
import java.util.*;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Mapping and application fencing checks; does not claim PostgreSQL concurrency verification. */
class AgentPersistenceTest {
    @Test void mappingsUseBoundParametersAndFinalReportRequiresCompletedRunIdentity() throws Exception {
        var configuration = new Configuration();
        configuration.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        for (String resource : List.of("mappers/AgentMapper.xml", "mappers/TaskMapper.xml")) {
            try (var input = getClass().getClassLoader().getResourceAsStream(resource)) {
                new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
            }
        }
        var params = Map.of("task", UUID.randomUUID(), "run", UUID.randomUUID(), "timeout", 600, "lock", true);
        String active = configuration.getMappedStatement("io.rcagent.agent.AgentMapper.active").getBoundSql(params).getSql();
        assertThat(active).contains("FOR UPDATE", "lease_token=?", "status IN ('RUNNING','WAITING_APPROVAL')", "clock_timestamp()");
        String report = configuration.getMappedStatement("io.rcagent.agent.AgentMapper.finalReport").getBoundSql(params).getSql();
        assertThat(report).contains("t.completed_run=r.run_id", "t.status='COMPLETED'");
        String finish = configuration.getMappedStatement("io.rcagent.task.TaskMapper.finish").getBoundSql(Map.of()).getSql();
        assertThat(finish).contains("completed_run=CASE", "lease_token=?", "status='RUNNING'", "lease_until>clock_timestamp()", "started_at>clock_timestamp()");
        String lock = configuration.getMappedStatement("io.rcagent.task.TaskMapper.lockExecution").getBoundSql(Map.of()).getSql();
        assertThat(lock).contains("FOR UPDATE", "lease_token=?");
    }
    @Test void leaseLostWhileWaitingForLockPreventsEvidenceAndEventWrites() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        var mapper = mock(AgentMapper.class);
        var tasks = mock(TaskMapper.class);
        when(mapper.active(task, run, 600, true)).thenReturn(Optional.of(task));
        when(mapper.active(task, run, 600, false)).thenReturn(Optional.empty());
        var journal = new MyBatisAgentJournal(mapper, tasks, new SchedulingProperties(60, 600, 3, "tasks"), new ObjectMapper());
        assertThatThrownBy(() -> journal.evidence(task, run, new DiagnosticTools.Result("logs", "empty", false, Set.of())))
            .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("LEASE_LOST");
        verify(mapper).active(task, run, 600, true);
        verify(mapper).active(task, run, 600, false);
        verifyNoMoreInteractions(mapper);
    }
}
