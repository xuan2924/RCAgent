package io.rcagent.agent.tools;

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
        // Runtime-internal tools (submit_report) are excluded: the report protocol is not policy.
        var normalized = new TreeMap<String, Decision>();
        ToolDefinitions.configurableNames().forEach(name -> normalized.put(name, Decision.DENY));
        tools.forEach(
                (name, decision) -> {
                    if (normalized.containsKey(name)) normalized.put(name, decision);
                });
        tools = Map.copyOf(normalized);
    }

    public Decision decision(String name) {
        return tools.getOrDefault(name, Decision.DENY);
    }

    public static ToolPolicy defaults() {
        Map<String, Decision> tools = new TreeMap<>();
        var configurable = ToolDefinitions.configurableNames();
        ToolDefinitions.definitions().stream()
                .filter(tool -> configurable.contains(tool.name()))
                .forEach(tool -> tools.put(tool.name(), tool.defaultPolicy()));
        return new ToolPolicy(tools);
    }
}
