package io.rcagent.telemetry.signals;

import static org.mockito.Mockito.*;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.telemetry.read.ReadBulkheads;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

class TopologyControllerTest {
    @Test
    void aliasAndDomainAreResolvedBeforeTheTopologyQuery() {
        var topology = mock(ServiceTopology.class);
        var aliases = mock(ServiceAliasService.class);
        var start = Instant.parse("2026-01-01T00:00:00Z");
        var end = start.plusSeconds(600);
        when(aliases.resolve("order-svc-prom", "shop"))
                .thenReturn(new ServiceAliasService.Resolution("order-svc-prom", "orders", "shop", true));

        new TopologyController(topology, new ReadBulkheads(1, 1, Duration.ofMillis(50)), aliases)
                .query("order-svc-prom", "shop", null, start, end);

        verify(topology).query("orders", null, start, end);
    }
}
