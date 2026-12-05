package io.rcagent.telemetry.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WriteBackpressureTest {
    static final class Consumer implements WriteBackpressure.Pausable {
        final List<String> calls = new ArrayList<>();
        @Override public void pause() { calls.add("pause"); }
        @Override public void resume() { calls.add("resume"); }
    }

    private final AtomicLong clock = new AtomicLong();
    private final AtomicBoolean storageHealthy = new AtomicBoolean(false);
    private final Consumer consumer = new Consumer();
    private final WriteBackpressure gate = new WriteBackpressure(consumer, Duration.ofSeconds(2), clock::get, storageHealthy::get);

    @Test
    void slowWritePausesTheConsumerButStillStoresTheBatchAndRecoveryResumesIt() {
        var stored = new ArrayList<Integer>();
        gate.write(List.of(1, 2, 3), batch -> { clock.addAndGet(Duration.ofSeconds(3).toNanos()); stored.addAll(batch); });
        assertThat(stored).containsExactly(1, 2, 3);
        assertThat(consumer.calls).containsExactly("pause");

        gate.probe();
        assertThat(consumer.calls).containsExactly("pause");

        storageHealthy.set(true);
        gate.probe();
        gate.probe();
        assertThat(consumer.calls).containsExactly("pause", "resume");
    }

    @Test
    void fastWriteNeverPauses() {
        gate.write(List.of(1), batch -> clock.addAndGet(Duration.ofMillis(10).toNanos()));
        assertThat(consumer.calls).isEmpty();
    }

    @Test
    void failedWritePausesAndRethrowsSoTheOffsetIsNotCommitted() {
        var failure = new IllegalStateException("clickhouse down");
        assertThatThrownBy(() -> gate.write(List.of(1), batch -> { throw failure; })).isSameAs(failure);
        assertThat(consumer.calls).containsExactly("pause");
    }
}
