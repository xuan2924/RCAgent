package io.rcagent.alert;

import io.rcagent.alias.ServiceAliasService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/alerts")
public class AlertQueryController {
    private final AlertQueries queries;
    private final ServiceAliasService aliases;

    public AlertQueryController(AlertQueries queries, ServiceAliasService aliases) {
        this.queries = queries;
        this.aliases = aliases;
    }

    @GetMapping
    public AlertQueries.AlertPage<AlertView> list(
            @RequestParam(required = false) String service,
            @RequestParam(required = false) String domain,
            @RequestParam(required = false) AlertLifecycle.Status status,
            @RequestParam(required = false) String before,
            @RequestParam(defaultValue = "20") int limit) {
        String canonical = service == null || service.isBlank() ? null
                : aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip()).service();
        return queries.list(canonical, status, before, limit);
    }

    @GetMapping("/{id}")
    public AlertQueries.AlertDetail detail(@PathVariable String id) {
        return queries.detail(id);
    }

    @GetMapping("/{id}/events")
    public AlertQueries.AlertPage<AlertQueries.AlertEventView> events(
            @PathVariable String id,
            @RequestParam(required = false) String before,
            @RequestParam(defaultValue = "10") int limit) {
        return queries.events(id, before, limit);
    }
}
