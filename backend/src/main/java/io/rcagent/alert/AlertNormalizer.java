package io.rcagent.alert;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;

/**
 * Canonical event identity is independent of receiver retries, supplied fingerprints and firing
 * expiry.
 */
public final class AlertNormalizer {
    public record Scope(String id, String source, String service, String labels) {}

    public record Delivery(String groupKey, String receiver, long truncatedAlerts) {}

    public record Notice(
            String key,
            String alertId,
            Scope scope,
            AlertLifecycle.Occurrence occurrence,
            String name,
            String labels,
            String annotations,
            Delivery delivery) {}

    public record Batch(List<Notice> notices, List<String> repeats) {
        public Batch {
            notices = List.copyOf(notices);
            repeats = List.copyOf(repeats);
        }
        public int duplicatesInRequest() { return repeats.size(); }
        public int deliveries(String key) { return 1 + Collections.frequency(repeats,key); }
    }

    private static final Instant MAX_TIME = Instant.parse("2106-01-01T00:00:00Z");
    private final ObjectMapper json;
    private final String source;

    private final java.util.function.Function<Collection<String>, Map<String, String>> resolver;

    public AlertNormalizer(ObjectMapper json, String source) {
        this(json, source, names -> Map.of());
    }

    /**
     * The resolver maps a batch of upstream CI names to canonical services; it must not run inside a transaction.
     * A name missing from the result is used as-is, so an unknown name is pass-through rather than an error.
     */
    public AlertNormalizer(ObjectMapper json, String source,
                           java.util.function.Function<Collection<String>, Map<String, String>> resolver) {
        if (source == null || !source.matches("[a-zA-Z0-9._:-]{1,64}"))
            throw new IllegalArgumentException("Invalid alert source identifier");
        this.json = json;
        this.source = source;
        this.resolver = java.util.Objects.requireNonNull(resolver);
    }

    public Batch normalize(AlertWebhook webhook) {
        if (webhook == null
                || !"4".equals(webhook.version())
                || webhook.alerts() == null
                || webhook.alerts().isEmpty()
                || webhook.alerts().size() > 50) throw invalid();
        status(webhook.status());
        text(webhook.receiver(), 128);
        text(webhook.groupKey(), 4096);
        var groupLabels = fields(webhook.groupLabels(), 32, 128, 512);
        long truncated = webhook.truncatedAlerts() == null ? 0 : webhook.truncatedAlerts();
        if (truncated < 0 || truncated > 1_000_000) throw invalid();
        String groupJson = encode(groupLabels);
        var pending = new ArrayList<Pending>();
        for (var alert : webhook.alerts()) {
            if (alert == null) throw invalid();
            var labels = fields(alert.labels(), 32, 128, 512);
            var annotations = fields(alert.annotations(), 16, 128, 2048);
            for (var group : groupLabels.entrySet()) {
                if (!Objects.equals(group.getValue(), labels.get(group.getKey()))) throw invalid();
            }
            var state = status(alert.status());
            time(alert.startsAt());
            if (state == AlertLifecycle.Status.RESOLVED) time(alert.endsAt());
            var occurrence =
                    new AlertLifecycle.Occurrence(
                            state,
                            alert.startsAt(),
                            state == AlertLifecycle.Status.RESOLVED ? alert.endsAt() : null);
            pending.add(new Pending(encode(labels), encode(annotations), state, occurrence,
                    alert.startsAt(), labels.get("alertname"),
                    firstNonBlank(labels.get("service_name"), labels.get("service"),
                            labels.get("app"), labels.get("deployment"))));
        }
        // One resolver call for the whole batch: the alias cache answers from memory after the first storm.
        var resolved = resolveServices(pending);
        var notices = new LinkedHashMap<String, Notice>();
        var repeats = new ArrayList<String>();
        for (var p : pending) {
            String service = resolvedService(p.rawService(), resolved);
            String alertId = digest(List.of(source, p.labelJson()));
            String groupId = digest(List.of(source, service == null ? "" : service, groupJson));
            String key =
                    digest(
                            List.of(
                                    alertId,
                                    p.state().name(),
                                    p.startsAt().toString(),
                                    p.occurrence().endsAt() == null
                                            ? ""
                                            : p.occurrence().endsAt().toString(),
                                    p.annotationJson()));
            if (notices.putIfAbsent(
                    key,
                    new Notice(
                            key,
                            alertId,
                            new Scope(groupId, source, service, groupJson),
                            p.occurrence(),
                            p.name(),
                            p.labelJson(),
                            p.annotationJson(),
                            new Delivery(webhook.groupKey(), webhook.receiver(), truncated))) != null) repeats.add(key);
        }
        return new Batch(
                new ArrayList<>(notices.values()), repeats);
    }

    private record Pending(String labelJson, String annotationJson, AlertLifecycle.Status state,
                           AlertLifecycle.Occurrence occurrence, Instant startsAt, String name, String rawService) {}

    private Map<String, String> resolveServices(List<Pending> pending) {
        var names = pending.stream().map(Pending::rawService).filter(Objects::nonNull).distinct().toList();
        if (names.isEmpty()) return Map.of();
        var resolved = resolver.apply(names);
        return resolved == null ? Map.of() : resolved;
    }

    /** An unknown name (or an ambiguous batch miss) keeps the upstream name; an explicit null rejects the service. */
    private static String resolvedService(String raw, Map<String, String> resolved) {
        if (raw == null) return null;
        String service = resolved.containsKey(raw) ? resolved.get(raw) : raw;
        return service != null && service.matches("[a-zA-Z0-9._:-]{1,128}") ? service : null;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return null;
    }

    private static AlertLifecycle.Status status(String value) {
        if ("firing".equals(value)) return AlertLifecycle.Status.FIRING;
        if ("resolved".equals(value)) return AlertLifecycle.Status.RESOLVED;
        throw invalid();
    }

    private static Map<String, String> fields(
            Map<String, String> values, int count, int keyLength, int valueLength) {
        if (values == null) return Map.of();
        if (values.size() > count) throw invalid();
        var canonical = new TreeMap<String, String>();
        values.forEach(
                (key, value) -> {
                    text(key, keyLength);
                    if (value == null || value.length() > valueLength || !unicode(value))
                        throw invalid();
                    canonical.put(key, value);
                });
        return canonical;
    }

    private static void text(String value, int maximum) {
        if (value == null || value.isBlank() || value.length() > maximum || !unicode(value))
            throw invalid();
    }

    private static boolean unicode(String value) {
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character == 0 || Character.isLowSurrogate(character)) return false;
            if (Character.isHighSurrogate(character)) {
                if (++i >= value.length() || !Character.isLowSurrogate(value.charAt(i)))
                    return false;
            }
        }
        return true;
    }

    private static void time(Instant value) {
        if (value == null || value.isBefore(Instant.EPOCH) || !value.isBefore(MAX_TIME))
            throw invalid();
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw invalid();
        }
    }

    private String digest(Object value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(encode(value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(
                "INVALID_ALERT_WEBHOOK", "告警通知格式、分组、时间或大小无效", HttpStatus.BAD_REQUEST);
    }
}
