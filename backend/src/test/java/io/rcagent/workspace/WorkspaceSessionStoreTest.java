package io.rcagent.workspace;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.AgentMapper;
import io.rcagent.task.*;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class WorkspaceSessionStoreTest {
    final WorkspaceSessionMapper mapper = mock(WorkspaceSessionMapper.class);
    final AgentMapper leases = mock(AgentMapper.class);
    final WorkspaceStore store =
            new WorkspaceStore(
                    mock(WorkspaceMapper.class),
                    mapper,
                    leases,
                    mock(TaskMapper.class),
                    new SchedulingProperties(60, 600, 3, "tasks"),
                    new ObjectMapper(), event -> {});

    @Test
    void expiredLeaseAfterLockDoesNotAllocate() {
        UUID task = UUID.randomUUID(), run = UUID.randomUUID();
        when(leases.active(task, run, 600, true)).thenReturn(Optional.of(task));
        when(leases.active(task, run, 600, false)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> store.reserve(task, run))
                .extracting("code")
                .isEqualTo("WORKSPACE_SESSION_UNAVAILABLE");
        verifyNoInteractions(mapper);
    }

    @Test
    void joinsCandidateSessionsToBatchOwnersInJavaAndRotatesAllCheckedCandidates() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        var candidates = new ArrayList<WorkspaceSessionMapper.Session>();
        var owners = new ArrayList<WorkspaceSessionMapper.Owner>();
        for (int i = 0; i < 7; i++) {
            UUID task = UUID.randomUUID(), run = UUID.randomUUID();
            candidates.add(
                    new WorkspaceSessionMapper.Session(
                            run,
                            task,
                            i == 6 ? "CLEANUP_PENDING" : "READY",
                            "holder",
                            "id",
                            "m",
                            "a",
                            now.minusSeconds(60),
                            i == 4 ? now : now.plusSeconds(30)));
            if (i != 1)
                owners.add(
                        new WorkspaceSessionMapper.Owner(
                                task,
                                i == 3 ? "COMPLETED" : "RUNNING",
                                i == 2 ? UUID.randomUUID() : run,
                                i == 5 ? now : now.plusSeconds(30),
                                now));
        }
        when(mapper.expired()).thenReturn(candidates);
        when(mapper.owners(anySet())).thenReturn(owners);
        assertThat(store.expired()).containsExactlyElementsOf(candidates.subList(1, 7));
        verify(mapper)
                .owners(
                        candidates.stream()
                                .map(WorkspaceSessionMapper.Session::taskId)
                                .collect(java.util.stream.Collectors.toSet()));
        verify(mapper)
                .checked(
                        candidates.stream()
                                .map(WorkspaceSessionMapper.Session::runId)
                                .collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void emptyCandidatesDoNotIssueEmptyInQuery() {
        assertThat(store.expired()).isEmpty();
        verify(mapper, never()).owners(any());
        verify(mapper, never()).checked(any());
    }

    @Test
    void mapperUsesOnlyBoundedSingleTableQueries() throws Exception {
        var config = new org.apache.ibatis.session.Configuration();
        config.getTypeHandlerRegistry().register(io.rcagent.common.mybatis.UuidTypeHandler.class);
        try (var stream =
                getClass()
                        .getClassLoader()
                        .getResourceAsStream("mappers/WorkspaceSessionMapper.xml")) {
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(
                            stream,
                            config,
                            "mappers/WorkspaceSessionMapper.xml",
                            config.getSqlFragments())
                    .parse();
        }
        String prefix = WorkspaceSessionMapper.class.getName() + ".";
        assertThat(config.getMappedStatement(prefix + "expired").getBoundSql(Map.of()).getSql())
                .contains("ORDER BY COALESCE(cleanup_attempted_at,created_at),run_id", "LIMIT 100")
                .doesNotContainIgnoringCase("JOIN", "diagnosis_task");
        assertThat(
                        config.getMappedStatement(prefix + "owners")
                                .getBoundSql(Map.of("tasks", Set.of(UUID.randomUUID())))
                                .getSql())
                .contains("FROM diagnosis_task", "WHERE id IN")
                .doesNotContainIgnoringCase("JOIN", "workspace_session");
    }
}
