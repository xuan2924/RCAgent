package io.rcagent.mock;

import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** Ephemeral simulated source state; an acknowledgement is not evidence of downstream recovery. */
public final class ScenarioControl {
    public enum Phase { NORMAL, POOL_TIMEOUT, DOWNSTREAM_SLOW_CASCADE, ERROR_SPIKE_BAD_DEPLOY, CPU_THROTTLE_PRESSURE, HEALTHY_NOISE_TRAFFIC }
    public enum RemediationAction { EXPAND_DB_POOL, ISOLATE_SLOW_DOWNSTREAM, ROLLBACK_BAD_DEPLOY, RELIEVE_CPU_THROTTLE, RESTORE_MOCK_OUTPUT }
    public record State(UUID epoch,long revision,Phase phase,Instant changedAt) {}
    public record Change(@NotNull UUID requestId,@NotNull UUID expectedEpoch,@NotNull @PositiveOrZero Long expectedRevision,@NotNull Phase phase) {}
    public record Remediation(@NotNull UUID requestId,@NotNull UUID expectedEpoch,@NotNull @PositiveOrZero Long expectedRevision,@NotNull RemediationAction action) {}
    /** Generic ActionDispatcher webhook command; the fingerprint is bound by the caller's approval. */
    public record ActionCommand(@NotNull UUID requestId,@NotNull RemediationAction action,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Pattern(regexp="[0-9a-f]{64}") String fingerprint,
            String service,Map<String,Object> parameters) {}
    public record ActionReceipt(UUID requestId,String status,Phase phase,long revision,boolean changed,boolean replayed) {}
    public record Receipt(UUID requestId,State appliedState,State currentState,boolean changed,boolean replayed) {}
    private record Applied(Object command,State state,boolean changed) {}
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
    /**
     * Applies a webhook action using the current source revision and remembers the request id for
     * idempotent replays. The caller's approval fingerprint is not re-derived here; the receiver
     * only requires it to be present and well-formed.
     */
    public synchronized ActionReceipt applyAction(ActionCommand command) {
        Objects.requireNonNull(command);Objects.requireNonNull(command.requestId());Objects.requireNonNull(command.action());
        var previous=history.get(command.requestId());
        if(previous!=null) {
            if(!(previous.command() instanceof Remediation remediation) || remediation.action()!=command.action())
                throw new Conflict("ACTION_ID_REUSED");
            return new ActionReceipt(command.requestId(),"APPLIED",previous.state().phase(),
                    previous.state().revision(),previous.changed(),true);
        }
        var receipt=remediate(new Remediation(command.requestId(),state.epoch(),state.revision(),command.action()));
        return new ActionReceipt(command.requestId(),"APPLIED",receipt.appliedState().phase(),
                receipt.appliedState().revision(),receipt.changed(),false);
    }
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
    /**
     * Applies a targeted simulated remediation action. Control-plane execution increments revision
     * even when the chosen action does not match the active fault, letting independent downstream
     * observation verification distinguish APPLIED from RECOVERED.
     */
    public synchronized Receipt remediate(Remediation command) {
        Objects.requireNonNull(command); Objects.requireNonNull(command.requestId()); Objects.requireNonNull(command.action()); Objects.requireNonNull(command.expectedRevision());
        if (!state.epoch().equals(command.expectedEpoch())) throw new Conflict("STALE_SOURCE_EPOCH");
        var previous=history.get(command.requestId());
        if (previous!=null) {
            if (!previous.command().equals(command)) throw new Conflict("ACTION_ID_REUSED");
            return new Receipt(command.requestId(),previous.state(),state,previous.changed(),true);
        }
        if (state.revision()!=command.expectedRevision()) throw new Conflict("STALE_SOURCE_REVISION");
        if (state.phase()==Phase.NORMAL) throw new Conflict("ALREADY_NORMAL");
        if (state.revision()>=9007199254740991L) throw new Conflict("SOURCE_REVISION_LIMIT");
        boolean resolves=switch (command.action()) {
            case RESTORE_MOCK_OUTPUT -> true;
            case EXPAND_DB_POOL -> state.phase()==Phase.POOL_TIMEOUT;
            case ISOLATE_SLOW_DOWNSTREAM -> state.phase()==Phase.DOWNSTREAM_SLOW_CASCADE;
            case ROLLBACK_BAD_DEPLOY -> state.phase()==Phase.ERROR_SPIKE_BAD_DEPLOY;
            case RELIEVE_CPU_THROTTLE -> state.phase()==Phase.CPU_THROTTLE_PRESSURE;
        };
        Phase nextPhase=resolves?Phase.NORMAL:state.phase();
        state=new State(state.epoch(),state.revision()+1,nextPhase,clock.instant());
        history.put(command.requestId(),new Applied(command,state,true));
        if (history.size()>HISTORY_LIMIT) history.pollFirstEntry();
        return new Receipt(command.requestId(),state,state,true,false);
    }
}
