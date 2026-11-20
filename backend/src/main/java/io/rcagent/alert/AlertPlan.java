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
