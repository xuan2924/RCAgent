package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/** The worker owns a durable claim/append state machine; one bad record never blocks the batch. */
class RecoveryVerificationWorkerTest {
    static final Instant NOW = Instant.parse("2026-01-01T00:10:00Z");
    final UUID request = UUID.randomUUID();
    final UUID task = UUID.randomUUID();
    final UUID token = UUID.randomUUID();
    final ObjectMapper json = new ObjectMapper();
    final RecoveryVerificationStore store = mock(RecoveryVerificationStore.class);
    final RecoveryVerifier verifier = mock(RecoveryVerifier.class);
    final RecoveryProperties properties =
            new RecoveryProperties(true, "baseline-health-v1", 10, 60, 30, 3, 30, 4, 1000, List.of());
    final RecoveryVerificationWorker worker =
            new RecoveryVerificationWorker(
                    store, verifier, properties, Clock.fixed(NOW, ZoneOffset.UTC), json);

    @BeforeEach
    void claimable() {
        when(store.claimDue(4, 30)).thenReturn(List.of(job(0, "{\"status\":\"APPLIED\"}")));
        when(store.appendVersion(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        when(store.finish(any(), any(), anyString(), anyInt(), anyBoolean())).thenReturn(1);
    }

    @Test
    void claimsDispatchedWorkAndAppendsAVersionWithoutATransactionAroundTheQuery() {
        when(verifier.verify(eq("orders"), any(), any()))
                .thenReturn(verdict(RecoveryVerdict.SIMULATED_RECOVERED, "ALL_RULES_MET"));

        assertThat(worker.drain()).isOne();

        verify(store).scheduleMissing(10);
        verify(store).claimDue(4, 30);
        var start = ArgumentCaptor.forClass(Instant.class);
        var end = ArgumentCaptor.forClass(Instant.class);
        verify(verifier).verify(eq("orders"), start.capture(), end.capture());
        assertThat(end.getValue()).isEqualTo(NOW);
        assertThat(start.getValue()).isEqualTo(NOW.minusSeconds(60));
        verify(store)
                .appendVersion(
                        eq(request),
                        eq(task),
                        eq("baseline-health-v1"),
                        eq(NOW.minusSeconds(60)),
                        eq(NOW),
                        eq("SIMULATED_RECOVERED"),
                        eq("ALL_RULES_MET"),
                        eq("{\"rules\":true}"));
        verify(store).finish(request, token, "SIMULATED_RECOVERED", 30, true);
    }

    @Test
    void aSingleBadRecordDoesNotStopOtherVerifications() {
        var broken = job(0, "not-json{{{");
        var healthy = new RecoveryVerificationJob(
                UUID.randomUUID(), task, "orders", "EXPAND_DB_POOL", 0, NOW.minusSeconds(90),
                "{\"status\":\"APPLIED\"}", token);
        when(store.claimDue(4, 30)).thenReturn(List.of(broken, healthy));
        when(verifier.verify(eq("orders"), any(), any()))
                .thenReturn(
                        verdict(RecoveryVerdict.SIMULATED_RECOVERED, "ALL_RULES_MET"),
                        verdict(RecoveryVerdict.SIMULATED_RECOVERED, "ALL_RULES_MET"));

        assertThat(worker.drain()).isEqualTo(2);

        verify(store, atLeastOnce())
                .appendVersion(
                        eq(request),
                        eq(task),
                        any(),
                        any(),
                        any(),
                        eq("SIMULATED_RECOVERED"),
                        any(),
                        any());
        verify(store, atLeastOnce())
                .appendVersion(
                        eq(healthy.requestId()),
                        eq(task),
                        any(),
                        any(),
                        any(),
                        eq("SIMULATED_RECOVERED"),
                        any(),
                        any());
        verify(store, atLeastOnce())
                .finish(eq(healthy.requestId()), eq(token), anyString(), anyInt(), anyBoolean());
    }

    @Test
    void aVerifierFailureIsRecordedAsInsufficientAndTheNextRecordStillRuns() {
        var first = job(0, "{\"status\":\"APPLIED\"}");
        var second = new RecoveryVerificationJob(
                UUID.randomUUID(), task, "orders", "EXPAND_DB_POOL", 0, NOW.minusSeconds(90),
                "{\"status\":\"APPLIED\"}", token);
        when(store.claimDue(4, 30)).thenReturn(List.of(first, second));
        when(verifier.verify(eq("orders"), any(), any()))
                .thenThrow(new IllegalStateException("telemetry unavailable"))
                .thenReturn(verdict(RecoveryVerdict.SIMULATED_RECOVERED, "ALL_RULES_MET"));

        assertThat(worker.drain()).isEqualTo(2);

        verify(store)
                .appendVersion(
                        eq(request),
                        eq(task),
                        any(),
                        any(),
                        any(),
                        eq("INSUFFICIENT_DATA"),
                        contains("VERIFICATION_FAILED"),
                        any());
        verify(store)
                .appendVersion(
                        eq(second.requestId()),
                        eq(task),
                        any(),
                        any(),
                        any(),
                        eq("SIMULATED_RECOVERED"),
                        any(),
                        any());
    }

    @Test
    void notRecoveredKeepsRetryingUntilTheCheckBudgetIsExhausted() {
        when(store.claimDue(4, 30)).thenReturn(List.of(job(2, "{\"status\":\"APPLIED\"}")));
        when(verifier.verify(any(), any(), any()))
                .thenReturn(verdict(RecoveryVerdict.NOT_RECOVERED, "RULE_NOT_MET:pending"));

        worker.drain();

        verify(store).finish(request, token, "NOT_RECOVERED", 30, true);
    }

    @Test
    void insufficientDataIsRetriedBecauseWatermarksCanCatchUp() {
        when(verifier.verify(any(), any(), any()))
                .thenReturn(verdict(RecoveryVerdict.INSUFFICIENT_DATA, "INGESTION_LAGGING"));

        worker.drain();

        verify(store).finish(request, token, "INSUFFICIENT_DATA", 30, false);
    }

    @Test
    void aWindowThatStartsAtDispatchNeverCollapsesToZeroLength() {
        when(store.claimDue(4, 30))
                .thenReturn(
                        List.of(
                                new RecoveryVerificationJob(
                                        request,
                                        task,
                                        "orders",
                                        "EXPAND_DB_POOL",
                                        0,
                                        NOW,
                                        "{\"status\":\"APPLIED\"}",
                                        token)));
        when(verifier.verify(any(), any(), any()))
                .thenReturn(verdict(RecoveryVerdict.INSUFFICIENT_DATA, "INGESTION_LAGGING"));

        worker.drain();

        var start = ArgumentCaptor.forClass(Instant.class);
        var end = ArgumentCaptor.forClass(Instant.class);
        verify(verifier).verify(eq("orders"), start.capture(), end.capture());
        assertThat(start.getValue()).isBefore(end.getValue());
    }

    private RecoveryVerificationJob job(int attempts, String receipt) {
        return new RecoveryVerificationJob(
                request, task, "orders", "EXPAND_DB_POOL", attempts, NOW.minusSeconds(90), receipt,
                token);
    }

    private RecoveryVerdict verdict(String verdict, String reason) {
        return new RecoveryVerdict(verdict, reason, json.createObjectNode().put("rules", true));
    }
}
