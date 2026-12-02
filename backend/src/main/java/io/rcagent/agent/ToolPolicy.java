package io.rcagent.agent;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.*;

/** Per-run tool policy: automatic read-only execution or denial. No waiting state exists. */
public record ToolPolicy(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Decision> tools) {
    public enum Decision {
        AUTO,
        DENY
    }

    public ToolPolicy {
        if (tools == null || !ToolDefinitions.rootNames().containsAll(tools.keySet()))
            throw new IllegalArgumentException("Invalid tool policy");
        var normalized = new TreeMap<String, Decision>();
        ToolDefinitions.rootNames().forEach(name -> normalized.put(name, Decision.DENY));
        normalized.putAll(tools);
        tools = Map.copyOf(normalized);
    }

    public Decision decision(String name) {
        return tools.getOrDefault(name, Decision.DENY);
    }

    public static ToolPolicy defaults() {
        Map<String, Decision> tools = new TreeMap<>();
        ToolDefinitions.definitions().forEach(tool -> tools.put(tool.name(), tool.defaultPolicy()));
        return new ToolPolicy(tools);
    }
}
