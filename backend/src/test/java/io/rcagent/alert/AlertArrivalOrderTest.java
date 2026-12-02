package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.time.*;
import java.util.*;

/**
 * I5: the archived alert state must not depend on how the same deliveries arrive (repeated, reordered,
 * split into several requests or merged into one).
 *
 * <p>Compared: alert status, occurrence times, created/last received time, event status and times.
 * `deliveries` counts received deliveries: it is order/split independent, and a repeat adds to it.
 *
 * <p>Task links (task_id) are compared only for repeats and reorders of independent firings. Merged versus
 * split batches legitimately link differently (ADR 0010): a firing and a resolved arriving in one request is
 * only archived, while a firing arriving first in its own request opens a task. The same holds for a
 * firing/resolved pair of one alert whose arrival order is swapped, so those orders are compared on archived
 * state only. This test models the store in memory and proves nothing about PostgreSQL locking.
 */
class AlertArrivalOrderTest {
    static final Instant NOW = Instant.parse("2026-01-01T00:10:00Z");
    static final Instant T0 = NOW.minusSeconds(300);
    static final Instant T1 = NOW.minusSeconds(120);
    static final AlertNormalizer NORMALIZER = new AlertNormalizer(new ObjectMapper(), "primary");

    static AlertWebhook.Alert alert(String name, String status, Instant starts, Instant ends) {
        return new AlertWebhook.Alert(status, Map.of("alertname", name, "service_name", "orders"), Map.of("summary", "s"), starts, ends, null);
    }

    static final AlertWebhook.Alert A_FIRING = alert("a", "firing", T0, null);
    static final AlertWebhook.Alert A_RESOLVED = alert("a", "resolved", T0, T0.plusSeconds(60));
    static final AlertWebhook.Alert A_REOPEN = alert("a", "firing", T1, null);
    static final AlertWebhook.Alert B_FIRING = alert("b", "firing", T1, null);
    static final AlertWebhook.Alert C_RESOLVED = alert("c", "resolved", T0, T0.plusSeconds(30));
    static final AlertWebhook.Alert D_FIRING = alert("d", "firing", T1, null);
    static final AlertWebhook.Alert E_FIRING = alert("e", "firing", T1, null);

    static AlertWebhook hook(List<AlertWebhook.Alert> alerts) {
        return new AlertWebhook("4", "group", alerts.getFirst().status(), "rcagent", Map.of("service_name", "orders"), 0L, alerts);
    }

    static AlertWebhook hook(AlertWebhook.Alert alert) {
        return hook(List.of(alert));
    }

    record Delivery(AlertWebhook hook, String eventKey) {}

    static Delivery delivery(AlertWebhook.Alert alert) {
        var hook = hook(alert);
        return new Delivery(hook, NORMALIZER.normalize(hook).notices().getFirst().key());
    }

    static final class Ticking extends Clock {
        Instant now = NOW;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }

    /** In-memory store that mirrors the SQL upsert semantics of AlertMapper.xml. */
    static final class Db implements AlertStore {
        final Map<String, AlertRows.Archive> alerts = new HashMap<>();
        final Map<String, AlertRows.Group> groups = new HashMap<>();
        final Map<String, AlertRows.Event> events = new HashMap<>();
        final Map<UUID, Set<String>> contexts = new HashMap<>();
        int tasks;

        public AlertPlan.Snapshot lockSnapshot(AlertNormalizer.Batch batch) {
            return new AlertPlan.Snapshot(new ArrayList<>(alerts.values()), new ArrayList<>(groups.values()), new HashSet<>(events.keySet()));
        }

        public void archive(AlertPlan plan) {
            upsertGroups(plan.groups());
            upsertAlerts(plan.alerts());
            for (var e : plan.events()) {
                var old = events.get(e.id());
                events.put(e.id(), old == null ? e : new AlertRows.Event(old.id(), old.alertId(), old.groupId(), old.status(), old.startsAt(), old.endsAt(),
                        old.annotations(), old.groupKey(), old.receiver(), old.firstReceivedAt(),
                        old.lastReceivedAt().isAfter(e.lastReceivedAt()) ? old.lastReceivedAt() : e.lastReceivedAt(),
                        old.deliveries() + e.deliveries(), old.truncatedAlerts(), old.taskOutcome()));
            }
        }

        public AlertPlan.Targets lockTaskTargets(AlertPlan plan) {
            return new AlertPlan.Targets(new ArrayList<>(groups.values()), List.of());
        }

        public void createTasks(AlertPlan plan) {
            tasks += plan.tasks().size();
            upsertGroups(plan.groups());
            upsertAlerts(plan.alerts());
            plan.contexts().forEach(c -> contexts.computeIfAbsent(c.taskId(), k -> new HashSet<>()).add(c.eventId()));
        }

        public void recordNoTask(Collection<String> eventIds, AlertTaskPolicy.Action reason) {}

