package io.rcagent.alert;

import io.rcagent.task.TaskInputSnapshot;

import java.util.*;

public record AlertPlan(
        List<AlertRows.Archive> alerts,
        List<AlertRows.Group> groups,
        List<AlertRows.Event> events,
        List<AlertRows.Context> contexts,
        List<TaskInputSnapshot> tasks,
        Receipt receipt) {
    public AlertPlan {
        alerts = List.copyOf(alerts);
        groups = List.copyOf(groups);
        events = List.copyOf(events);
        contexts = List.copyOf(contexts);
        tasks = List.copyOf(tasks);
    }

    /** Rows safe to commit before any task exists: no task links, no contexts. Existing links are kept by COALESCE upserts. */
    public AlertPlan archivePart() {
        return new AlertPlan(
                alerts.stream()
                        .map(a -> new AlertRows.Archive(a.id(), a.source(), a.service(), a.name(), a.labels(), a.status(),
                                a.startsAt(), a.endsAt(), null, a.createdAt(), a.lastReceivedAt()))
                        .toList(),
                groups.stream()
                        .map(g -> new AlertRows.Group(g.id(), g.source(), g.service(), g.labels(), null, null))
                        .toList(),
                events, List.of(), List.of(), receipt);
    }

    /** Rows written by the second transaction. */
    public AlertPlan taskPart() {
        return new AlertPlan(alerts, groups, List.of(), contexts, tasks, receipt);
    }

    /** Receipt for a plan whose task transaction was refused for quota: archived, no task. */
    public Receipt withQueueFull() {
        return withoutTasks(AlertTaskPolicy.Action.QUEUE_FULL);
    }

    /** Receipt for a plan whose task transaction did not commit: archived, no task, with the reason. */
    public Receipt withoutTasks(AlertTaskPolicy.Action reason) {
        var mapped = receipt.items().stream()
                .map(i -> i.action() == AlertTaskPolicy.Action.CREATE || i.taskId() != null
                        ? new Item(i.eventId(), i.alertId(), i.groupId(), reason, i.disposition(), null)
                        : i)
                .toList();
        return new Receipt(receipt.confirmation(), receipt.received(), receipt.duplicateEvents(), 0, mapped);
    }

    public record Snapshot(
            List<AlertRows.Archive> alerts,
            List<AlertRows.Group> groups,
            Set<String> knownEvents) {
        public Snapshot {
            alerts = List.copyOf(alerts);
            groups = List.copyOf(groups);
            knownEvents = Set.copyOf(knownEvents);
        }
    }

    /** Rows locked by the task transaction: the batch's groups and the tasks they point at, whatever their status. */
    public record Targets(List<AlertRows.Group> groups, List<io.rcagent.task.TaskView> tasks) {
        public Targets {
            groups = List.copyOf(groups);
            tasks = List.copyOf(tasks);
        }
    }

    public record Item(
            String eventId,
            String alertId,
            String groupId,
            AlertTaskPolicy.Action action,
            AlertLifecycle.Disposition disposition,
            UUID taskId) {}

    /** Returned to HTTP callers only after the surrounding transaction commits. */
    public record Receipt(
            String confirmation,
            int received,
            int duplicateEvents,
            int createdTasks,
            List<Item> items) {
        public Receipt {
            items = List.copyOf(items);
        }
    }
}
