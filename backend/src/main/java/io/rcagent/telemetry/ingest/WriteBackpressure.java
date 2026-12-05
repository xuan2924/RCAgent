package io.rcagent.telemetry.ingest;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Pauses the Kafka consumer when ClickHouse writes are slow or failing and resumes it once storage probes healthy. */
public final class WriteBackpressure {
    /** The part of a Kafka listener container that this gate controls. */
    public interface Pausable { void pause(); void resume(); }

    private final Pausable consumer;
    private final long slowNanos;
    private final LongSupplier ticker;
    private final BooleanSupplier storageHealthy;
    private final AtomicBoolean paused = new AtomicBoolean();

    public WriteBackpressure(Pausable consumer, Duration slowThreshold, LongSupplier ticker, BooleanSupplier storageHealthy) {
        this.consumer = consumer;
        this.slowNanos = slowThreshold.toNanos();
        this.ticker = ticker;
        this.storageHealthy = storageHealthy;
    }

    /** Stores the batch; a slow write pauses afterwards, a failed write pauses and rethrows so no offset is committed. */
    public <T> void write(List<T> batch, Consumer<List<T>> store) {
        long started = ticker.getAsLong();
        try {
            store.accept(batch);
        } catch (RuntimeException | Error failure) {
            pause();
            throw failure;
        }
        if (ticker.getAsLong() - started > slowNanos) pause();
    }

    /** Called periodically while paused; resumes only after the storage health check succeeds. */
    public void probe() {
        if (paused.get() && storageHealthy.getAsBoolean() && paused.compareAndSet(true, false)) consumer.resume();
    }

    public boolean paused() { return paused.get(); }

    private void pause() {
        if (paused.compareAndSet(false, true)) consumer.pause();
    }
}
