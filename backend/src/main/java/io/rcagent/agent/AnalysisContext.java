package io.rcagent.agent;

import io.rcagent.agent.tools.ToolDefinitions;
import java.util.Set;

/** Per-run permissions and context; evidence and budget belong to the current lease attempt. */
public record AnalysisContext(RunEvidence evidence, RunBudget budget, Set<String> allowedTools) {
    public AnalysisContext {
        allowedTools = Set.copyOf(allowedTools);
        if (evidence == null || budget == null || !ToolDefinitions.rootNames().containsAll(allowedTools))
            throw new IllegalArgumentException("Invalid analysis context");
    }
}
