package io.rcagent.telemetry.metrics;

import io.rcagent.telemetry.read.ReadBulkheads;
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
import io.rcagent.common.BusinessException;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = MetricQueryController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class, ReadBulkheads.class})
class MetricQueryControllerAliasTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-01-01T01:00:00Z");

    @Autowired MockMvc mvc;
    @MockitoBean MetricQueries queries;
    @MockitoBean ServiceAliasService aliases;

    @Test void metricQueryUsesTheCanonicalService() throws Exception {
        when(queries.query(any())).thenReturn(new MetricQueries.Result(java.util.List.of(), false, "OK", START, END, MetricAggregation.RAW, 60));
        when(aliases.resolve("order-svc-prom", null))
                .thenReturn(new ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true));

        mvc.perform(get("/api/metrics").param("service", "order-svc-prom").param("name", "cpu")
                        .param("start", START.toString()).param("end", END.toString())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        var captured = ArgumentCaptor.forClass(MetricQuery.class);
        verify(queries).query(captured.capture());
        org.assertj.core.api.Assertions.assertThat(captured.getValue().service()).isEqualTo("orders");
    }

    @Test void metricResponseCarriesTheOriginalInputAndTheResolution() throws Exception {
        when(aliases.resolve("order-svc-prom", null))
                .thenReturn(new ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true));
        when(queries.query(any())).thenReturn(new MetricQueries.Result(java.util.List.of(), false, "OK", START, END, MetricAggregation.RAW, 60));

        mvc.perform(get("/api/metrics").param("service", "order-svc-prom").param("name", "cpu")
                        .param("start", START.toString()).param("end", END.toString())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("OK"))
                .andExpect(jsonPath("$.resolution.input").value("order-svc-prom"))
                .andExpect(jsonPath("$.resolution.service").value("orders"))
                .andExpect(jsonPath("$.resolution.aliased").value(true));
    }

    @Test void aliasFromAnotherDomainIsRejectedBeforeQueryingStorage() throws Exception {
        when(aliases.resolve("order-svc-prom", "finance"))
                .thenThrow(new BusinessException("CROSS_DOMAIN_DENIED", "别名不属于所请求的业务域", HttpStatus.FORBIDDEN));

        mvc.perform(get("/api/metrics").param("service", "order-svc-prom").param("name", "cpu").param("domain", "finance")
                        .param("start", START.toString()).param("end", END.toString())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CROSS_DOMAIN_DENIED"));
        verify(queries, never()).query(any());
    }
}
