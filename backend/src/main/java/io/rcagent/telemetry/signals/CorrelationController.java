package io.rcagent.telemetry.signals;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.telemetry.logs.LogPayloadParser;
import io.rcagent.telemetry.metrics.MetricKind;
import io.rcagent.telemetry.read.ReadBulkheads;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/correlation")
public class CorrelationController {
    private final SignalCorrelation correlation;
    private final ReadBulkheads bulkheads;
    private final ServiceAliasService aliases;
    private final LogPayloadParser parser;
    public CorrelationController(SignalCorrelation correlation, ReadBulkheads bulkheads, ServiceAliasService aliases,
            ObjectMapper json) {
        this.correlation=correlation; this.bulkheads=bulkheads; this.aliases=aliases; this.parser=new LogPayloadParser(json);
    }
    @GetMapping public CorrelationView query(@RequestParam String service,@RequestParam(required=false) String domain,
            @RequestParam(required=false) String instance,
            @RequestParam(required=false) String traceId,@RequestParam Instant start,@RequestParam Instant end,
            @RequestParam(required=false) String metricName,@RequestParam(defaultValue="GAUGE") MetricKind metricKind) {
        var canonical = aliases.resolve(service.strip(),
                domain == null || domain.isBlank() ? null : domain.strip()).service();
        var selection = new CorrelationQuery(canonical,instance,traceId,start,end,metricName,metricKind);
        return CorrelationView.of(bulkheads.ui(() -> correlation.query(selection)), parser);
    }
}
