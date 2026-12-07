package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

class GenericWebhookAdapterTest {
    private final ObjectMapper json = new ObjectMapper();
    private final GenericWebhookAdapter adapter = new GenericWebhookAdapter();

    private com.fasterxml.jackson.databind.JsonNode body(String title, String groupKey) throws Exception {
        String extra = groupKey == null ? "" : ",\"groupKey\":\"" + groupKey + "\"";
        return json.readTree("{\"ciName\":\"orders\",\"title\":\"" + title + "\"" + extra + ",\"priority\":\"P1\","
                + "\"status\":\"firing\",\"startsAt\":\"2026-01-01T00:00:00Z\",\"description\":\"等待连接\"}");
    }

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

    @Test
    void alertNameIsPartOfTheGroupKeySoDifferentFailuresNeverShareAGroup() throws Exception {
        var disk = adapter.parse(body("DiskFull", null));
        var oom = adapter.parse(body("OOMKill", null));

        assertThat(disk.groupLabels()).containsEntry("alertname", "DiskFull");
        assertThat(oom.groupLabels()).containsEntry("alertname", "OOMKill");
        var normalizer = new AlertNormalizer(json, "primary");
        assertThat(normalizer.normalize(disk).notices().getFirst().scope().id())
                .isNotEqualTo(normalizer.normalize(oom).notices().getFirst().scope().id());
    }

    @Test
    void aCustomGroupKeyIsPreservedAndParticipatesInGroupIdentity() throws Exception {
        var storage = adapter.parse(body("DiskFull", "storage"));
        var network = adapter.parse(body("DiskFull", "network"));
        assertThat(storage.groupKey()).isEqualTo("storage");
        assertThat(storage.alerts().getFirst().labels()).containsEntry("group_key", "storage");

        var normalizer = new AlertNormalizer(json, "primary");
        assertThat(normalizer.normalize(storage).notices().getFirst().scope().id())
                .isNotEqualTo(normalizer.normalize(network).notices().getFirst().scope().id());
    }
}
