package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.read.ReadBulkheads;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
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
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = ObservationDiscoveryController.class, properties = {
        "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
        "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"})
@Import({SecurityConfig.class, ApiErrors.class, ReadBulkheads.class})
class ObservationDiscoveryControllerTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-01-01T01:00:00Z");

    @Autowired MockMvc mvc;
    @MockitoBean ObservationDiscovery discovery;
    @MockitoBean ServiceAliasService aliases;

    @Test void metricsQueryUsesTheCanonicalServiceAndReturnsInputAndResolution() throws Exception {
        when(aliases.resolve("order-svc-prom", null))
                .thenReturn(new ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true));
        when(discovery.metrics("orders", START, END, null, null, 100))
                .thenReturn(new ObservationDiscovery.MetricsResult(List.of(), false, START, END));

        mvc.perform(get("/api/telemetry/metrics").param("service", "order-svc-prom")
                        .param("start", START.toString()).param("end", END.toString())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolution.input").value("order-svc-prom"))
                .andExpect(jsonPath("$.resolution.service").value("orders"))
                .andExpect(jsonPath("$.resolution.aliased").value(true));
        verify(discovery).metrics(eq("orders"), eq(START), eq(END), eq(null), eq(null), eq(100));
    }

    @Test void aliasFromAnotherDomainIsRejectedBeforeQueryingStorage() throws Exception {
        when(aliases.resolve("order-svc-prom", "finance"))
                .thenThrow(new BusinessException("CROSS_DOMAIN_DENIED", "别名不属于所请求的业务域", HttpStatus.FORBIDDEN));

        mvc.perform(get("/api/telemetry/metrics").param("service", "order-svc-prom").param("domain", "finance")
                        .param("start", START.toString()).param("end", END.toString())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CROSS_DOMAIN_DENIED"));
        org.mockito.Mockito.verify(discovery, org.mockito.Mockito.never()).metrics(any(), any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }
}
