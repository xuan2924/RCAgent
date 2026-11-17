package io.rcagent.telemetry;

import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/logs")
public class LogQueryController {
    private final LogQueries queries;
    public LogQueryController(LogQueries queries) { this.queries=queries; }
    @GetMapping public LogQueries.Page query(@RequestParam String service, @RequestParam(required=false) String instance,
            @RequestParam Instant start, @RequestParam Instant end, @RequestParam(required=false) String keyword,
            @RequestParam(required=false) String traceId, @RequestParam(required=false) String severity, @RequestParam(defaultValue="100") int limit, @RequestParam(defaultValue="0") int offset) {
        return queries.query(new LogQuery(service,instance,start,end,keyword,traceId,limit,offset,severity));
    }
}
