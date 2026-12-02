package io.rcagent.telemetry;

import io.rcagent.alias.ServiceAliasService;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;

@RestController
@RequestMapping("/api/logs")
public class LogQueryController {
    private final LogQueries queries;
    private final ServiceAliasService aliases;
    private final LogPayloadParser parser;
    public LogQueryController(LogQueries queries, ServiceAliasService aliases, com.fasterxml.jackson.databind.ObjectMapper json) { this.queries=queries; this.aliases=aliases; this.parser=new LogPayloadParser(json); }
    @GetMapping public LogsResolvedView query(@RequestParam String service, @RequestParam(required=false) String domain,
            @RequestParam(required=false) String instance,
            @RequestParam Instant start, @RequestParam Instant end, @RequestParam(required=false) String keyword,
            @RequestParam(required=false) String traceId, @RequestParam(required=false) String severity, @RequestParam(defaultValue="100") int limit, @RequestParam(defaultValue="0") int offset) {
        var resolution = aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip());
        return LogsResolvedView.of(queries.query(new LogQuery(resolution.service(),instance,start,end,keyword,traceId,limit,offset,severity)), resolution, parser);
    }
}
