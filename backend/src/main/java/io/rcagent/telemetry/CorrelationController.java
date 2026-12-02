package io.rcagent.telemetry;

import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/correlation")
public class CorrelationController {
    private final SignalCorrelation correlation;
    private final ReadBulkheads bulkheads;
    public CorrelationController(SignalCorrelation correlation, ReadBulkheads bulkheads) { this.correlation=correlation; this.bulkheads=bulkheads; }
    @GetMapping public SignalCorrelation.Result query(@RequestParam String service,@RequestParam(required=false) String instance,
            @RequestParam(required=false) String traceId,@RequestParam Instant start,@RequestParam Instant end,
            @RequestParam(required=false) String metricName,@RequestParam(defaultValue="GAUGE") MetricKind metricKind) {
        var selection = new CorrelationQuery(service,instance,traceId,start,end,metricName,metricKind);
        return bulkheads.ui(() -> correlation.query(selection));
    }
}
