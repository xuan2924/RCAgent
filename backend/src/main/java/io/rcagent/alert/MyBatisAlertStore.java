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

    public AlertPlan.Snapshot lockSnapshot(AlertNormalizer.Batch batch) {
        mapper.lockTimeout();
        var alertIds = batch.notices().stream().map(AlertNormalizer.Notice::alertId).collect(Collectors.toCollection(TreeSet::new));
        var groupIds = batch.notices().stream().map(n -> n.scope().id()).collect(Collectors.toCollection(TreeSet::new));
        var eventIds = batch.notices().stream().map(AlertNormalizer.Notice::key).collect(Collectors.toCollection(TreeSet::new));
        return new AlertPlan.Snapshot(mapper.archives(alertIds), mapper.groups(groupIds), mapper.knownEvents(eventIds));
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
