package io.rcagent.knowledge;

import java.util.List;

/** Stable retrieval boundary: knowledge matches are references, not observed facts or causal confidence. */
public interface KnowledgeSearch {
    /** One heading-scoped retrieval unit; the entry is its owning edited document. */
    record Chunk(java.util.UUID id, int index, String headingPath, String content, int charCount) {}
    record Match(KnowledgeEntry entry, Chunk chunk, Double score, String scoreMeaning) {
        public Match(KnowledgeEntry entry, Double score, String scoreMeaning) {
            this(entry, null, score, scoreMeaning);
        }
    }
    record Result(String mode, String query, List<Match> matches, boolean hasMore,
                  String indexCoverage, String degradedReason) {
        public Result(String mode, String query, List<Match> matches, boolean hasMore) {
            this(mode, query, matches, hasMore, "PARTIAL", null);
        }
    }
    Result search(String query, int limit);
}
