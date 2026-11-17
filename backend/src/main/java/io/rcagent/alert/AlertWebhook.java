package io.rcagent.alert;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Standard Alertmanager v4 projection; URLs and raw HTTP credentials are deliberately not archived.
 */
public record AlertWebhook(
        String version,
        String groupKey,
        String status,
        String receiver,
        Map<String, String> groupLabels,
        Long truncatedAlerts,
        List<Alert> alerts) {
    public record Alert(
            String status,
            Map<String, String> labels,
            Map<String, String> annotations,
            Instant startsAt,
            Instant endsAt,
            String fingerprint) {}
}
