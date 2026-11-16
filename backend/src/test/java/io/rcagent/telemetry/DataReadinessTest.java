package io.rcagent.telemetry;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;

class DataReadinessTest {
    private final DataReadiness.Target target=new DataReadiness.Target("orders",Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-01-01T00:01:00Z"),Set.of(DataReadiness.Signal.LOGS,DataReadiness.Signal.METRICS),new DataReadiness.MetricSelection("log.error.count",MetricKind.COUNTER));
    @Test void exhaustionMeansInsufficientDataNotHealthy() throws Exception {
        var calls=new AtomicInteger(); var nanos=new AtomicLong();
        var readiness=new DataReadiness(2,Duration.ofSeconds(1),Duration.ofSeconds(30),
                (query,signal) -> { calls.incrementAndGet(); return false; },delay -> nanos.addAndGet(delay.toNanos()),nanos::get);
        var result=readiness.await(target,() -> {},ignored -> {});
        assertThat(result.state()).isEqualTo(DataReadiness.State.INSUFFICIENT_DATA);
        assertThat(result.attempts()).isEqualTo(2); assertThat(calls).hasValue(4);
    }
    @Test void unavailableQueriesAreNotEmptyObservations() throws Exception {
        var nanos=new AtomicLong();
        var readiness=new DataReadiness(2,Duration.ofSeconds(1),Duration.ofSeconds(30),
                (query,signal) -> { throw new io.rcagent.common.BusinessException("TELEMETRY_UNAVAILABLE","unavailable",org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE); },
                delay -> nanos.addAndGet(delay.toNanos()),nanos::get);
        var result=readiness.await(target,() -> {},ignored -> {});
        assertThat(result.state()).isEqualTo(DataReadiness.State.QUERY_FAILED);
        assertThat(result.observations().values()).containsOnly(DataReadiness.Availability.QUERY_FAILED);
    }
    @Test void anExpiredRetryBudgetDoesNotDispatchAnotherQuery() throws Exception {
        var calls=new AtomicInteger(); var nanos=new AtomicLong();
        var readiness=new DataReadiness(5,Duration.ofSeconds(1),Duration.ofSeconds(1),
                (query,signal) -> { calls.incrementAndGet(); nanos.addAndGet(1_000_000_000L); return false; },
                delay -> nanos.addAndGet(delay.toNanos()),nanos::get);
        var result=readiness.await(target,() -> {},ignored -> {});
        assertThat(calls).hasValue(1); assertThat(result.state()).isEqualTo(DataReadiness.State.INSUFFICIENT_DATA);
        assertThat(result.observations().get(DataReadiness.Signal.METRICS)).isEqualTo(DataReadiness.Availability.NOT_CHECKED);
    }
    @Test void leaseLossDuringWaitingStopsFurtherReads() {
        var calls=new AtomicInteger(); var cancelled=new AtomicBoolean();
        var readiness=new DataReadiness(3,Duration.ofSeconds(1),Duration.ofSeconds(30),
                (query,signal) -> { calls.incrementAndGet(); return false; },delay -> cancelled.set(true),() -> 0L);
        assertThatThrownBy(() -> readiness.await(target,() -> { if (cancelled.get()) throw new java.util.concurrent.CancellationException(); },ignored -> {}))
                .isInstanceOf(java.util.concurrent.CancellationException.class);
        assertThat(calls).hasValue(2);
    }
    @Test void separateRoundsCannotBeCombinedIntoInventedSimultaneousAvailability() throws Exception {
        var calls=new AtomicInteger(); var nanos=new AtomicLong();
        var readiness=new DataReadiness(2,Duration.ofSeconds(1),Duration.ofSeconds(30),
                (query,signal) -> Set.of(0,3).contains(calls.getAndIncrement()),delay -> nanos.addAndGet(delay.toNanos()),nanos::get);
        var result=readiness.await(target,() -> {},ignored -> {});
        assertThat(result.state()).isEqualTo(DataReadiness.State.INSUFFICIENT_DATA);
        assertThat(result.observations().get(DataReadiness.Signal.LOGS)).isEqualTo(DataReadiness.Availability.NOT_OBSERVED);
    }
    @Test void lateObservationsCanBecomeAvailableWithoutClaimingCompleteEvidence() throws Exception {
        var calls=new AtomicInteger(); var nanos=new AtomicLong(); var progress=new ArrayList<DataReadiness.Result>();
        var readiness=new DataReadiness(3,Duration.ofSeconds(1),Duration.ofSeconds(30),
                (query,signal) -> calls.getAndIncrement()>=4,delay -> nanos.addAndGet(delay.toNanos()),nanos::get);
        var result=readiness.await(target,() -> {},progress::add);
        assertThat(result.state()).isEqualTo(DataReadiness.State.OBSERVATIONS_AVAILABLE);
        assertThat(result.attempts()).isEqualTo(3);
        assertThat(result.coverage()).isEqualTo("UNKNOWN");
        assertThat(progress).extracting(DataReadiness.Result::state).containsExactly(DataReadiness.State.WAITING,DataReadiness.State.WAITING,DataReadiness.State.OBSERVATIONS_AVAILABLE);
        assertThat(calls).hasValue(6);
    }
}
