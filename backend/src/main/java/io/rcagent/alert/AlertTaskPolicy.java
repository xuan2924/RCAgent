package io.rcagent.alert;

/**
 * Decides per notice whether it is eligible for diagnosis work. An eligible notice ({@link Action#CREATE}) gets a new
 * task, unless the task transaction finds an open task of its group created inside the cooldown; then it only gains a
 * context link to that task ({@link Action#LINK_EXISTING}). Duplicates, old cycles, resolutions, annotation-only
 * changes and notices without a service are archived only.
 */
public final class AlertTaskPolicy {
    public enum Action { CREATE, DUPLICATE, ARCHIVE_ONLY, ANNOTATIONS_ONLY, NO_SERVICE, QUEUE_FULL, TASK_CREATE_FAILED, LINK_EXISTING }
    public Action decide(String service, AlertLifecycle.Decision lifecycle, boolean novel, boolean sameOccurrence) {
        if (!novel) return Action.DUPLICATE;
        if (!lifecycle.eligibleFiring()) return Action.ARCHIVE_ONLY;
        if (service == null) return Action.NO_SERVICE;
        return sameOccurrence ? Action.ANNOTATIONS_ONLY : Action.CREATE;
    }
}
