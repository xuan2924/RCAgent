package io.rcagent.telemetry.traces;

import io.rcagent.telemetry.read.ReadBulkheads;
import io.rcagent.alias.ServiceAliasService;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/traces")
public class TraceQueryController {
    private final TraceQueries queries;
    private final ServiceAliasService aliases;
    private final ReadBulkheads bulkheads;
    public TraceQueryController(TraceQueries queries, ServiceAliasService aliases, ReadBulkheads bulkheads) { this.queries=queries; this.aliases=aliases; this.bulkheads=bulkheads; }
    @GetMapping public TracesSearchResolvedView search(@RequestParam String service,@RequestParam(required=false) String domain,@RequestParam(required=false) String instance,
            @RequestParam Instant start,@RequestParam Instant end,@RequestParam(required=false) String keyword,@RequestParam(defaultValue="50") int limit,
            @RequestParam(required=false) SpanStatus status,@RequestParam(required=false) Integer minDurationMs,
            @RequestParam(required=false) String operationName) {
        var resolution = aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip());
        var selection = new TraceSearch(resolution.service(),instance,start,end,keyword,limit,status,minDurationMs,operationName);
        return TracesSearchResolvedView.of(bulkheads.ui(() -> queries.search(selection)), resolution);
    }
    @GetMapping("/{traceId}") public TraceView trace(@PathVariable String traceId,@RequestParam Instant start,@RequestParam Instant end) {
        var window = new TraceWindow(traceId,start,end);
        return bulkheads.ui(() -> queries.trace(window));
    }
}
