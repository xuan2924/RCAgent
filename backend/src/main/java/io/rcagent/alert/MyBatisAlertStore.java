package io.rcagent.alert;

import io.rcagent.task.MyBatisTaskStore;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class MyBatisAlertStore implements AlertStore {
    private final AlertMapper mapper;
    private final MyBatisTaskStore tasks;

    public MyBatisAlertStore(AlertMapper mapper, MyBatisTaskStore tasks) {
        this.mapper = mapper;
        this.tasks = tasks;
    }

    /**
     * Archive transaction: reserves the batch's group rows, then locks groups and existing alerts, each in ascending id
     * order (the same order the upserts use), so concurrent batches of one group plan from the same committed state.
     */
    public AlertPlan.Snapshot lockSnapshot(AlertNormalizer.Batch batch) {
        mapper.lockTimeout();
        var reserved = new TreeMap<String, AlertRows.Group>();
        for (var n : batch.notices()) {
            var s = n.scope();
            reserved.putIfAbsent(s.id(), new AlertRows.Group(s.id(), s.source(), s.service(), s.labels(), null, null));
        }
        var alertIds = batch.notices().stream().map(AlertNormalizer.Notice::alertId).collect(Collectors.toCollection(TreeSet::new));
        var eventIds = batch.notices().stream().map(AlertNormalizer.Notice::key).collect(Collectors.toCollection(TreeSet::new));
        mapper.reserveGroups(new ArrayList<>(reserved.values()));
        var groups = mapper.groups(new TreeSet<>(reserved.keySet()));
        var alerts = mapper.archives(alertIds);
        return new AlertPlan.Snapshot(alerts, groups, mapper.knownEvents(eventIds));
    }

    public AlertPlan.Targets lockTaskTargets(AlertPlan plan) {
        tasks.lockAdmission();
        var groupIds = plan.groups().stream().map(AlertRows.Group::id).collect(Collectors.toCollection(TreeSet::new));
        if (groupIds.isEmpty()) return new AlertPlan.Targets(List.of(), List.of());
        var groups = mapper.groups(groupIds);
        var taskIds = groups.stream().map(AlertRows.Group::taskId).filter(Objects::nonNull).collect(Collectors.toCollection(TreeSet::new));
        return new AlertPlan.Targets(groups, tasks.lockMany(taskIds));
    }

    /** Rows are upserted in primary-key order so concurrent batches take row locks in one global order. */
    public void archive(AlertPlan plan) {
        var groups = new ArrayList<>(plan.groups());
        groups.sort(Comparator.comparing(AlertRows.Group::id));
        var alerts = new ArrayList<>(plan.alerts());
        alerts.sort(Comparator.comparing(AlertRows.Archive::id));
        var events = new ArrayList<>(plan.events());
        events.sort(Comparator.comparing(AlertRows.Event::id));
        if (!groups.isEmpty()) check(mapper.upsertGroups(groups), groups.size());
        if (!alerts.isEmpty()) check(mapper.upsertAlerts(alerts), alerts.size());
        if (!events.isEmpty()) check(mapper.upsertEvents(events), events.size());
    }

    public void createTasks(AlertPlan plan) {
        var taskRows = new ArrayList<>(plan.tasks());
        taskRows.sort(Comparator.comparing(t -> t.task().id()));
        tasks.insertMany(taskRows);
        var groups = new ArrayList<>(plan.groups());
        groups.sort(Comparator.comparing(AlertRows.Group::id));
        var alerts = new ArrayList<>(plan.alerts());
        alerts.sort(Comparator.comparing(AlertRows.Archive::id));
        if (!groups.isEmpty()) check(mapper.upsertGroups(groups), groups.size());
        if (!alerts.isEmpty()) check(mapper.upsertAlerts(alerts), alerts.size());
        var contexts = new ArrayList<>(plan.contexts());
        contexts.sort(Comparator.comparing(AlertRows.Context::taskId).thenComparing(AlertRows.Context::eventId));
        if (!contexts.isEmpty()) check(mapper.appendContexts(contexts), contexts.size());
    }

    public void recordNoTask(Collection<String> eventIds, AlertTaskPolicy.Action reason) {
        if (eventIds.isEmpty()) return;
        mapper.markNoTask(new TreeSet<>(eventIds), reason.name());
    }

    private static void check(int actual, int expected) {
        if (actual != expected) throw new DataIntegrityViolationException("Alert batch row count mismatch");
    }
}
