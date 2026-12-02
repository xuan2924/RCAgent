package io.rcagent.alert;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/alerts")
public class AlertQueryController {
    private final AlertQueries queries;

    public AlertQueryController(AlertQueries queries) {
        this.queries = queries;
    }

    @GetMapping
    public AlertQueries.AlertPage<AlertView> list(
            @RequestParam(required = false) String service,
            @RequestParam(required = false) AlertLifecycle.Status status,
            @RequestParam(required = false) String before,
            @RequestParam(defaultValue = "20") int limit) {
        return queries.list(service, status, before, limit);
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
