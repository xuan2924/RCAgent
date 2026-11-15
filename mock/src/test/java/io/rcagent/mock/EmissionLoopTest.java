package io.rcagent.mock;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static io.rcagent.mock.TelemetryPublisher.*;

class EmissionLoopTest {
    private final Clock clock=Clock.fixed(Instant.parse("2026-01-01T00:00:10Z"),ZoneOffset.UTC);
    private final ScenarioControl control=new ScenarioControl(clock,UUID.randomUUID());
    private ScenarioGenerator generator() { return new ScenarioGenerator(clock,UUID::randomUUID,control.snapshot()); }
    @Test void retriesOnlyUncertainSignalsAndKeepsTheExactFrameAcrossStageChanges() {
        var seen=new ArrayList<ScenarioFrame>(); var signals=new ArrayList<Signal>();
        var loop=new EmissionLoop(control,generator(),(signal,frame) -> { seen.add(frame); signals.add(signal); return signal==Signal.METRICS && seen.size()<4?Outcome.UNCERTAIN:Outcome.ACCEPTED; },3);
        loop.tick(); assertThat(loop.status().state()).isEqualTo("RETRYING");
        control.change(new ScenarioControl.Change(UUID.randomUUID(),control.snapshot().epoch(),0L,ScenarioControl.Phase.POOL_TIMEOUT));
        loop.tick(); assertThat(signals).containsExactly(Signal.LOGS,Signal.METRICS,Signal.TRACES,Signal.METRICS);
        assertThat(seen).allMatch(frame -> frame==seen.getFirst());
        assertThat(loop.status().state()).isEqualTo("COLLECTOR_ACCEPTED");
        loop.tick(); assertThat(seen.getLast().sourceState().phase()).isEqualTo(ScenarioControl.Phase.POOL_TIMEOUT);
    }
    @Test void boundedRetriesDoNotClaimUncertainDataWasStoredOrDefinitelyLost() {
        var seen=new ArrayList<UUID>();
        var loop=new EmissionLoop(control,generator(),(signal,frame) -> { seen.add(frame.frameId()); return Outcome.UNCERTAIN; },2);
        loop.tick(); loop.tick();
        assertThat(loop.status().state()).isEqualTo("NOT_FULLY_CONFIRMED");
        assertThat(loop.status().signals().values()).containsOnly(Outcome.EXHAUSTED);
        assertThat(seen).containsOnly(seen.getFirst());
        loop.tick(); assertThat(seen.getLast()).isNotEqualTo(seen.getFirst());
    }
    @Test void generationFailureDoesNotLeaveAnOldAcceptedStatusLookingCurrent() {
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var generator=new ScenarioGenerator(clock,() -> calls.incrementAndGet()>4?new UUID(0,0):UUID.randomUUID(),control.snapshot());
        var loop=new EmissionLoop(control,generator,(signal,frame) -> Outcome.ACCEPTED,3);
        loop.tick(); assertThat(loop.status().state()).isEqualTo("COLLECTOR_ACCEPTED");
        assertThatThrownBy(loop::tick).isInstanceOf(IllegalStateException.class);
        assertThat(loop.status().state()).isEqualTo("GENERATION_FAILED");
        assertThat(loop.status().frameId()).isNull();
    }
    @Test void partialSuccessIsNotRetriedAsIfNothingWasAccepted() {
        var signals=new ArrayList<Signal>();
        var loop=new EmissionLoop(control,generator(),(signal,frame) -> { signals.add(signal); return Outcome.PARTIAL_REJECTED; },3);
        loop.tick(); assertThat(loop.status().state()).isEqualTo("NOT_FULLY_CONFIRMED");
        assertThat(loop.status().attempt()).isEqualTo(1);
        assertThat(signals).hasSize(3);
    }
}
