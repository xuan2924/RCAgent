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
        clock.addAndGet(Duration.ofSeconds(5).toNanos());
        gate.probe();
        gate.probe();
        assertThat(consumer.calls).containsExactly("pause", "resume");
    }

    @Test
    void oneSlowSignalPausesOnlyItsOwnConsumer() {
        var logs = new Consumer(); var metrics = new Consumer(); var spans = new Consumer();
        var perSignal = new WriteBackpressure(java.util.Map.of(
                WriteBackpressure.Signal.LOGS, logs, WriteBackpressure.Signal.METRICS, metrics, WriteBackpressure.Signal.SPANS, spans),
                Duration.ofSeconds(2), clock::get, storageHealthy::get);
        perSignal.write(WriteBackpressure.Signal.LOGS, List.of(1), batch -> clock.addAndGet(Duration.ofSeconds(3).toNanos()));
        assertThat(perSignal.paused(WriteBackpressure.Signal.LOGS)).isTrue();
        assertThat(perSignal.paused(WriteBackpressure.Signal.METRICS)).isFalse();
        assertThat(perSignal.paused(WriteBackpressure.Signal.SPANS)).isFalse();
        assertThat(logs.calls).containsExactly("pause");
        assertThat(metrics.calls).isEmpty();
        assertThat(spans.calls).isEmpty();
    }

    @Test
    void localWritePermitContentionIsNotTreatedAsAStorageOutage() {
        assertThatThrownBy(() -> gate.write(List.of(1), batch -> {
            throw new io.rcagent.common.BusinessException("TELEMETRY_BUSY", "busy", org.springframework.http.HttpStatus.TOO_MANY_REQUESTS);
        })).isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThat(consumer.calls).isEmpty();
        assertThat(gate.paused()).isFalse();
    }

    @Test
    void failedProbesBackOffExponentiallyUntilStorageReturns() {
        assertThatThrownBy(() -> gate.write(List.of(1), batch -> { throw new IllegalStateException("clickhouse down"); }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(consumer.calls).containsExactly("pause");
        long[] expectedProbeSeconds = {2, 6, 14, 30};
        for (long seconds : expectedProbeSeconds) {
            clock.set(java.time.Duration.ofSeconds(seconds - 1).toNanos());
            gate.probe();
            assertThat(consumer.calls).as("probe before backoff at %ds", seconds).containsExactly("pause");
            clock.set(java.time.Duration.ofSeconds(seconds).toNanos());
            gate.probe();
            assertThat(consumer.calls).as("probe at backoff %ds", seconds).containsExactly("pause");
        }
        storageHealthy.set(true);
        clock.set(java.time.Duration.ofSeconds(60).toNanos());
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
