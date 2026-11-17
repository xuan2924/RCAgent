package io.rcagent.task;

import java.util.UUID;

/**
 * Identity of one diagnostic attempt. At the scheduling boundary runId is the lease fencing token:
 * a stale worker cannot publish after losing its lease.
 */
public record RunIdentity(UUID taskId, UUID runId) {}
