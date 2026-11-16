package io.rcagent.knowledge;

import java.time.Instant;
import java.util.UUID;

public record KnowledgeEntry(UUID id, String title, String content, String source, long version,
                             UUID reportTask, UUID reportRun, String createdBy, String updatedBy,
                             Instant createdAt, Instant updatedAt) {}
