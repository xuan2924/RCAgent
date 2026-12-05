package io.rcagent.telemetry.metrics;

import io.rcagent.telemetry.read.ReadBulkheads;
import io.rcagent.alias.ServiceAliasService;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/metrics")
public class MetricQueryController {
    private final MetricQueries queries;
    private final ServiceAliasService aliases;
    private final ReadBulkheads bulkheads;
    public MetricQueryController(MetricQueries queries, ServiceAliasService aliases, ReadBulkheads bulkheads) { this.queries=queries; this.aliases=aliases; this.bulkheads=bulkheads; }
    @GetMapping public MetricsQueryResolvedView query(@RequestParam String service,@RequestParam(required=false) String domain,@RequestParam String name,
            @RequestParam(defaultValue="GAUGE") MetricKind kind,@RequestParam(required=false) String instance,
            @RequestParam Instant start,@RequestParam Instant end,@RequestParam(defaultValue="RAW") MetricAggregation aggregation,
            @RequestParam(defaultValue="60") int bucketSeconds,@RequestParam(defaultValue="500") int limit,
            @RequestParam(required=false) String labelKey,@RequestParam(required=false) String labelValue) {
        var resolution = aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip());
        var selection = new MetricQuery(resolution.service(),name,kind,instance,start,end,aggregation,bucketSeconds,limit,labelKey,labelValue);
        return MetricsQueryResolvedView.of(bulkheads.ui(() -> queries.query(selection)), resolution);
    }
}
