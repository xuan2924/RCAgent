package io.rcagent.telemetry.changes;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Bearer-protected ingestion for deploy/config/K8s change sources. */
@RestController
@RequestMapping("/api/changes")
public class ChangeEventWebhookController {
    private final ChangeEventService service;
    public ChangeEventWebhookController(ChangeEventService service) { this.service = service; }

    @Schema(name = "ChangeEventReceipt")
    public record Receipt(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id) {}

    @PostMapping("/webhook")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Receipt accept(@Valid @RequestBody ChangeEventRequest request) {
        return new Receipt(service.record(request));
    }
}
