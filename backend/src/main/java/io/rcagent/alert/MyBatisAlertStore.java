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
        if (!Boolean.TRUE.equals(mapper.lockGuard()))
            throw new DataIntegrityViolationException("Alert guard row is missing");
        var alertIds =
                batch.notices().stream()
                        .map(AlertNormalizer.Notice::alertId)
                        .collect(Collectors.toSet());
        var groupIds =
                batch.notices().stream()
                        .map(notice -> notice.scope().id())
                        .collect(Collectors.toSet());
        var eventIds =
                batch.notices().stream()
                        .map(AlertNormalizer.Notice::key)
                        .collect(Collectors.toSet());
        var alerts = mapper.archives(alertIds);
        var groups = mapper.groups(groupIds);
        var known = mapper.knownEvents(eventIds);
        return new AlertPlan.Snapshot(alerts, groups, known);
    }

    public void persist(AlertPlan plan) {
        tasks.insertMany(plan.tasks());
        if (!plan.groups().isEmpty()) check(mapper.upsertGroups(plan.groups()), plan.groups().size());
        if (!plan.alerts().isEmpty()) check(mapper.upsertAlerts(plan.alerts()), plan.alerts().size());
        check(mapper.upsertEvents(plan.events()), plan.events().size());
        if (!plan.contexts().isEmpty()) check(mapper.appendContexts(plan.contexts()), plan.contexts().size());
    }

    private static void check(int actual, int expected) {
        if (actual != expected)
            throw new DataIntegrityViolationException("Alert batch row count mismatch");
    }
}
