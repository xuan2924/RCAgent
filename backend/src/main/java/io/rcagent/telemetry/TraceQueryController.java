package io.rcagent.telemetry;

import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/traces")
public class TraceQueryController {
    private final TraceQueries queries;
    public TraceQueryController(TraceQueries queries) { this.queries=queries; }
    @GetMapping public TraceQueries.SearchResult search(@RequestParam String service,@RequestParam(required=false) String instance,
            @RequestParam Instant start,@RequestParam Instant end,@RequestParam(required=false) String keyword,@RequestParam(defaultValue="50") int limit) {
        return queries.search(new TraceSearch(service,instance,start,end,keyword,limit));
    }
    @GetMapping("/{traceId}") public TraceView trace(@PathVariable String traceId,@RequestParam Instant start,@RequestParam Instant end) {
        return queries.trace(new TraceWindow(traceId,start,end));
    }
}
