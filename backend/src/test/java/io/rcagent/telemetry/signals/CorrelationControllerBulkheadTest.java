package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.logs.LogEntry;
import io.rcagent.telemetry.read.ReadBulkheads;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.auth.SecurityConfig;
import io.rcagent.common.ApiErrors;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** /api/correlation reads take UI read-bulkhead permits; a full Agent bulkhead does not affect them (mock storage). */
@WebMvcTest(controllers = CorrelationController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class, CorrelationControllerBulkheadTest.SingleCallBulkheads.class})
class CorrelationControllerBulkheadTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-01-01T00:10:00Z");

    /** Plain class (not @TestConfiguration) so application-wide component scans never pick it up; @Import still reads its @Bean. */
    static class SingleCallBulkheads {
        @Bean ReadBulkheads readBulkheads() { return new ReadBulkheads(1, 1, Duration.ofMillis(50)); }
    }

    @Autowired MockMvc mvc;
    @Autowired ReadBulkheads bulkheads;
    @MockitoBean SignalCorrelation correlation;
    @MockitoBean ServiceAliasService aliases;

    @org.junit.jupiter.api.BeforeEach
    void defaultResolution() {
        org.mockito.Mockito.when(aliases.resolve("orders", null))
                .thenReturn(new ServiceAliasService.Resolution("orders", "orders", null, false));
    }

    private final ExecutorService pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4));
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach void stop() { release.countDown(); pool.shutdownNow(); }

    @Test void fullUiBulkheadRejectsCorrelationWithRetryable503BeforeQuerying() throws Exception {
        when(correlation.query(any())).thenReturn(emptyResult());
        var held = hold(true);
        mvc.perform(request()).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("READ_BULKHEAD_FULL"));
        verify(correlation, never()).query(any());

        release.countDown();
        held.get(2, TimeUnit.SECONDS);
        mvc.perform(request()).andExpect(status().isOk())
                .andExpect(jsonPath("$.consistency").value("INDEPENDENT_QUERIES"));
    }

    @Test void fullAgentBulkheadDoesNotBlockCorrelationReads() throws Exception {
        when(correlation.query(any())).thenReturn(emptyResult());
        var held = hold(false);
        mvc.perform(request()).andExpect(status().isOk());
        verify(correlation).query(any());
        release.countDown();
        held.get(2, TimeUnit.SECONDS);
    }

    @Test void aliasAndDomainAreResolvedBeforeTheCorrelationQuery() throws Exception {
        org.mockito.Mockito.when(aliases.resolve("order-svc-prom", "shop"))
                .thenReturn(new ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true));
        when(correlation.query(any())).thenReturn(emptyResult());

        mvc.perform(get("/api/correlation").param("service", "order-svc-prom").param("domain", "shop")
                        .param("start", START.toString()).param("end", END.toString())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        var captor = org.mockito.ArgumentCaptor.forClass(CorrelationQuery.class);
        verify(correlation).query(captor.capture());
        assertThat(captor.getValue().service()).isEqualTo("orders");
    }

    @Test void correlationRowsAreParsedLogViewsAndUnrequestedSectionsAreOmitted() throws Exception {
        var entry = new LogEntry(java.util.UUID.randomUUID(), START, "orders", "one", "ERROR",
                "{\"body\":\"pool exhausted\",\"attributes\":{\"db\":\"main\"}}", null, null);
        when(correlation.query(any())).thenReturn(new SignalCorrelation.Result(
                new SignalCorrelation.LogAssociation("TRACE_ID", "NOT_REQUESTED", null),
                List.of(new SignalCorrelation.ContextLog(entry, "UNLINKED")), "READY", false,
                new SignalCorrelation.MetricAssociation("SERVICE_INSTANCE_TIME", "NOT_REQUESTED", null),
                START, END, "CLICKHOUSE", "INDEPENDENT_QUERIES"));
        mvc.perform(request()).andExpect(status().isOk())
                .andExpect(jsonPath("$.timeContext[0].entry.body").value("pool exhausted"))
                .andExpect(jsonPath("$.timeContext[0].entry.structured").value(true))
                .andExpect(jsonPath("$.timeContext[0].entry.attributes[0].key").value("db"))
                .andExpect(jsonPath("$.timeContext[0].entry.traceId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.timeContext[0].relation").value("UNLINKED"))
                .andExpect(jsonPath("$.linkedLogs.page").doesNotExist())
                .andExpect(jsonPath("$.metrics.result").doesNotExist());
    }

    private Future<String> hold(boolean ui) throws InterruptedException {
        Supplier<String> slow = () -> {
            started.countDown();
            try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return "slow";
        };
        var future = pool.submit(() -> ui ? bulkheads.ui(slow) : bulkheads.agent(slow));
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        return future;
    }

    private static MockHttpServletRequestBuilder request() {
        return get("/api/correlation").param("service", "orders").param("start", START.toString())
                .param("end", END.toString()).with(user("admin").roles("ADMIN"));
    }

    private static SignalCorrelation.Result emptyResult() {
        return new SignalCorrelation.Result(new SignalCorrelation.LogAssociation("TRACE_ID", "NOT_REQUESTED", null), List.of(),
                "NO_DATA", false, new SignalCorrelation.MetricAssociation("SERVICE_INSTANCE_TIME", "NOT_REQUESTED", null),
                START, END, "CLICKHOUSE", "INDEPENDENT_QUERIES");
    }
}
