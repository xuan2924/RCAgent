package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.SchedulingProperties;
import java.util.*;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Mapping/fencing contract tests, not live PostgreSQL lock or migration validation. */
class ChildPersistenceTest {
    @Test void childWritesAreScopedAndStaleRunningRecordsAreProjectedAsInterrupted() throws Exception {
        var config = new Configuration(); config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        try (var input = getClass().getClassLoader().getResourceAsStream("mappers/ChildMapper.xml")) {
            new XMLMapperBuilder(input, config, "mappers/ChildMapper.xml", config.getSqlFragments()).parse();
        }
        String finish = config.getMappedStatement("io.rcagent.agent.ChildMapper.finish").getBoundSql(Map.of()).getSql();
        assertThat(finish).contains("id=? AND task_id=? AND run_id=? AND status='RUNNING'", "clock_timestamp()").doesNotContain("agent_report");
        String list = config.getMappedStatement("io.rcagent.agent.ChildMapper.list").getBoundSql(Map.of()).getSql();
        assertThat(list).contains("IS DISTINCT FROM c.run_id", "t.status NOT IN ('RUNNING','WAITING_APPROVAL')", "'INTERRUPTED'", "LIMIT 100", "WHERE c.task_id=?");
    }
    @Test void leaseExpiryWhileAcquiringLockPreventsChildCreationAndCompletion() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        var journal = mock(AgentMapper.class); var children = mock(ChildMapper.class);
        when(journal.active(task, run, 600, true)).thenReturn(Optional.of(task));
        when(journal.active(task, run, 600, false)).thenReturn(Optional.empty());
        var store = new MyBatisChildExecutions(children, journal, new SchedulingProperties(60, 600, 3, "tasks"), new ObjectMapper());
        assertThatThrownBy(() -> store.begin(task, run, DiagnosticRole.LOGS, "check"))
            .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("LEASE_LOST");
        assertThatThrownBy(() -> store.finish(task, run, UUID.randomUUID(), null, "AGENT_INTERRUPTED"))
            .isInstanceOf(BusinessException.class).extracting("code").isEqualTo("LEASE_LOST");
        verifyNoInteractions(children);
        verify(journal, never()).event(any(), any(), anyString(), anyString());
    }
    @Test void configurationRoundTripsRolesAndOlderSettingsAcquireSafeDefaults() throws Exception {
        var json = new ObjectMapper();
        var settings = AgentSettings.defaults();
        assertThat(json.readValue(json.writeValueAsString(settings), AgentSettings.class)).isEqualTo(settings);
        String old = "{\"model\":\"deepseek-chat\",\"prompt\":\"test\",\"limits\":{\"rounds\":8,\"toolCalls\":16,\"contextCharacters\":60000,\"responseCharacters\":16000}}";
        assertThat(json.readValue(old, AgentSettings.class).roles()).containsOnlyKeys(DiagnosticRole.values());
        assertThatThrownBy(() -> new RoleSettings("prompt", Set.of("delegate_roles"), AgentLimits.defaults())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentSettings("model", "prompt", AgentLimits.defaults(), Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(new RoleSettings("disabled", Set.of(), AgentLimits.defaults()).tools()).isEmpty();
    }
}