        private void upsertGroups(List<AlertRows.Group> rows) {
            for (var g : rows) {
                var old = groups.get(g.id());
                groups.put(g.id(), old == null ? g : new AlertRows.Group(g.id(), g.source(), g.service(), g.labels(),
                        g.taskId() != null ? g.taskId() : old.taskId(),
                        g.lastTaskCreatedAt() != null ? g.lastTaskCreatedAt() : old.lastTaskCreatedAt()));
            }
        }

        private void upsertAlerts(List<AlertRows.Archive> rows) {
            for (var a : rows) {
                var old = alerts.get(a.id());
                alerts.put(a.id(), old == null ? a : new AlertRows.Archive(old.id(), old.source(), old.service(), old.name(), old.labels(), a.status(),
                        a.startsAt(), a.endsAt(), a.taskId() != null ? a.taskId() : old.taskId(), old.createdAt(),
                        old.lastReceivedAt().isAfter(a.lastReceivedAt()) ? old.lastReceivedAt() : a.lastReceivedAt()));
            }
        }
    }

    static AlertIngestion service(Db db, Clock clock) {
        return new AlertIngestion(NORMALIZER, new AlertPlanner(new AlertTaskPolicy(), Duration.ofMinutes(15), UUID::randomUUID),
                db, TransactionOperations.withoutTransaction(), clock);
    }

    static Db single(List<AlertWebhook.Alert> order) {
        var db = new Db();
        var ingestion = service(db, Clock.fixed(NOW, ZoneOffset.UTC));
        order.forEach(a -> ingestion.accept(hook(a)));
        return db;
    }

    static Map<String, String> alertState(Db db) {
        var m = new TreeMap<String, String>();
        db.alerts.values().forEach(a -> m.put(a.id(), a.status() + "|" + a.startsAt() + "|" + a.endsAt() + "|" + a.createdAt() + "|" + a.lastReceivedAt() + "|" + a.name() + "|" + a.labels()));
        return m;
    }

    static Map<String, String> eventState(Db db) {
        var m = new TreeMap<String, String>();
        db.events.values().forEach(e -> m.put(e.id(), e.status() + "|" + e.startsAt() + "|" + e.endsAt() + "|" + e.firstReceivedAt() + "|" + e.lastReceivedAt() + "|" + e.annotations()));
        return m;
    }

    static Map<String, Long> deliveries(Db db) {
        var m = new TreeMap<String, Long>();
        db.events.values().forEach(e -> m.put(e.id(), e.deliveries()));
        return m;
    }

    /** Concrete task ids on contexts, alerts and groups. */
    static Set<String> links(Db db) {
        var s = new TreeSet<String>();
        db.contexts.forEach((task, events) -> events.forEach(e -> s.add("ctx " + task + " " + e)));
        db.alerts.values().forEach(a -> s.add("alert " + a.id() + " " + a.taskId()));
        db.groups.values().forEach(g -> s.add("group " + g.id() + " " + g.taskId()));
        return s;
    }

    /** Task identity independent of the random UUIDs: which events share a task. */
    static List<String> taskShape(Db db) {
        return db.contexts.values().stream().map(events -> String.join(",", new TreeSet<>(events))).sorted().toList();
    }

    static <T> List<List<T>> permutations(List<T> items) {
        var out = new ArrayList<List<T>>();
        permute(new ArrayList<>(items), 0, out);
        return out;
    }

    private static <T> void permute(List<T> items, int k, List<List<T>> out) {
        if (k == items.size()) {
            out.add(new ArrayList<>(items));
            return;
        }
        for (int i = k; i < items.size(); i++) {
            Collections.swap(items, k, i);
            permute(items, k + 1, out);
            Collections.swap(items, k, i);
        }
    }

    @Test
    void repeatingTheSameDeliveriesOnlyAddsToTheDeliveryCount() {
        var db = new Db();
        var ingestion = service(db, Clock.fixed(NOW, ZoneOffset.UTC));
        var sequence = List.of(A_FIRING, A_RESOLVED, B_FIRING, C_RESOLVED);
        sequence.forEach(a -> ingestion.accept(hook(a)));
        var alerts = alertState(db);
        var events = eventState(db);
        var links = links(db);
        var once = deliveries(db);
        assertThat(once.values()).containsOnly(1L);
        for (int round = 2; round <= 3; round++) {
            sequence.forEach(a -> ingestion.accept(hook(a)));
            assertThat(alertState(db)).isEqualTo(alerts);
            assertThat(eventState(db)).isEqualTo(events);
            assertThat(links(db)).as("repeats never change a task link").isEqualTo(links);
            var expected = new TreeMap<String, Long>();
            once.forEach((k, v) -> expected.put(k, v * 3));
            if (round == 2) expected.replaceAll((k, v) -> v / 3 * 2);
            assertThat(deliveries(db)).as("deliveries equal the deliveries actually received").isEqualTo(expected);
        }
    }

