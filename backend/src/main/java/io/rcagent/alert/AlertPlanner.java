package io.rcagent.alert;

import io.rcagent.task.TaskStatus;
import io.rcagent.task.TaskView;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Pure plan over a transaction-locked snapshot; no network or persistence side effects. */
public final class AlertPlanner {
    private final AlertTaskPolicy policy;
    private final Duration window;
    private final Supplier<UUID> ids;

    public AlertPlanner(AlertTaskPolicy policy, Duration window, Supplier<UUID> ids) {
        if (window == null
                || window.compareTo(Duration.ofMinutes(1)) < 0
                || window.compareTo(Duration.ofDays(1)) > 0)
            throw new IllegalArgumentException("Alert diagnosis window must be 1 minute–24 hours");
        this.policy = policy;
        this.window = window;
        this.ids = ids;
    }

    public AlertPlan plan(
            AlertNormalizer.Batch batch, AlertPlan.Snapshot snapshot, Instant receivedAt) {
        var alerts =
                snapshot.alerts().stream()
                        .collect(Collectors.toMap(AlertRows.Archive::id, value -> value));
        var groups =
                snapshot.groups().stream()
                        .collect(Collectors.toMap(AlertRows.Group::id, value -> value));
        var tasks =
                snapshot.tasks().stream().collect(Collectors.toMap(TaskView::id, value -> value));
        var touchedAlerts = new TreeSet<String>();
        var touchedGroups = new TreeSet<String>();
        // Fold the whole batch first, so an included resolution dominates even if firing was listed
        // first.
        for (var notice : batch.notices()) {
            var old = alerts.get(notice.alertId());
            var current =
                    AlertLifecycle.advance(
                                    old == null ? null : old.occurrence(), notice.occurrence())
                            .current();
            alerts.put(
                    notice.alertId(),
                    new AlertRows.Archive(
                            notice.alertId(),
                            notice.scope().source(),
                            notice.scope().service(),
                            notice.name(),
                            notice.labels(),
                            current.status().name(),
                            current.startsAt(),
                            current.endsAt(),
                            old == null ? null : old.taskId(),
                            old == null ? receivedAt : old.createdAt(),
                            old == null ? receivedAt : later(old.lastReceivedAt(), receivedAt)));
            touchedAlerts.add(notice.alertId());
            touchedGroups.add(notice.scope().id());
            groups.putIfAbsent(
                    notice.scope().id(),
                    new AlertRows.Group(
                            notice.scope().id(),
                            notice.scope().source(),
                            notice.scope().service(),
                            notice.scope().labels(),
                            null,
                            null));
        }
        var created = new ArrayList<TaskView>();
        var events = new ArrayList<AlertRows.Event>();
        var contexts = new ArrayList<AlertRows.Context>();
        var items = new ArrayList<AlertPlan.Item>();
        int duplicates = batch.duplicatesInRequest();
        for (var notice : batch.notices()) {
            var archive = alerts.get(notice.alertId());
            var group = groups.get(notice.scope().id());
            var lifecycle = AlertLifecycle.advance(archive.occurrence(), notice.occurrence());
            boolean novel = !snapshot.knownEvents().contains(notice.key());
            if (!novel) duplicates++;
            TaskView candidate = tasks.get(archive.taskId());
            if (candidate == null || !AlertTaskPolicy.open(candidate.status()))
                candidate = tasks.get(group.taskId());
            var action =
                    policy.decide(
                            notice.scope().service(),
                            lifecycle,
                            novel,
                            candidate,
                            group.lastTaskCreatedAt(),
                            receivedAt);
            TaskView linked = null;
            if (action == AlertTaskPolicy.Action.CREATE) {
                String symptom =
                        "Alertmanager firing: "
                                + (notice.name() == null ? "未命名告警" : notice.name())
                                + "；详见关联告警上下文";
                linked =
                        new TaskView(
                                ids.get(),
                                symptom,
                                notice.scope().service(),
                                receivedAt.minus(window),
                                receivedAt,
                                TaskStatus.QUEUED.name(),
                                "system:alertmanager:" + notice.scope().source(),
                                receivedAt,
                                null);
                created.add(linked);
                tasks.put(linked.id(), linked);
            } else if (action == AlertTaskPolicy.Action.LINK_EXISTING) linked = candidate;
            if (linked != null) {
                contexts.add(
                        new AlertRows.Context(
                                linked.id(),
                                notice.key(),
                                lifecycle.disposition().name(),
                                receivedAt));
                archive =
                        new AlertRows.Archive(
                                archive.id(),
                                archive.source(),
                                archive.service(),
                                archive.name(),
                                archive.labels(),
                                archive.status(),
                                archive.startsAt(),
                                archive.endsAt(),
                                linked.id(),
                                archive.createdAt(),
                                archive.lastReceivedAt());
                alerts.put(archive.id(), archive);
                groups.put(
                        group.id(),
                        new AlertRows.Group(
                                group.id(),
                                group.source(),
                                group.service(),
                                group.labels(),
                                linked.id(),
                                later(group.lastTaskCreatedAt(), linked.createdAt())));
            }
            var occurrence = notice.occurrence();
            var delivery = notice.delivery();
            events.add(
                    new AlertRows.Event(
                            notice.key(),
                            notice.alertId(),
                            notice.scope().id(),
                            occurrence.status().name(),
                            occurrence.startsAt(),
                            occurrence.endsAt(),
                            notice.annotations(),
                            delivery.groupKey(),
                            delivery.receiver(),
                            receivedAt,
                            receivedAt,
                            1,
                            delivery.truncatedAlerts()));
            items.add(
                    new AlertPlan.Item(
                            notice.key(),
                            notice.alertId(),
                            notice.scope().id(),
                            action,
                            lifecycle.disposition(),
                            archive.taskId()));
        }
        var receipt =
                new AlertPlan.Receipt(
                        "POSTGRES_COMMITTED",
                        batch.notices().size() + batch.duplicatesInRequest(),
                        duplicates,
                        created.size(),
                        items);
        return new AlertPlan(
                touchedAlerts.stream().map(alerts::get).toList(),
                touchedGroups.stream().map(groups::get).toList(),
                events,
                contexts,
                created,
                receipt);
    }

    private static Instant later(Instant first, Instant second) {
        return first == null || second.isAfter(first) ? second : first;
    }
}
