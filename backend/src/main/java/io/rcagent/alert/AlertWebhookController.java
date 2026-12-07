package io.rcagent.alert;

import com.fasterxml.jackson.databind.JsonNode;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@RestController
public class AlertWebhookController {
    private final AlertIngestion ingestion;
    private final Map<String, AlertSourceAdapter> adapters;

    public AlertWebhookController(AlertIngestion ingestion, List<AlertSourceAdapter> adapters) {
        this.ingestion = ingestion;
        this.adapters = adapters.stream().collect(Collectors.toUnmodifiableMap(AlertSourceAdapter::type, Function.identity()));
    }

    /** Existing senders keep working: the bare path is Alertmanager. */
    @PostMapping("/api/alerts/webhook")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public AlertPlan.Receipt accept(@RequestBody JsonNode body) {
        return handle("alertmanager", body);
    }

    @PostMapping("/api/alerts/webhook/{source}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public AlertPlan.Receipt acceptFrom(@PathVariable String source, @RequestBody JsonNode body) {
        return handle(source, body);
    }

    private AlertPlan.Receipt handle(String source, JsonNode body) {
        var adapter = adapters.get(source);
        if (adapter == null) throw new BusinessException("ALERT_SOURCE_UNKNOWN", "未知告警来源类型", HttpStatus.NOT_FOUND);
        return ingestion.accept(adapter.type(), adapter.parse(body));
    }
}
