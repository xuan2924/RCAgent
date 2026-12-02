package io.rcagent.telemetry;

import io.rcagent.alias.ServiceAliasService;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/traces")
public class TraceQueryController {
    private final TraceQueries queries;
    private final ServiceAliasService aliases;
    public TraceQueryController(TraceQueries queries, ServiceAliasService aliases) { this.queries=queries; this.aliases=aliases; }
    @GetMapping public TracesSearchResolvedView search(@RequestParam String service,@RequestParam(required=false) String domain,@RequestParam(required=false) String instance,
            @RequestParam Instant start,@RequestParam Instant end,@RequestParam(required=false) String keyword,@RequestParam(defaultValue="50") int limit) {
        var resolution = aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip());
        return TracesSearchResolvedView.of(queries.search(new TraceSearch(resolution.service(),instance,start,end,keyword,limit)), resolution);
    }
    @GetMapping("/{traceId}") public TraceView trace(@PathVariable String traceId,@RequestParam Instant start,@RequestParam Instant end) {
        return queries.trace(new TraceWindow(traceId,start,end));
    }
}
