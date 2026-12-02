package io.rcagent.alert;

/** Archive and task creation run in two separate transactions; archiving never depends on task quota. */
public interface AlertStore {
    /** Must run inside the archive transaction. */
    AlertPlan.Snapshot lockSnapshot(AlertNormalizer.Batch batch);

    /** Archive transaction: alerts, groups and events only. */
    void archive(AlertPlan plan);

    /** Task transaction, first call: admission lock, then the plan's groups and their tasks, each in ascending id order. */
    AlertPlan.Targets lockTaskTargets(AlertPlan plan);

    /** Task transaction: tasks, links and contexts. May fail with ALERT_QUEUE_FULL without affecting the archive. */
    void createTasks(AlertPlan plan);

    /** Third short transaction: persists why archived events got no task. */
    void recordNoTask(java.util.Collection<String> eventIds, AlertTaskPolicy.Action reason);
}
