package io.rcagent.outbox;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/** Terminal delivery failures stay visible, and OPERATOR can revive one with the same event id. */
@RestController
@RequestMapping("/api/outbound-events")
public class OutboundEventController {
    private final OutboundEventService service;

    public OutboundEventController(OutboundEventService service) {
        this.service = service;
    }

    @GetMapping("/dead")
    public List<OutboundEventView> dead(@RequestParam(defaultValue = "50") int limit) {
        return service.dead(limit);
    }

    @PostMapping("/{eventId}/retry")
    public OutboundEventView retry(@PathVariable UUID eventId) {
        return service.retry(eventId);
    }
}
