package io.rcagent.telemetry.ingest;

import org.springframework.web.bind.annotation.*;

/** /api/** is protected by the server's ADMIN security chain. */
@RestController
@RequestMapping("/api/telemetry/kafka-health")
public class KafkaTelemetryHealthController {
    private final KafkaTelemetryHealth health;
    public KafkaTelemetryHealthController(KafkaTelemetryHealth health) { this.health=health; }
    @GetMapping public KafkaTelemetryHealth.Snapshot get() { return health.snapshot(); }
}
