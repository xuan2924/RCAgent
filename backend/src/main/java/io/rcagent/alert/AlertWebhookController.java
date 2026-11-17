package io.rcagent.alert;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
public class AlertWebhookController {
    private final AlertIngestion ingestion;

    public AlertWebhookController(AlertIngestion ingestion) {
        this.ingestion = ingestion;
    }

    @PostMapping("/api/alerts/webhook")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public AlertPlan.Receipt accept(@RequestBody AlertWebhook webhook) {
        return ingestion.accept(webhook);
    }
}
