package io.rcagent.agent;

import java.util.Set;

/** Per-role permissions/context; evidence and overall budget belong to the parent attempt. */
public record AnalysisContext(
        RunEvidence evidence,
        RunBudget budget,
        Set<String> allowedTools,
        boolean child,
        String goal) {
    public AnalysisContext {
        allowedTools = Set.copyOf(allowedTools);
        if (evidence == null
                || budget == null
                || goal == null
                || goal.length() > 2000
                || !ToolDefinitions.rootNames().containsAll(allowedTools)
                || child && allowedTools.contains("delegate_roles"))
            throw new IllegalArgumentException("Invalid analysis context");
    }
}
