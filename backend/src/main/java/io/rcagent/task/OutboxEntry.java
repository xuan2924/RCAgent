package io.rcagent.task;

import java.util.UUID;

public record OutboxEntry(UUID id, UUID taskId) {}
