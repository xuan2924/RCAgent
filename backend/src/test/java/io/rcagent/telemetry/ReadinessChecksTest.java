package io.rcagent.telemetry;

import io.rcagent.common.BusinessException;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

class ReadinessChecksTest {
    private final DataReadiness.Target target=new DataReadiness.Target("orders",Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-01-01T00:01:00Z"),Set.of(DataReadiness.Signal.LOGS),null);
    @Test void admissionRejectsAThirdCheckRatherThanCreatingAnUnboundedQueue() throws Exception {
        var entered=new CountDownLatch(2); var release=new CountDownLatch(1);
        var checks=new ReadinessChecks(new DataReadiness(1,Duration.ofSeconds(1),Duration.ofSeconds(30),(query,signal) -> {
            entered.countDown();
            try { if (!release.await(5,TimeUnit.SECONDS)) throw new AssertionError("probe release timed out"); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new CancellationException(); }
            return true;
        },ignored -> {},() -> 0L));
        var pool=new ThreadPoolExecutor(2,2,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(2));
        try {
            var first=pool.submit(() -> checks.await(target,() -> {},ignored -> {}));
            var second=pool.submit(() -> checks.await(target,() -> {},ignored -> {}));
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> checks.await(target,() -> {},ignored -> {})).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.code()).isEqualTo("READINESS_BUSY"));
            release.countDown();
            assertThat(first.get(5,TimeUnit.SECONDS).state()).isEqualTo(DataReadiness.State.OBSERVATIONS_AVAILABLE);
            assertThat(second.get(5,TimeUnit.SECONDS).state()).isEqualTo(DataReadiness.State.OBSERVATIONS_AVAILABLE);
        } finally { release.countDown(); pool.shutdownNow(); assertThat(pool.awaitTermination(5,TimeUnit.SECONDS)).isTrue(); }
    }
    @Test void interruptionReleasesAdmissionForLaterRequests() {
        var checks=new ReadinessChecks(new DataReadiness(3,Duration.ofSeconds(1),Duration.ofSeconds(30),
                (query,signal) -> false,ignored -> { throw new InterruptedException("test cancellation"); },() -> 0L));
        for (int request=0;request<3;request++)
            assertThatThrownBy(() -> checks.await(target,() -> {},ignored -> {})).isInstanceOf(InterruptedException.class);
    }
}
