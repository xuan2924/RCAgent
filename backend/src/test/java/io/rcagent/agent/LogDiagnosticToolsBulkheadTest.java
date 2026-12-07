package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.LogDiagnosticTools;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;
import io.rcagent.telemetry.ingest.IngestionWatermark;
import io.rcagent.telemetry.ingest.InMemoryIngestionWatermark;
import io.rcagent.telemetry.logs.LogQueries;
import io.rcagent.telemetry.read.ReadBulkheads;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Agent log tools draw on the Agent read bulkhead only; latch stubs stand in for slow storage (mock, no real container). */
class LogDiagnosticToolsBulkheadTest {
    private final LogQueries logs = mock(LogQueries.class);
    private final ReadBulkheads bulkheads = new ReadBulkheads(1, 1, Duration.ofMillis(50));
    private final LogDiagnosticTools tools =
            new LogDiagnosticTools(logs, new InMemoryIngestionWatermark(), new ObjectMapper().findAndRegisterModules(), bulkheads);
    private final ExecutorService pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4));
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final TaskView task = new TaskView(UUID.randomUUID(), "timeout", "orders",
            Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:01:00Z"), "RUNNING", "admin", Instant.EPOCH, null);

    @AfterEach void stop() { release.countDown(); pool.shutdownNow(); }

    @Test void fullAgentBulkheadRejectsAgentLogReadsBeforeStorageWhileUiPermitStaysFree() throws Exception {
        var held = pool.submit(() -> bulkheads.agent(() -> { started.countDown(); await(); return "slow"; }));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();

        for (String tool : List.of("query_logs", "aggregate_log_patterns"))
            assertThatThrownBy(() -> tools.execute(task, new DiagnosticModel.Call("id", tool, "{}"), () -> {}))
                    .as(tool)
                    .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("READ_BULKHEAD_FULL"));
        verifyNoInteractions(logs);
        assertThat(bulkheads.ui(() -> "ui-ok")).isEqualTo("ui-ok");

        release.countDown();
        held.get(2, TimeUnit.SECONDS);
    }

    @Test void inFlightAgentLogQueryHoldsAnAgentPermitAndNeverAUiPermit() throws Exception {
        when(logs.query(any())).thenAnswer(call -> {
            started.countDown();
            await();
            return new LogQueries.Page(List.of(), false, null, "NO_DATA");
        });
        var running = pool.submit(() -> tools.execute(task, new DiagnosticModel.Call("id", "query_logs", "{}"), () -> {}));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> bulkheads.agent(() -> "never"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("READ_BULKHEAD_FULL"));
        assertThat(bulkheads.ui(() -> "ui-ok")).isEqualTo("ui-ok");

        release.countDown();
        assertThat(running.get(2, TimeUnit.SECONDS).content()).contains("\"queryState\":\"NO_DATA\"");
    }

    private void await() {
        try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
