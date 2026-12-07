package io.rcagent.telemetry.signals;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Service and metric catalog reads take UI read-bulkhead permits; a full Agent bulkhead does not affect them (mock storage). */
@WebMvcTest(controllers = ObservationDiscoveryController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class, ObservationDiscoveryControllerBulkheadTest.SingleCallBulkheads.class})
class ObservationDiscoveryControllerBulkheadTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-01-01T01:00:00Z");

    /** Plain class (not @TestConfiguration) so application-wide component scans never pick it up; @Import still reads its @Bean. */
    static class SingleCallBulkheads {
        @Bean ReadBulkheads readBulkheads() { return new ReadBulkheads(1, 1, Duration.ofMillis(50)); }
    }

    @Autowired MockMvc mvc;
    @Autowired ReadBulkheads bulkheads;
    @MockitoBean ObservationDiscovery discovery;
    @MockitoBean ServiceAliasService aliases;

    private final ExecutorService pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(4));
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach void stubs() {
        when(discovery.services(START, END, null, null, 100)).thenReturn(new ObservationDiscovery.ServicesResult(List.of("orders"), false, START, END));
        when(discovery.metrics("orders", START, END, null, null, 100)).thenReturn(new ObservationDiscovery.MetricsResult(List.of(), false, START, END));
        when(aliases.resolve("orders", null)).thenReturn(new ServiceAliasService.Resolution("orders", "orders", null, false));
    }

    @AfterEach void stop() { release.countDown(); pool.shutdownNow(); }

    @Test void fullUiBulkheadRejectsServiceAndMetricCatalogReadsBeforeQuerying() throws Exception {
        var held = hold(true);
        mvc.perform(services()).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("READ_BULKHEAD_FULL"));
        mvc.perform(metrics()).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("READ_BULKHEAD_FULL"));
        verify(discovery, never()).services(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
        verify(discovery, never()).metrics(any(), any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());

        release.countDown();
        held.get(2, TimeUnit.SECONDS);
        mvc.perform(services()).andExpect(status().isOk()).andExpect(jsonPath("$.services[0]").value("orders"));
    }

    @Test void fullAgentBulkheadDoesNotBlockCatalogReads() throws Exception {
        var held = hold(false);
        mvc.perform(services()).andExpect(status().isOk());
        mvc.perform(metrics()).andExpect(status().isOk()).andExpect(jsonPath("$.resolution.service").value("orders"));
        release.countDown();
        held.get(2, TimeUnit.SECONDS);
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

    private static MockHttpServletRequestBuilder services() {
        return get("/api/telemetry/services").param("start", START.toString()).param("end", END.toString())
                .with(user("admin").roles("ADMIN"));
    }

    private static MockHttpServletRequestBuilder metrics() {
        return get("/api/telemetry/metrics").param("service", "orders").param("start", START.toString())
                .param("end", END.toString()).with(user("admin").roles("ADMIN"));
    }
}
