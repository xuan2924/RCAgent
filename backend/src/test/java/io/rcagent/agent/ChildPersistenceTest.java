package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.SchedulingProperties;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.util.*;

/** Mapping/fencing contract tests, not live PostgreSQL lock or migration validation. */
class ChildPersistenceTest {
    @Test
    void childWritesAreScopedAndStaleRunningRecordsAreProjectedAsInterrupted() throws Exception {
        var config = new Configuration();
        config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        try (var input =
                getClass().getClassLoader().getResourceAsStream("mappers/ChildMapper.xml")) {
            new XMLMapperBuilder(input, config, "mappers/ChildMapper.xml", config.getSqlFragments())
                    .parse();
        }
        String finish =
                config.getMappedStatement("io.rcagent.agent.ChildMapper.finish")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(finish)
                .contains(
                        "id=? AND task_id=? AND run_id=? AND status='RUNNING'", "clock_timestamp()")
                .doesNotContain("agent_report");
        String list =
                config.getMappedStatement("io.rcagent.agent.ChildMapper.list")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(list).contains("LIMIT 100", "WHERE task_id=?").doesNotContain("JOIN");
        String active =
                config.getMappedStatement("io.rcagent.agent.ChildMapper.activeRun")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(active)
                .contains(
                        "status IN ('RUNNING','WAITING_APPROVAL')",
                        "lease_until>clock_timestamp()",
                        "started_at>clock_timestamp()")
                .doesNotContain("JOIN");
        var children = mock(ChildMapper.class);
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        when(children.list(task, 600))
                .thenReturn(
                        List.of(
                                new ChildMapper.Row(
                                        UUID.randomUUID(),
                                        run,
                                        "LOGS",
                                        "check",
                                        "RUNNING",
                                        null,
                                        null,
                                        null,
                                        null)));
        when(children.activeRun(task, 600)).thenReturn(Optional.empty(), Optional.of(run));
        var store =
                new MyBatisChildExecutions(
                        children,
                        mock(AgentLeaseMapper.class),
                        mock(AgentEventMapper.class),
                        SchedulingProperties.defaults(),
                        new ObjectMapper(), event -> {});
        assertThat(store.list(task).getFirst().status()).isEqualTo("INTERRUPTED");
        assertThat(store.list(task).getFirst().status()).isEqualTo("RUNNING");
    }

    @Test
    void leaseExpiryWhileAcquiringLockPreventsChildCreationAndCompletion() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        var leases = mock(AgentLeaseMapper.class);
        var eventMapper = mock(AgentEventMapper.class);
        var children = mock(ChildMapper.class);
        when(leases.active(task, run, 600, true)).thenReturn(Optional.of(task));
        when(leases.active(task, run, 600, false)).thenReturn(Optional.empty());
        var store =
                new MyBatisChildExecutions(
                        children,
                        leases,
                        eventMapper,
                        SchedulingProperties.defaults(),
                        new ObjectMapper(), event -> {});
        assertThatThrownBy(() -> store.begin(task, run, DiagnosticRole.LOGS, "check"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("LEASE_LOST");
        assertThatThrownBy(
                        () -> store.finish(task, run, UUID.randomUUID(), null, "AGENT_INTERRUPTED"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("LEASE_LOST");
        verifyNoInteractions(children);
        verify(eventMapper, never()).event(any(), any(), anyString(), anyString());
        var events = mock(org.springframework.context.ApplicationEventPublisher.class);
        var activeStore = new MyBatisChildExecutions(children, leases, eventMapper, SchedulingProperties.defaults(), new ObjectMapper(), events);
        when(leases.active(task, run, 600, false)).thenReturn(Optional.of(task));
        UUID child = activeStore.begin(task, run, DiagnosticRole.LOGS, "check");
        when(children.finish(task, run, child, null, "ERROR")).thenReturn(1);
        activeStore.finish(task, run, child, null, "ERROR");
        verify(events, times(2)).publishEvent(new TaskEventCreated(task));
    }

    @Test
    void configurationRoundTripsRolesAndOlderSettingsAcquireSafeDefaults() throws Exception {
        var json = new ObjectMapper();
        var settings = AgentSettings.defaults();
        assertThat(json.readValue(json.writeValueAsString(settings), AgentSettings.class))
                .isEqualTo(settings);
        String old =
                "{\"model\":\"deepseek-chat\",\"prompt\":\"test\",\"limits\":{\"rounds\":8,\"toolCalls\":16,\"contextCharacters\":60000,\"responseCharacters\":16000}}";
        assertThat(json.readValue(old, AgentSettings.class).roles())
                .containsOnlyKeys(DiagnosticRole.values());
        assertThatThrownBy(
                        () ->
                                new RoleSettings(
                                        "prompt", Set.of("delegate_roles"), AgentLimits.defaults()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new AgentSettings(
                                        "model", "prompt", AgentLimits.defaults(), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new RoleSettings("disabled", Set.of(), AgentLimits.defaults()).tools())
                .isEmpty();
    }
}
