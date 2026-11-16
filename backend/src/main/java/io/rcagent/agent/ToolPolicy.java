package io.rcagent.agent;

import java.util.*;

public record ToolPolicy(Map<String, Decision> tools, int approvalSeconds) {
    public enum Decision { AUTO, CONFIRM, DENY }
    public ToolPolicy {
        if (tools == null || !ToolDefinitions.rootNames().containsAll(tools.keySet()) || approvalSeconds < 5 || approvalSeconds > 600)
            throw new IllegalArgumentException("Invalid tool policy");
        var normalized = new TreeMap<String, Decision>();
        ToolDefinitions.rootNames().forEach(name -> normalized.put(name, Decision.DENY));
        normalized.putAll(tools);
        ToolDefinitions.definitions().stream().filter(ToolDefinitions.Definition::requiresConfirmation).forEach(tool -> {
            if (normalized.get(tool.name()) == Decision.AUTO) normalized.put(tool.name(), Decision.CONFIRM);
        });
        tools = Map.copyOf(normalized);
    }
    public Decision decision(String name) { return tools.getOrDefault(name, Decision.DENY); }
    public static ToolPolicy defaults() {
        Map<String, Decision> tools = new TreeMap<>();
        ToolDefinitions.definitions().forEach(tool -> tools.put(tool.name(), tool.defaultPolicy()));
        return new ToolPolicy(tools, 120);
    }
}
