package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

class VerificationWorkerTest {
    final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    final VerificationMapper mapper = mock(VerificationMapper.class);
    final RecoveryObservation query = mock(RecoveryObservation.class);
    final VerificationProperties config = new VerificationProperties(60, 20, 5, 5, .05, 1, .8);
    final UUID task = UUID.randomUUID(), action = UUID.randomUUID(), epoch = UUID.randomUUID();
    final Instant applied = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void registrationUsesReceiptTimeNotWorkerRestartTimeAndQueriesOnlyAfterStorageClaim()
            throws Exception {
        var state = new MockControl.State(epoch, 2, MockControl.Phase.NORMAL, applied);
        var receipt = new MockControl.Receipt(action, state, state, true, false);
        when(mapper.unregistered(any()))
                .thenReturn(
                        List.of(
                                new RemediationMapper.Row(
                                        action,
                                        task,
                                        UUID.randomUUID(),
                                        "RESTORE_MOCK_OUTPUT",
                                        "mock-orders",
                                        epoch,
                                        1,
                                        "APPLIED",
                                        "admin",
                                        applied,
                                        applied,
                                        json.writeValueAsString(receipt),
                                        null)));
        var now = new java.util.concurrent.atomic.AtomicReference<>(applied.plusSeconds(84));
        var row =
                new VerificationMapper.Row(
                        action,
                        task,
                        epoch,
                        2,
                        applied.plusSeconds(5),
                        applied.plusSeconds(65),
                        applied.plusSeconds(85),
                        json.writeValueAsString(config),
                        "CHECKING",
                        null,
                        null,
                        null,
                        null);
        when(mapper.claim(any()))
                .thenAnswer(
                        invocation ->
                                now.get().isBefore(row.evaluateAfter()) ? List.of() : List.of(row));
        var worker = new VerificationWorker(mapper, query, config, json);
        worker.tick();
        verifyNoInteractions(query);
        verify(mapper)
                .insert(
                        action,
                        task,
                        epoch,
                        2,
                        applied.plusSeconds(5),
                        applied.plusSeconds(65),
                        applied.plusSeconds(85),
                        json.writeValueAsString(config));
        when(mapper.registered(List.of(action))).thenReturn(Set.of(action));
        when(mapper.finish(eq(action), any(), anyString(), anyString(), anyString())).thenReturn(1);
        // The storage clock crosses the ingestion grace; late-arriving observations are now queried
        // in
        // the original window.
        now.set(applied.plusSeconds(85));
        when(query.evaluate(any()))
                .thenReturn(
                        new RecoveryObservation.Result(
                                "SIMULATED_RECOVERED",
                                "OBSERVED_REQUESTS_AND_POOL_WITHIN_LIMITS",
                                Map.of("pool.peakPending", 0d)));
        worker.tick();
        verify(mapper, times(1))
                .insert(any(), any(), any(), anyLong(), any(), any(), any(), anyString());
        verify(mapper, times(2)).registered(List.of(action));
        verify(query)
                .evaluate(
                        argThat(
                                scope ->
                                        scope.start().equals(applied.plusSeconds(5))
                                                && scope.end().equals(applied.plusSeconds(65))));
        verify(mapper)
                .finish(
                        eq(action),
                        any(),
                        eq("SIMULATED_RECOVERED"),
                        eq("OBSERVED_REQUESTS_AND_POOL_WITHIN_LIMITS"),
                        contains("0.0"));
    }

    @Test
    void recheckUsesOnlyClaimedOriginalWindowAndCannotQueryAnotherTask() throws Exception {
        var worker = new VerificationWorker(mapper, query, config, json);
        assertThatThrownBy(() -> worker.recheck(task, action))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        verifyNoInteractions(query);
        var row =
                new VerificationMapper.Row(
                        action,
                        task,
                        epoch,
                        2,
                        applied,
                        applied.plusSeconds(60),
                        applied.plusSeconds(80),
                        json.writeValueAsString(config),
                        "CHECKING",
                        null,
                        null,
                        null,
                        null);
        when(mapper.claimRecheck(eq(task), eq(action), any())).thenReturn(Optional.of(row));
        when(query.evaluate(any()))
                .thenReturn(
                        new RecoveryObservation.Result(
                                "NOT_RECOVERED", "OBSERVED_LIMIT_EXCEEDED", Map.of()));
        when(mapper.finish(eq(action), any(), anyString(), anyString(), anyString())).thenReturn(1);
        worker.recheck(task, action);
        worker.recheck(task, action);
        verify(query, times(2))
                .evaluate(
                        argThat(
                                scope ->
                                        scope.start().equals(applied)
                                                && scope.end().equals(applied.plusSeconds(60))));
        verify(mapper, never())
                .insert(any(), any(), any(), anyLong(), any(), any(), any(), anyString());
        verify(mapper, never()).unregistered(any());
    }

    @Test
    void queryFailureBecomesInsufficientNotHealthyAndDoesNotCallSourceControl() throws Exception {
        when(mapper.unregistered(any())).thenReturn(List.of());
        when(mapper.claim(any()))
                .thenReturn(
                        List.of(
                                new VerificationMapper.Row(
                                        action,
                                        task,
                                        epoch,
                                        2,
                                        applied,
                                        applied.plusSeconds(60),
                                        applied.plusSeconds(80),
                                        json.writeValueAsString(config),
                                        "CHECKING",
                                        null,
                                        null,
                                        null,
                                        null)));
        when(query.evaluate(any())).thenThrow(new IllegalStateException("not to be exposed"));
        new VerificationWorker(mapper, query, config, json).tick();
        verify(mapper)
                .finish(
                        eq(action),
                        any(),
                        eq("INSUFFICIENT_DATA"),
                        eq("QUERY_FAILED"),
                        eq("{\"criteria\":[]}"));
    }
}