    @Test
    void everyArrivalOrderEndsInTheSameArchivedState() {
        var all = List.of(A_FIRING, A_RESOLVED, A_REOPEN, B_FIRING, C_RESOLVED);
        Map<String, String> alerts = null, events = null;
        for (var order : permutations(all)) {
            var db = single(order);
            assertThat(db.alerts.values()).extracting(AlertRows.Archive::status).containsExactlyInAnyOrder("FIRING", "FIRING", "RESOLVED");
            assertThat(deliveries(db).values()).containsOnly(1L);
            // Task links are not compared here: whether the firing of a (T0) arrived before its resolution decides
            // if a task is opened (ADR 0010). Only the invariants that hold for every order are checked.
            db.contexts.forEach((task, linked) -> {
                assertThat(linked).hasSizeLessThanOrEqualTo(8);
                assertThat(linked).allMatch(e -> db.events.get(e).status().equals("FIRING"));
            });
            if (alerts == null) {
                alerts = alertState(db);
                events = eventState(db);
            } else {
                assertThat(alertState(db)).as("order %s", order).isEqualTo(alerts);
                assertThat(eventState(db)).as("order %s", order).isEqualTo(events);
            }
        }
    }

    @Test
    void duplicateDeliveriesCountTheSameInEveryArrivalOrder() {
        var all = List.of(A_FIRING, A_FIRING, A_RESOLVED, B_FIRING);
        Map<String, String> alerts = null, events = null;
        for (var order : permutations(all)) {
            var db = single(order);
            var delivered = deliveries(db);
            assertThat(delivered.values()).containsExactlyInAnyOrder(2L, 1L, 1L);
            if (alerts == null) {
                alerts = alertState(db);
                events = eventState(db);
            } else {
                assertThat(alertState(db)).isEqualTo(alerts);
                assertThat(eventState(db)).isEqualTo(events);
            }
        }
    }

    @Test
    void independentFiringsKeepTheSameTaskLinksInEveryArrivalOrder() {
        List<String> shape = null;
        Map<String, String> alerts = null;
        for (var order : permutations(List.of(B_FIRING, D_FIRING, E_FIRING))) {
            var db = single(order);
            assertThat(db.tasks).isEqualTo(3);
            assertThat(taskShape(db)).hasSize(3);
            if (shape == null) {
                shape = taskShape(db);
                alerts = alertState(db);
            } else {
                assertThat(taskShape(db)).isEqualTo(shape);
                assertThat(alertState(db)).isEqualTo(alerts);
            }
        }
    }

    @Test
    void splitAndMergedBatchesArchiveTheSameState() {
        var all = List.of(A_FIRING, A_FIRING, A_RESOLVED, A_REOPEN, B_FIRING, C_RESOLVED);
        var split = single(all);

        var merged = new Db();
        service(merged, Clock.fixed(NOW, ZoneOffset.UTC)).accept(hook(all));

        var halves = new Db();
        var ingestion = service(halves, Clock.fixed(NOW, ZoneOffset.UTC));
        ingestion.accept(hook(all.subList(0, 3)));
        ingestion.accept(hook(all.subList(3, 6)));

        // Task ids are deliberately not compared: a firing and a resolved in one request is archived only, while
        // a firing arriving alone first opens a task and later events cannot join it (ADR 0010).
        for (var db : List.of(merged, halves)) {
            assertThat(alertState(db)).isEqualTo(alertState(split));
            assertThat(eventState(db)).isEqualTo(eventState(split));
            assertThat(deliveries(db)).isEqualTo(deliveries(split));
            assertThat(db.groups.keySet()).isEqualTo(split.groups.keySet());
        }
        assertThat(deliveries(split).values()).containsExactlyInAnyOrder(2L, 1L, 1L, 1L, 1L);
    }

    @Test
    void receiveTimesFollowTheDeliveriesInEveryArrivalOrder() {
        var all = List.of(delivery(A_FIRING), delivery(A_RESOLVED), delivery(B_FIRING), delivery(A_FIRING));
        for (var order : permutations(all)) {
            var db = new Db();
            var clock = new Ticking();
            var ingestion = service(db, clock);
            var first = new HashMap<String, Integer>();
            var last = new HashMap<String, Integer>();
            var count = new HashMap<String, Integer>();
            for (int i = 0; i < order.size(); i++) {
                clock.now = NOW.plusSeconds(i);
                ingestion.accept(order.get(i).hook());
                var key = order.get(i).eventKey();
                first.putIfAbsent(key, i);
                last.put(key, i);
                count.merge(key, 1, Integer::sum);
            }
            var created = new HashMap<String, Integer>();
            var seen = new HashMap<String, Integer>();
            first.forEach((key, index) -> {
                var event = db.events.get(key);
                assertThat(event.firstReceivedAt()).isEqualTo(NOW.plusSeconds(index));
                assertThat(event.lastReceivedAt()).isEqualTo(NOW.plusSeconds(last.get(key)));
                assertThat(event.deliveries()).isEqualTo((long) count.get(key));
                created.merge(event.alertId(), index, Math::min);
                seen.merge(event.alertId(), index, Math::max);
            });
            // An alert is touched only by deliveries that bring a new event.
            created.forEach((alertId, index) -> {
                assertThat(db.alerts.get(alertId).createdAt()).isEqualTo(NOW.plusSeconds(index));
                assertThat(db.alerts.get(alertId).lastReceivedAt()).isEqualTo(NOW.plusSeconds(seen.get(alertId)));
            });
        }
    }
}
