package io.rcagent.task;

import java.util.UUID;

/** Published inside the enqueue transaction; listeners wake workers only after it commits. */
public record TaskQueued(UUID taskId) {}
