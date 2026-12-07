package io.rcagent.telemetry.changes;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.common.ApiErrors;
import io.rcagent.telemetry.read.ReadBulkheads;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ChangeEventQueryControllerTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    @Test void resolvesTheAliasAndReturnsTheChangeTimeline() throws Exception {
        var service = mock(ChangeEventService.class);
        var aliases = mock(ServiceAliasService.class);
        when(aliases.resolve("order-svc", null))
                .thenReturn(new ServiceAliasService.Resolution("order-svc", "orders", "shop", true));
        var event = new ChangeEvent(UUID.randomUUID(), "orders", "prod", ChangeType.DEPLOY, "deploy orders", "",
                "1.0", "1.1", "ci", "mock", START, Map.of("revision", 7));
        when(service.query(eq("orders"), eq(START), eq(START.plusSeconds(3600)), eq(ChangeType.DEPLOY), eq(100), eq(0)))
                .thenReturn(new ChangeEventService.Page(List.of(event), false, null, "READY"));
        var mvc = MockMvcBuilders.standaloneSetup(new ChangeEventQueryController(service, aliases, new ReadBulkheads()))
                .setControllerAdvice(new ApiErrors()).build();
        mvc.perform(get("/api/telemetry/changes").param("service", "order-svc")
                        .param("start", START.toString()).param("end", START.plusSeconds(3600).toString())
                        .param("type", "DEPLOY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].changeType").value("DEPLOY"))
                .andExpect(jsonPath("$.resolution.service").value("orders"))
                .andExpect(jsonPath("$.state").value("READY"));
    }
}
