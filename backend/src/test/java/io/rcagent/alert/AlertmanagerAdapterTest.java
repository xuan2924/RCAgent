package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

class AlertmanagerAdapterTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final AlertmanagerAdapter adapter = new AlertmanagerAdapter(json);

    @Test
    void v4PayloadIsProjectedWithoutLosingLabelsOrTimes() throws Exception {
        var body = json.readTree("{\"version\":\"4\",\"groupKey\":\"g\",\"status\":\"firing\",\"receiver\":\"rcagent\","
                + "\"groupLabels\":{},\"truncatedAlerts\":0,\"alerts\":[{\"status\":\"firing\","
                + "\"labels\":{\"alertname\":\"PoolWaiting\",\"service_name\":\"orders\"},"
                + "\"annotations\":{\"summary\":\"waiting\"},\"startsAt\":\"2026-01-01T00:00:00Z\"}]}");
        var webhook = adapter.parse(body);
        assertThat(adapter.type()).isEqualTo("alertmanager");
        assertThat(webhook.version()).isEqualTo("4");
        assertThat(webhook.alerts()).singleElement().satisfies(a -> {
            assertThat(a.labels()).containsEntry("service_name", "orders");
            assertThat(a.startsAt()).isEqualTo(java.time.Instant.parse("2026-01-01T00:00:00Z"));
        });
    }
}
