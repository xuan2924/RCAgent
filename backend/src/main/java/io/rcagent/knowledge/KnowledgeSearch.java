package io.rcagent.knowledge;

import java.util.List;

/** Stable retrieval boundary: knowledge matches are references, not observed facts or causal confidence. */
public interface KnowledgeSearch {
    record Match(KnowledgeEntry entry, Double score, String scoreMeaning) {}
    record Result(String mode, String query, List<Match> matches, boolean hasMore,
                  String indexCoverage, String degradedReason) {
        public Result(String mode, String query, List<Match> matches, boolean hasMore) {
            this(mode, query, matches, hasMore, "PARTIAL", null);
        }
    }
    Result search(String query, int limit);
}
