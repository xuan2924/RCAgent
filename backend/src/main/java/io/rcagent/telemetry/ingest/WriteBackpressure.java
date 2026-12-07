package io.rcagent.telemetry.ingest;

import io.rcagent.common.BusinessException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Pauses one Kafka signal at a time when its ClickHouse writes are slow or failing and resumes it after an exponential
 * backoff probe succeeds. A local write-permit rejection is not a storage outage and therefore never pauses consumers.
 */
public final class WriteBackpressure {
    /** The part of a Kafka listener container that this gate controls. */
    public interface Pausable { void pause(); void resume(); }

    /** Signals are paused independently: a slow span insert must not stop log ingestion. */
    public enum Signal { LOGS, METRICS, SPANS }

    private static final Duration BASE_BACKOFF = Duration.ofSeconds(2), MAX_BACKOFF = Duration.ofSeconds(30);
    private final Map<Signal, Pausable> consumers = new EnumMap<>(Signal.class);
    private final Map<Signal, State> states = new EnumMap<>(Signal.class);
    private final long slowNanos;
    private final LongSupplier ticker;
    private final BooleanSupplier storageHealthy;

    public WriteBackpressure(Map<Signal, Pausable> consumers, Duration slowThreshold, LongSupplier ticker, BooleanSupplier storageHealthy) {
        consumers.forEach((signal, consumer) -> {
            this.consumers.put(signal, consumer);
            this.states.put(signal, new State());
        });
        this.slowNanos = slowThreshold.toNanos();
        this.ticker = ticker;
        this.storageHealthy = storageHealthy;
    }

    /** Single-signal constructor for focused tests and explicit signal wiring. */
    public WriteBackpressure(Pausable consumer, Duration slowThreshold, LongSupplier ticker, BooleanSupplier storageHealthy) {
        this(Map.of(Signal.LOGS, consumer), slowThreshold, ticker, storageHealthy);
    }

    /** Stores one signal's batch; a slow write pauses that signal, a failed write pauses and rethrows so no offset is committed. */
    public <T> void write(Signal signal, List<T> batch, Consumer<List<T>> store) {
        long started = ticker.getAsLong();
        try {
            store.accept(batch);
        } catch (RuntimeException | Error failure) {
            if (!localContention(failure)) pause(signal);
            throw failure;
        }
        if (ticker.getAsLong() - started > slowNanos) pause(signal);
    }

    public <T> void write(List<T> batch, Consumer<List<T>> store) { write(Signal.LOGS, batch, store); }

    /** Called periodically while paused; each signal resumes only after its own backoff elapsed and storage probes healthy. */
    public void probe() {
        long now = ticker.getAsLong();
        for (var entry : states.entrySet()) {
            State state = entry.getValue();
            if (!state.paused.get() || now < state.nextProbeAt) continue;
            if (storageHealthy.getAsBoolean() && state.paused.compareAndSet(true, false)) {
                state.attempts = 0;
                state.nextProbeAt = 0;
                consumers.get(entry.getKey()).resume();
            } else {
                state.attempts++;
                state.nextProbeAt = now + backoffNanos(state.attempts);
            }
        }
    }

    public boolean paused(Signal signal) { return states.get(signal).paused.get(); }

    public boolean paused() { return states.values().stream().anyMatch(state -> state.paused.get()); }

    private void pause(Signal signal) {
        State state = states.get(signal);
        if (state.paused.compareAndSet(false, true)) {
            state.attempts = 0;
            state.nextProbeAt = ticker.getAsLong() + backoffNanos(0);
            consumers.get(signal).pause();
        }
    }

    private static long backoffNanos(int attempts) {
        long millis = BASE_BACKOFF.toMillis() << Math.min(attempts, 4);
        return Duration.ofMillis(Math.min(millis, MAX_BACKOFF.toMillis())).toNanos();
    }

    private static boolean localContention(Throwable failure) {
        return failure instanceof BusinessException business && "TELEMETRY_BUSY".equals(business.code());
    }

    private static final class State {
        final AtomicBoolean paused = new AtomicBoolean();
        long nextProbeAt;
        int attempts;
    }
}
