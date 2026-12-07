package io.rcagent.telemetry.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.rcagent.common.BusinessException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** UI and Agent reads draw on separate Resilience4j bulkheads; controlled latch stubs stand in for slow storage. */
class ReadBulkheadsTest {
    private final ExecutorService pool = new java.util.concurrent.ThreadPoolExecutor(6, 6, 0, TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(8));
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach void stop() { release.countDown(); pool.shutdownNow(); }

    @Test void fullAgentBulkheadRejectsFastAndUiReadsStillReturnPromptly() throws Exception {
        var bulkheads = new ReadBulkheads(2, 2, Duration.ofMillis(50));
        var held = holdAgentPermits(bulkheads, 2);
        long begin = System.nanoTime();
        assertThatThrownBy(() -> bulkheads.agent(() -> "never"))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("READ_BULKHEAD_FULL"));
        assertThat(bulkheads.ui(() -> "ui-ok")).isEqualTo("ui-ok");
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofMillis(500));
        release.countDown();
        for (var f : held) f.get(2, TimeUnit.SECONDS);
    }

    @Test void fullUiBulkheadDoesNotBlockAgentReads() throws Exception {
        var bulkheads = new ReadBulkheads(1, 2, Duration.ofMillis(50));
        var started = new CountDownLatch(1);
        var held = pool.submit(() -> bulkheads.ui(() -> { started.countDown(); await(); return "slow"; }));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> bulkheads.ui(() -> "never")).isInstanceOf(BusinessException.class);
        assertThat(bulkheads.agent(() -> "agent-ok")).isEqualTo("agent-ok");
        release.countDown();
        held.get(2, TimeUnit.SECONDS);
    }

    @Test void fullUiAndAgentBulkheadsLeaveRecoveryReadsIndependent() throws Exception {
        var bulkheads = new ReadBulkheads(1, 1, 1, Duration.ofMillis(50));
        var started = new CountDownLatch(2);
        var held = pool.submit(() -> bulkheads.ui(() -> { started.countDown(); await(); return "ui"; }));
        var agent = pool.submit(() -> bulkheads.agent(() -> { started.countDown(); await(); return "agent"; }));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> bulkheads.ui(() -> "never")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> bulkheads.agent(() -> "never")).isInstanceOf(BusinessException.class);
        assertThat(bulkheads.recovery(() -> "recovery-ok")).isEqualTo("recovery-ok");
        release.countDown();
        held.get(2, TimeUnit.SECONDS); agent.get(2, TimeUnit.SECONDS);
    }

    @Test void permitIsReleasedWhenTheReadFails() {
        var bulkheads = new ReadBulkheads(1, 1, Duration.ofMillis(50));
        assertThatThrownBy(() -> bulkheads.agent(() -> { throw new IllegalStateException("boom"); })).isInstanceOf(IllegalStateException.class);
        assertThat(bulkheads.agent(() -> "again")).isEqualTo("again");
    }

    private ArrayList<Future<String>> holdAgentPermits(ReadBulkheads bulkheads, int count) throws InterruptedException {
        var futures = new ArrayList<Future<String>>();
        var started = new CountDownLatch(count);
        for (int i = 0; i < count; i++)
            futures.add(pool.submit(() -> bulkheads.agent(() -> { started.countDown(); await(); return "slow"; })));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        return futures;
    }

    private void await() {
        try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
