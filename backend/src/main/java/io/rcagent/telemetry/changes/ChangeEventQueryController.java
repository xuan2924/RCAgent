package io.rcagent.telemetry.changes;

import io.rcagent.alias.ServiceAliasService;
import io.rcagent.telemetry.read.ReadBulkheads;
import java.time.Instant;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/telemetry")
public class ChangeEventQueryController {
    private final ChangeEventService changes;
    private final ServiceAliasService aliases;
    private final ReadBulkheads bulkheads;

    public ChangeEventQueryController(ChangeEventService changes, ServiceAliasService aliases, ReadBulkheads bulkheads) {
        this.changes = changes; this.aliases = aliases; this.bulkheads = bulkheads;
    }

    @GetMapping("/changes")
    public ChangeEventsView query(@RequestParam(required = false) String service,
            @RequestParam(required = false) String domain,
            @RequestParam Instant start, @RequestParam Instant end,
            @RequestParam(required = false) ChangeType type,
            @RequestParam(defaultValue = "100") int limit, @RequestParam(defaultValue = "0") int offset) {
        var resolution = service == null || service.isBlank() ? null
                : aliases.resolve(service.strip(), domain == null || domain.isBlank() ? null : domain.strip());
        var page = bulkheads.ui(() -> changes.query(resolution == null ? null : resolution.service(), start, end, type, limit, offset));
        return ChangeEventsView.of(page, resolution);
    }
}
