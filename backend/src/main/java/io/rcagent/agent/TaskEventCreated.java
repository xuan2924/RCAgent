package io.rcagent.agent;

import java.util.UUID;

/** Wake-up only. PostgreSQL remains the event source and cursor authority. */
public record TaskEventCreated(UUID taskId) {}
