package io.rcagent.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

/** Terminal delivery failures stay visible, and OPERATOR can revive one with the same event id. */
@RestController
@RequestMapping("/api/outbound-events")
public class OutboundEventController {
    private static final Logger LOG = LoggerFactory.getLogger(OutboundEventController.class);

    private final OutboundEventService service;

    public OutboundEventController(OutboundEventService service) {
        this.service = service;
    }

    @GetMapping("/dead")
    public List<OutboundEventView> dead(@RequestParam(defaultValue = "50") int limit) {
        return service.dead(limit);
    }

    @PostMapping("/{eventId}/retry")
    public OutboundEventView retry(@PathVariable UUID eventId, Principal principal) {
        OutboundEventView view = service.retry(eventId);
        LOG.info("Outbound event {} manually revived by {}", eventId, principal.getName());
        return view;
    }
}
