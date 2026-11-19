package io.rcagent.agent;

import java.util.*;

public record RoleSettings(String prompt, Set<String> tools, AgentLimits limits) {
    public RoleSettings {
        if (prompt == null
                || prompt.isBlank()
                || prompt.length() > 4000
                || tools == null
                || limits == null
                || !ToolDefinitions.roleConfigurableNames().containsAll(tools))
            throw new IllegalArgumentException("Invalid role settings");
        tools = Set.copyOf(tools);
    }

    public static Map<DiagnosticRole, RoleSettings> defaults() {
        var limits = new AgentLimits(2, 4, 20000, 12000);
        return Map.of(
                DiagnosticRole.LOGS,
                new RoleSettings(
                        "分析日志观测，区分异常现象与候选原因。",
                        Set.of("query_logs", "aggregate_log_patterns"),
                        limits),
                DiagnosticRole.METRICS,
                new RoleSettings(
                        "先发现再按实例/标签下钻指标并分析基线或分位数；不要把计数器绝对值当作速率。",
                        Set.of(
                                "list_metrics",
                                "query_metrics",
                                "compare_metric_baseline",
                                "query_histogram_quantiles"),
                        limits),
                DiagnosticRole.TRACES,
                new RoleSettings(
                        "分析已观测链路和依赖，保留采样、缺失及歧义。",
                        Set.of("search_traces", "get_trace", "query_topology"),
                        limits));
    }

    public AgentLimits within(AgentLimits parent) {
        return new AgentLimits(
                Math.min(limits.rounds(), parent.rounds()),
                Math.min(limits.toolCalls(), parent.toolCalls()),
                Math.min(limits.contextCharacters(), parent.contextCharacters()),
                Math.min(limits.responseCharacters(), parent.responseCharacters()));
    }
}
