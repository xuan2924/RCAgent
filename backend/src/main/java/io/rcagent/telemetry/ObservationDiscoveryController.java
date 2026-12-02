package io.rcagent.telemetry;

import io.rcagent.alias.ServiceAliasService;
import java.time.Instant;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/telemetry")
public class ObservationDiscoveryController {
    private final ObservationDiscovery discovery;
    private final ServiceAliasService aliases;

    public ObservationDiscoveryController(ObservationDiscovery discovery, ServiceAliasService aliases) {
        this.discovery = discovery;
        this.aliases = aliases;
    }

    @GetMapping("/services")
    public ObservationDiscovery.ServicesResult services(@RequestParam Instant start, @RequestParam Instant end) {
        return discovery.services(start, end);
    }

    @GetMapping("/metrics")
    public MetricsResolvedView metrics(@RequestParam String service,
            @RequestParam(required = false) String domain,
            @RequestParam Instant start, @RequestParam Instant end) {
        var resolution = aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip());
        return MetricsResolvedView.of(discovery.metrics(resolution.service(), start, end), resolution);
    }
}
