package io.rcagent.mock;

import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** Ephemeral simulated source state; an acknowledgement is not evidence of downstream recovery. */
public final class ScenarioControl {
    public enum Phase { NORMAL, POOL_TIMEOUT, DOWNSTREAM_SLOW_CASCADE, ERROR_SPIKE_BAD_DEPLOY, CPU_THROTTLE_PRESSURE, HEALTHY_NOISE_TRAFFIC }
    public record State(UUID epoch,long revision,Phase phase,Instant changedAt) {}
    public record Change(@NotNull UUID requestId,@NotNull UUID expectedEpoch,@NotNull @PositiveOrZero Long expectedRevision,@NotNull Phase phase) {}
    public record Receipt(UUID requestId,State appliedState,State currentState,boolean changed,boolean replayed) {}
    private record Applied(Change command,State state,boolean changed) {}
    public static final class Conflict extends RuntimeException {
        private final String code;
        public Conflict(String code) { super(code); this.code=code; }
        public String code() { return code; }
    }
    private static final int HISTORY_LIMIT=128;
    private final Clock clock;
    private final LinkedHashMap<UUID,Applied> history=new LinkedHashMap<>();
    private State state;
    public ScenarioControl(Clock clock,UUID epoch) {
        this.clock=Objects.requireNonNull(clock);
        state=new State(Objects.requireNonNull(epoch),0,Phase.NORMAL,clock.instant());
    }
    public synchronized State snapshot() { return state; }
    public synchronized Receipt change(Change command) {
        Objects.requireNonNull(command); Objects.requireNonNull(command.requestId()); Objects.requireNonNull(command.phase()); Objects.requireNonNull(command.expectedRevision());
        if (!state.epoch().equals(command.expectedEpoch())) throw new Conflict("STALE_SOURCE_EPOCH");
        var previous=history.get(command.requestId());
        if (previous!=null) {
            if (!previous.command().equals(command)) throw new Conflict("ACTION_ID_REUSED");
            return new Receipt(command.requestId(),previous.state(),state,previous.changed(),true);
        }
        if (state.revision()!=command.expectedRevision()) throw new Conflict("STALE_SOURCE_REVISION");
        boolean changed=state.phase()!=command.phase();
        if (changed) {
            if (state.revision()>=9007199254740991L) throw new Conflict("SOURCE_REVISION_LIMIT");
            state=new State(state.epoch(),state.revision()+1,command.phase(),clock.instant());
        }
        history.put(command.requestId(),new Applied(command,state,changed));
        if (history.size()>HISTORY_LIMIT) history.pollFirstEntry();
        return new Receipt(command.requestId(),state,state,changed,false);
    }
}
