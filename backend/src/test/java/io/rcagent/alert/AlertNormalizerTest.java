package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class AlertNormalizerTest {
    private final AlertNormalizer normalizer = new AlertNormalizer(new ObjectMapper(), "primary");
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z");

    private AlertWebhook webhook(
            Map<String, String> labels, Map<String, String> annotations, Instant end) {
        return new AlertWebhook(
                "4",
                "external-group",
                "firing",
                "rcagent",
                Map.of(),
                0L,
                List.of(
                        new AlertWebhook.Alert(
                                "firing",
                                labels,
                                annotations,
                                start,
                                end,
                                "external-fingerprint")));
    }

    @Test
    void identityDoesNotDependOnLabelOrderOrFiringExpiryTime() {
        var labels = new LinkedHashMap<String, String>();
        labels.put("service_name", "mock-orders");
        labels.put("alertname", "PoolWaiting");
        var first =
                normalizer
                        .normalize(
                                webhook(
                                        labels,
                                        Map.of("summary", "waiting"),
                                        start.plusSeconds(60)))
                        .notices()
                        .getFirst();
        var reversed = new LinkedHashMap<String, String>();
        reversed.put("alertname", "PoolWaiting");
        reversed.put("service_name", "mock-orders");
        var repeat =
                normalizer
                        .normalize(
                                webhook(
                                        reversed,
                                        Map.of("summary", "waiting"),
                                        start.plusSeconds(120)))
                        .notices()
                        .getFirst();
        assertThat(repeat.key()).isEqualTo(first.key());
        assertThat(repeat.alertId()).isEqualTo(first.alertId());
        assertThat(first.occurrence().endsAt()).isNull();
        var updated =
                normalizer
                        .normalize(webhook(labels, Map.of("summary", "more waiting"), null))
                        .notices()
                        .getFirst();
        assertThat(updated.key()).isNotEqualTo(first.key());
        assertThat(updated.alertId()).isEqualTo(first.alertId());
    }

    @Test
    void unknownServiceIsArchivedWithoutInventingATarget() {
        assertThat(
                        normalizer
                                .normalize(webhook(Map.of("alertname", "Unscoped"), Map.of(), null))
                                .notices()
                                .getFirst()
                                .scope()
                                .service())
                .isNull();
    }

    @Test
    void serviceNameWinsOverAKubernetesServiceLabelInsteadOfDroppingTheAlert() {
        assertThat(
                        normalizer
                                .normalize(
                                        webhook(
                                                Map.of(
                                                        "service_name",
                                                        "orders",
                                                        "service",
                                                        "gateway"),
                                                Map.of(),
                                                null))
                                .notices()
                                .getFirst()
                                .scope()
                                .service())
                .isEqualTo("orders");
    }

    @Test
    void appAndDeploymentLabelsAreUsedWhenTheCanonicalNameIsAbsent() {
        for (String label : List.of("app", "deployment")) {
            assertThat(
                            normalizer
                                    .normalize(
                                            webhook(
                                                    Map.of("alertname", "Down", label, "billing"),
                                                    Map.of(),
                                                    null))
                                    .notices()
                                    .getFirst()
                                    .scope()
                                    .service())
                    .as(label).isEqualTo("billing");
        }
    }

    @Test
    void malformedUnicodeCannotAliasDifferentLabelIdentitiesOrReachPostgresText() {
        for (String value :
                new String[] {
                    String.valueOf((char) 0xd800),
                    String.valueOf((char) 0xdc00),
                    String.valueOf((char) 0)
                }) {
            assertThatThrownBy(
                            () ->
                                    normalizer.normalize(
                                            webhook(
                                                    Map.of(
                                                            "service_name",
                                                            "orders",
                                                            "detail",
                                                            value),
                                                    Map.of(),
                                                    null)))
                    .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void chineseCiNameIsResolvedToTheCanonicalServiceBeforeValidation() {
        var aliased = new AlertNormalizer(new ObjectMapper(), "primary",
                names -> names.stream().collect(java.util.stream.Collectors.toMap(name -> name,
                        name -> "订单服务".equals(name) ? "orders" : name)));
        var notice = aliased.normalize(webhook(Map.of("service_name", "订单服务", "alertname", "连接池耗尽"), Map.of(), null)).notices().getFirst();
        assertThat(notice.scope().service()).isEqualTo("orders");
        var unknown = aliased.normalize(webhook(Map.of("service_name", "未登记服务"), Map.of(), null)).notices().getFirst();
        assertThat(unknown.scope().service()).isNull();
    }

    @Test
    void aFiftyAlertBatchResolvesEveryServiceInOneLookup() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var batched = new AlertNormalizer(new ObjectMapper(), "primary", names -> {
            calls.incrementAndGet();
            return names.stream().collect(java.util.stream.Collectors.toMap(name -> name,
                    name -> "canonical-" + name));
        });
        var alerts = java.util.stream.IntStream.range(0, 50)
                .mapToObj(i -> new AlertWebhook.Alert("firing",
                        Map.of("alertname", "alarm-" + i, "service_name", "svc-" + i),
                        Map.of(), start, null, null))
                .toList();

        var batch = batched.normalize(new AlertWebhook("4", "group", "firing", "rcagent", Map.of(), 0L, alerts));

        assertThat(batch.notices()).hasSize(50)
                .allMatch(notice -> notice.scope().service().startsWith("canonical-"));
        assertThat(calls).as("one resolver call for the whole batch").hasValue(1);
    }

    @Test
    void preservesTruncationAndRejectsInconsistentGroupsBeforePersistence() {
        var item = webhook(Map.of("service_name", "orders"), Map.of(), null).alerts().getFirst();
        var batch =
                normalizer.normalize(
                        new AlertWebhook(
                                "4",
                                "group",
                                "firing",
                                "rcagent",
                                Map.of("service_name", "orders"),
                                3L,
                                List.of(item, item)));
        assertThat(batch.notices()).hasSize(1);
        assertThat(batch.duplicatesInRequest()).isEqualTo(1);
        assertThat(batch.notices().getFirst().delivery().truncatedAlerts()).isEqualTo(3);
        assertThatThrownBy(
                        () ->
                                normalizer.normalize(
                                        new AlertWebhook(
                                                "4",
                                                "group",
                                                "firing",
                                                "rcagent",
                                                Map.of("service_name", "gateway"),
                                                0L,
                                                List.of(item))))
                .isInstanceOf(BusinessException.class);
    }
}
