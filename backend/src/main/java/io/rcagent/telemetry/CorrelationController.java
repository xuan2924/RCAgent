package io.rcagent.telemetry;

import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/correlation")
public class CorrelationController {
    private final SignalCorrelation correlation;
    public CorrelationController(SignalCorrelation correlation) { this.correlation=correlation; }
    @GetMapping public SignalCorrelation.Result query(@RequestParam String service,@RequestParam(required=false) String instance,
            @RequestParam(required=false) String traceId,@RequestParam Instant start,@RequestParam Instant end,
            @RequestParam(required=false) String metricName,@RequestParam(defaultValue="GAUGE") MetricKind metricKind) {
        return correlation.query(new CorrelationQuery(service,instance,traceId,start,end,metricName,metricKind));
    }
}
