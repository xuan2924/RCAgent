package io.rcagent.mock;

import java.util.*;
import static io.rcagent.mock.TelemetryPublisher.*;

/** One immutable pending frame, no backlog. Fixed-delay scheduling supplies the retry interval. */
public final class EmissionLoop {
    public record Status(String state,UUID frameId,ScenarioControl.State sourceState,java.time.Instant generatedAt,int attempt,Map<Signal,Outcome> signals) {
        public Status { signals=Map.copyOf(signals); }
    }
    private final ScenarioControl control;
    private final ScenarioGenerator generator;
    private final TelemetryPublisher publisher;
    private final int maxAttempts;
    private ScenarioFrame pending;
    private int attempt;
    private final EnumMap<Signal,Outcome> outcomes=new EnumMap<>(Signal.class);
    private volatile Status status=new Status("IDLE",null,null,null,0,Map.of());
    public EmissionLoop(ScenarioControl control,ScenarioGenerator generator,TelemetryPublisher publisher,int maxAttempts) {
        if (maxAttempts<1 || maxAttempts>5) throw new IllegalArgumentException("Attempt budget must be 1–5");
        this.control=control; this.generator=generator; this.publisher=publisher; this.maxAttempts=maxAttempts;
    }
    public Status status() { return status; }
    public synchronized void tick() {
        if (pending==null) {
            var sourceState=control.snapshot();
            try { pending=generator.next(sourceState); }
            catch (RuntimeException failure) {
                status=new Status("GENERATION_FAILED",null,sourceState,null,0,Map.of());
                throw failure;
            }
            attempt=0; outcomes.clear();
            for (var signal:Signal.values()) outcomes.put(signal,Outcome.UNCERTAIN);
        }
        attempt++; update("SENDING");
        for (var signal:Signal.values()) {
            if (!outcomes.get(signal).retryable()) continue;
            Outcome outcome;
            try { outcome=Objects.requireNonNull(publisher.publish(signal,pending)); }
            catch (RuntimeException unexpected) { outcome=Outcome.INTERNAL_ERROR; }
            if (outcome.retryable() && attempt>=maxAttempts) outcome=Outcome.EXHAUSTED;
            outcomes.put(signal,outcome); update("SENDING");
        }
        if (outcomes.values().stream().anyMatch(Outcome::retryable)) update("RETRYING");
        else {
            update(outcomes.values().stream().allMatch(Outcome::accepted)?"COLLECTOR_ACCEPTED":"NOT_FULLY_CONFIRMED");
            pending=null;
        }
    }
    private void update(String state) { status=new Status(state,pending.frameId(),pending.sourceState(),pending.generatedAt(),attempt,outcomes); }
}
