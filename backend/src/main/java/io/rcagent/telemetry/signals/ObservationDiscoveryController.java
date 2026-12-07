package io.rcagent.telemetry.signals;

import io.rcagent.telemetry.read.ReadBulkheads;
import io.rcagent.alias.ServiceAliasService;
import java.time.Instant;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/telemetry")
public class ObservationDiscoveryController {
    private final ObservationDiscovery discovery;
    private final ServiceAliasService aliases;
    private final ReadBulkheads bulkheads;

    public ObservationDiscoveryController(ObservationDiscovery discovery, ServiceAliasService aliases, ReadBulkheads bulkheads) {
        this.discovery = discovery;
        this.aliases = aliases;
        this.bulkheads = bulkheads;
    }

    @GetMapping("/services")
    public ObservationDiscovery.ServicesResult services(@RequestParam Instant start, @RequestParam Instant end,
            @RequestParam(required = false) String prefix, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "100") int limit) {
        return bulkheads.ui(() -> discovery.services(start, end, prefix, cursor, limit));
    }

    @GetMapping("/metrics")
    public MetricsResolvedView metrics(@RequestParam String service,
            @RequestParam(required = false) String domain,
            @RequestParam Instant start, @RequestParam Instant end,
            @RequestParam(required = false) String prefix, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "100") int limit) {
        var resolution = aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip());
        var result = bulkheads.ui(() -> discovery.metrics(resolution.service(), start, end, prefix, cursor, limit));
        return MetricsResolvedView.of(result, resolution);
    }
}
