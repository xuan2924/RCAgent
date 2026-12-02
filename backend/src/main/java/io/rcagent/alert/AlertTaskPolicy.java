package io.rcagent.alert;

/** A notice may contribute only to a newly created task in its own intake transaction. */
public final class AlertTaskPolicy {
    public enum Action { CREATE, DUPLICATE, ARCHIVE_ONLY, ANNOTATIONS_ONLY, NO_SERVICE, QUEUE_FULL, TASK_CREATE_FAILED }
    public Action decide(String service, AlertLifecycle.Decision lifecycle, boolean novel, boolean sameOccurrence) {
        if (!novel) return Action.DUPLICATE;
        if (!lifecycle.eligibleFiring()) return Action.ARCHIVE_ONLY;
        if (service == null) return Action.NO_SERVICE;
        return sameOccurrence ? Action.ANNOTATIONS_ONLY : Action.CREATE;
    }
}
