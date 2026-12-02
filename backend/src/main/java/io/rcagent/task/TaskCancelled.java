package io.rcagent.task;

import java.util.UUID;

/** Fast-path cancellation notification. PostgreSQL remains the durable task state. */
public record TaskCancelled(UUID taskId) {}
