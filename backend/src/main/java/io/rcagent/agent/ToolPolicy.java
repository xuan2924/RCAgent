package io.rcagent.agent;

import java.util.*;

public record ToolPolicy(Map<String, Decision> tools, int approvalSeconds) {
    public enum Decision { AUTO, CONFIRM, DENY }
    public ToolPolicy {
        if (tools == null || !DiagnosticToolSpecifications.rootNames().containsAll(tools.keySet()) || approvalSeconds < 5 || approvalSeconds > 600)
            throw new IllegalArgumentException("Invalid tool policy");
        var normalized = new TreeMap<String, Decision>();
        DiagnosticToolSpecifications.rootNames().forEach(name -> normalized.put(name, Decision.DENY));
        normalized.putAll(tools);
        if(normalized.get("workspace")==Decision.AUTO) normalized.put("workspace",Decision.CONFIRM);
        tools = Map.copyOf(normalized);
    }
    public Decision decision(String name) { return tools.getOrDefault(name, Decision.DENY); }
    public static ToolPolicy defaults() {
        Map<String, Decision> tools = new TreeMap<>();
        Set.of("query_logs", "query_metrics", "search_traces", "get_trace", "query_topology", "read_evidence", "delegate_roles", "search_knowledge")
            .forEach(name -> tools.put(name, Decision.AUTO));
        return new ToolPolicy(tools, 120);
    }
}
