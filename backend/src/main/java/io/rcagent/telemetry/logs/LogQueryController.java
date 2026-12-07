package io.rcagent.telemetry.logs;

import io.rcagent.telemetry.read.ReadBulkheads;
import io.rcagent.alias.ServiceAliasService;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/logs")
public class LogQueryController {
    private final LogQueries queries;
    private final ServiceAliasService aliases;
    private final LogPayloadParser parser;
    private final ReadBulkheads bulkheads;
    public LogQueryController(LogQueries queries, ServiceAliasService aliases, com.fasterxml.jackson.databind.ObjectMapper json, ReadBulkheads bulkheads) { this.queries=queries; this.aliases=aliases; this.parser=new LogPayloadParser(json); this.bulkheads=bulkheads; }
    @GetMapping public LogsResolvedView query(@RequestParam(required=false) String service, @RequestParam(required=false) String domain,
            @RequestParam(required=false) String instance,
            @RequestParam Instant start, @RequestParam Instant end, @RequestParam(required=false) String keyword,
            @RequestParam(required=false) String traceId, @RequestParam(required=false) String severity, @RequestParam(defaultValue="100") int limit, @RequestParam(defaultValue="0") int offset) {
        var resolution = service==null || service.isBlank() ? null
                : aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip());
        var selection = new LogQuery(resolution==null?null:resolution.service(),instance,start,end,keyword,traceId,limit,offset,severity);
        return LogsResolvedView.of(bulkheads.ui(() -> queries.query(selection)), resolution, parser);
    }
}
