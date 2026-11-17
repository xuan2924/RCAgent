package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

class DiagnosisPoolTest {
    @Test
    void shutdownCancelsFutureEvenWhenOperationTemporarilyIgnoresInterrupt() throws Exception {
        var pool = new DiagnosisPool(Duration.ZERO);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var daemon = new AtomicBoolean();
        var future =
                pool.submit(
                        () -> {
                            daemon.set(Thread.currentThread().isDaemon());
                            entered.countDown();
                            while (release.getCount() > 0) {
                                try {
                                    release.await();
                                } catch (InterruptedException ignored) {
                                    /* Explicit interruption-resistant test double. */
                                }
                            }
                        });
        try {
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            pool.stop();
            assertThat(future.isCancelled()).isTrue();
            assertThat(daemon).isTrue();
            assertThat(pool.isShutdown()).isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(2, TimeUnit.SECONDS)).isTrue();
        }
    }
}
