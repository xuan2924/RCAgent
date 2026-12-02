package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

class GenericWebhookAdapterTest {
    private final ObjectMapper json = new ObjectMapper();
    private final GenericWebhookAdapter adapter = new GenericWebhookAdapter();

    @Test
    void chineseCiNameAndPriorityBecomeCanonicalLabels() throws Exception {
        var body = json.readTree("{\"ciName\":\"订单服务\",\"title\":\"连接池耗尽\",\"priority\":\"P1\","
                + "\"status\":\"firing\",\"startsAt\":\"2026-01-01T00:00:00Z\",\"description\":\"等待连接\"}");
        var webhook = adapter.parse(body);
        assertThat(adapter.type()).isEqualTo("generic");
        assertThat(webhook.version()).isEqualTo("4");
        var alert = webhook.alerts().getFirst();
        assertThat(alert.status()).isEqualTo("firing");
        assertThat(alert.labels()).containsEntry("service_name", "订单服务")
                .containsEntry("alertname", "连接池耗尽")
                .doesNotContainKey("priority");
        assertThat(alert.annotations()).containsEntry("summary", "等待连接")
                .containsEntry("priority", "P1");
    }
}
