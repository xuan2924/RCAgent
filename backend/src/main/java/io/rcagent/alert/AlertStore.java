package io.rcagent.alert;

/** Both operations must run in the same surrounding transaction. */
public interface AlertStore {
    AlertPlan.Snapshot lockSnapshot(AlertNormalizer.Batch batch);

    void persist(AlertPlan plan);
}
