package io.rcagent.telemetry;

import java.time.Instant;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/telemetry")
public class ObservationDiscoveryController {
    private final ObservationDiscovery discovery;

    public ObservationDiscoveryController(ObservationDiscovery discovery) {
        this.discovery = discovery;
    }

    @GetMapping("/services")
    public ObservationDiscovery.ServicesResult services(@RequestParam Instant start, @RequestParam Instant end) {
        return discovery.services(start, end);
    }

    @GetMapping("/metrics")
    public ObservationDiscovery.MetricsResult metrics(@RequestParam String service,
            @RequestParam Instant start, @RequestParam Instant end) {
        return discovery.metrics(service, start, end);
    }
}
