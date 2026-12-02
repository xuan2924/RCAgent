package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class SafeCheckpointTest {
    final UUID task = UUID.randomUUID(), run = UUID.randomUUID(), prior = UUID.randomUUID();
    final ObjectMapper json = new ObjectMapper();
    final AgentMapper mapper = mock(AgentMapper.class);

    MyBatisAgentJournal journal() {
        when(mapper.active(task, run, 600, true)).thenReturn(Optional.of(task));
        when(mapper.active(task, run, 600, false)).thenReturn(Optional.of(task));
        return new MyBatisAgentJournal(
                mapper,
                mock(TaskMapper.class),
                SchedulingProperties.defaults(),
                json,
                event -> {},
                mock(io.rcagent.alert.AlertMapper.class),
                mock(InvocationLedger.class));
    }

    @Test
    void adoptsCompletedQueriesWithNewIdentitiesAndFullProvenanceInBatches() throws Exception {
        var journal = journal();
        var result =
                new DiagnosticTools.Result(
                        "CLICKHOUSE_GET_TRACE",
                        "observations",
                        true,
                        Set.of("orders"),
                        Set.of("trace"));
        var adopted = new java.util.concurrent.atomic.AtomicBoolean();
        when(mapper.resumeFrom(task))
                .thenAnswer(invocation -> adopted.get() ? Optional.empty() : Optional.of(prior));
        UUID oldId = UUID.randomUUID();
        when(mapper.checkpoints(task, prior))
                .thenReturn(
                        List.of(
                                new AgentMapper.QueryCheckpoint(
                                        oldId, json.writeValueAsString(result))));
        when(mapper.adopted(task, run, prior))
                .thenAnswer(invocation -> adopted.compareAndSet(false, true) ? 1 : 0);
        var restored = journal.resume(task, run);
        assertThat(restored).hasSize(1).doesNotContainKey(oldId);
        assertThat(restored.values()).containsExactly(result);
        verify(mapper)
                .restoreEvidence(
                        eq(task),
                        eq(run),
                        argThat(
                                entries ->
                                        entries.size() == 1
                                                && entries.getFirst()
                                                        .result()
                                                        .traceIds()
                                                        .contains("trace")));
        verify(mapper).restoreCheckpoints(eq(task), eq(run), anyList());
        assertThat(journal.resume(task, run)).isEmpty();
        verify(mapper, times(1)).adopted(task, run, prior);
    }

    @Test
    void missingCheckpointRestartsAnalysisWithoutPendingCallsOrApprovals() {
        var journal = journal();
        when(mapper.resumeFrom(task)).thenReturn(Optional.empty());
        assertThat(journal.resume(task, run)).isEmpty();
        verify(mapper, never()).restoreEvidence(any(), any(), anyList());
        verify(mapper, never()).adopted(any(), any(), any());
    }

    @Test
    void lostLeaseAndCorruptPayloadFailClosed() {
        var journal = journal();
        when(mapper.active(task, run, 600, false)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> journal.resume(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("LEASE_LOST");
        verify(mapper, never()).resumeFrom(any());
        when(mapper.active(task, run, 600, false)).thenReturn(Optional.of(task));
        when(mapper.resumeFrom(task)).thenReturn(Optional.of(prior));
        when(mapper.checkpoints(task, prior))
                .thenReturn(List.of(new AgentMapper.QueryCheckpoint(UUID.randomUUID(), "null")));
        assertThatThrownBy(() -> journal.resume(task, run))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("CHECKPOINT_INVALID");
        verify(mapper, never()).restoreEvidence(any(), any(), anyList());
    }

    @Test
    void unknownEvidenceCannotBeSavedAsARecoverableQuery() {
        var journal = journal();
        assertThatThrownBy(
                        () ->
                                journal.evidence(
                                        task,
                                        run,
                                        new DiagnosticTools.Result(
                                                "FUTURE_SOURCE", "unknown", true, Set.of()),
                                        true))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("CHECKPOINT_INVALID");
        verify(mapper, never()).checkpoint(any(), any(), any(), anyString());
    }

    @Test
    void unknownOrNonObservationCheckpointSourcesCannotBeAdopted() throws Exception {
        var journal = journal();
        when(mapper.resumeFrom(task)).thenReturn(Optional.of(prior));
        for (String source : List.of("FUTURE_SOURCE", "KNOWLEDGE", "TASK_ATTACHMENT", "ROLE_SUMMARIES")) {
            var result =
                    new DiagnosticTools.Result(source, "not a recoverable query", true, Set.of());
            when(mapper.checkpoints(task, prior))
                    .thenReturn(
                            List.of(
                                    new AgentMapper.QueryCheckpoint(
                                            UUID.randomUUID(), json.writeValueAsString(result))));
            assertThatThrownBy(() -> journal.resume(task, run))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo("CHECKPOINT_INVALID");
        }
        verify(mapper, never()).restoreEvidence(any(), any(), anyList());
    }

    @Test
    void completedReadOnlyQueryIsCheckpointedButOtherEvidenceIsNot() throws Exception {
        var journal = journal();
        var result = new DiagnosticTools.Result("CLICKHOUSE_LOGS", "empty", false, Set.of());
        UUID id = journal.evidence(task, run, result, true);
        verify(mapper).checkpoint(id, task, run, json.writeValueAsString(result));
        journal.evidence(
                task,
                run,
                new DiagnosticTools.Result("ROLE_SUMMARIES", "summary", false, Set.of()),
                false);
        verify(mapper, times(1)).checkpoint(any(), any(), any(), anyString());
    }
}
