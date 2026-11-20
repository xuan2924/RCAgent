package io.rcagent.agent;

import static io.rcagent.agent.ToolDefinitions.EvidenceKind.*;
import static io.rcagent.agent.ToolDefinitions.Handler.*;
import static io.rcagent.agent.ToolPolicy.Decision.*;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.*;
import java.util.stream.Collectors;

/** Closed catalog of implemented tools, not a discovery or plugin mechanism. */
final class ToolDefinitions {
    enum Handler {
        LOGS,
        OBSERVATIONS,
        KNOWLEDGE,
        WORKSPACE,
        READ_EVIDENCE,
        DELEGATION
    }

    enum EvidenceKind {
        OBSERVATION,
        DISCOVERY,
        REFERENCE,
        MATERIAL,
        SUMMARY,
        NONE
    }

    record Definition(
            ToolSpecification specification,
            Handler handler,
            boolean roleConfigurable,
            ToolPolicy.Decision defaultPolicy,
            EvidenceKind evidenceKind,
            String source,
            boolean checkpoint) {
        String name() {
            return specification.name();
        }
    }

    private ToolDefinitions() {}

    private static final List<Definition> DEFINITIONS =
            List.of(
                    tool(
                            "workspace",
                            WORKSPACE,
                            true,
                            DENY,
                            MATERIAL,
                            "WORKSPACE",
                            false,
                            "隔离材料与脚本分析。kind=READ/WRITE/LIST/SHELL，path为materials或artifacts相对路径。WRITE/SHELL的input为文本或命令，seconds可选1至30。READ/LIST只读无需确认，WRITE/SHELL按策略确认；默认禁用、严格离线，不允许宿主机/SSH。生成脚本不代表获准执行。",
                            JsonObjectSchema.builder()
                                    .addEnumProperty(
                                            "kind", List.of("READ", "WRITE", "LIST", "SHELL"))
                                    .addStringProperty("path")
                                    .addStringProperty("input")
                                    .addIntegerProperty("seconds")
                                    .required("kind", "path")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "query_logs",
                            LOGS,
                            true,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_LOGS",
                            true,
                            "查询任务窗口内日志；service可选，仅允许任务服务或已保存链路/拓扑证据授权的关联服务；keyword可选，offset分页。保留就绪与覆盖信息。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("service")
                                    .addStringProperty("keyword")
                                    .addStringProperty("severity")
                                    .addStringProperty("traceId")
                                    .addStringProperty("instance")
                                    .addStringProperty("start").addStringProperty("end")
                                    .addIntegerProperty("offset")
                                    .additionalProperties(false)
                                    .build()),
                    tool("aggregate_log_patterns", LOGS, true, AUTO, OBSERVATION,
                            "CLICKHOUSE_LOG_PATTERNS", true,
                            "在任务窗口内聚合日志数字归一化模式，返回Top20及代表样例；建议指定severity为ERROR或WARN（全量或INFO级扫描需参数审批）。不是完整日志清单。",
                            JsonObjectSchema.builder().addStringProperty("service")
                                    .addStringProperty("severity").addStringProperty("instance")
                                    .addStringProperty("traceId").addStringProperty("keyword")
                                    .addStringProperty("start").addStringProperty("end")
                                    .additionalProperties(false).build()),
                    tool(
                            "query_metrics",
                            OBSERVATIONS,
                            true,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_QUERY_METRICS",
                            true,
                            "查询任务窗口内指标，service可选且限已保存观测证据授权的服务。必须明确指标name和kind（GAUGE或COUNTER）。可选instance、成对labelKey/labelValue、以及任务窗口内的start/end子时间窗做实例/标签下钻。返回RAW样本，不把计数器值当作速率。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("service")
                                    .addStringProperty("name")
                                    .addStringProperty("kind")
                                    .addStringProperty("instance")
                                    .addStringProperty("labelKey")
                                    .addStringProperty("labelValue")
                                    .addStringProperty("start")
                                    .addStringProperty("end")
                                    .addStringProperty("aggregation")
                                    .addIntegerProperty("bucketSeconds")
                                    .required("name", "kind")
                                    .additionalProperties(false)
                                    .build()),
                    tool("compare_metric_baseline", OBSERVATIONS, true, AUTO, OBSERVATION,
                            "CLICKHOUSE_METRIC_BASELINE", true,
                            "比较当前窗口与紧邻前置等长窗口；GAUGE返回样本均值，COUNTER返回重置感知增量/秒速率（超过1小时窗口需审批）。无数据不是零。",
                            metricAnalysisSchema()),
                    tool("query_histogram_quantiles", OBSERVATIONS, true, AUTO, OBSERVATION,
                            "CLICKHOUSE_HISTOGRAM_QUANTILES", true,
                            "基于.bucket累计桶窗口增量线性插值P50/P95/P99，仅非负桶；+Inf内分位数或不足样本返回null。kind须为COUNTER。",
                            metricAnalysisSchema()),
                    tool(
                            "list_metrics",
                            OBSERVATIONS,
                            true,
                            AUTO,
                            DISCOVERY,
                            "CLICKHOUSE_LIST_METRICS",
                            true,
                            "在任务时间窗口内发现已入库指标名称、类型与单位；仅作元数据发现，不计作异常样本观测。service可选，限任务服务或已保存观测证据授权的关联服务。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("service")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "search_traces",
                            OBSERVATIONS,
                            true,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_SEARCH_TRACES",
                            true,
                            "在任务服务与窗口内发现Trace；keyword可选。Trace可能采样，返回不等于完整。",
                            JsonObjectSchema.builder().addStringProperty("start").addStringProperty("end")
                                    .addStringProperty("keyword")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "get_trace",
                            OBSERVATIONS,
                            true,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_GET_TRACE",
                            true,
                            "重建指定traceId的已观测链路，必须包含本任务服务。保留缺失span与歧义；可查看上下游服务。",
                            JsonObjectSchema.builder().addStringProperty("start").addStringProperty("end")
                                    .addStringProperty("traceId")
                                    .required("traceId")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "query_topology",
                            OBSERVATIONS,
                            true,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_QUERY_TOPOLOGY",
                            true,
                            "基于本任务服务的已观测Trace查询依赖拓扑；并非完整环境清单或真实请求总量。",
                            JsonObjectSchema.builder().addStringProperty("start").addStringProperty("end").additionalProperties(false).build()),
                    tool(
                            "search_knowledge",
                            KNOWLEDGE,
                            true,
                            AUTO,
                            REFERENCE,
                            "KNOWLEDGE",
                            false,
                            "检索知识参考；query用于语义向量与关键词混合检索，向量不可用时降级关键词检索，limit可选1至5默认3。返回来源、版本、匹配模式和受限内容；知识不是当前任务观测，空库正常。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("query")
                                    .addIntegerProperty("limit")
                                    .required("query")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "read_evidence",
                            READ_EVIDENCE,
                            false,
                            AUTO,
                            NONE,
                            null,
                            false,
                            "读取本运行的原始证据；省略evidenceId则刷新共享索引。不能读取其他任务或运行。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("evidenceId")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "delegate_roles",
                            DELEGATION,
                            false,
                            AUTO,
                            SUMMARY,
                            "ROLE_SUMMARIES",
                            false,
                            "按需委派1至3个预定义角色并行分析；每角色本运行至多一次，子角色不能再委派。返回部分成功/失败及原始证据引用。",
                            JsonObjectSchema.builder()
                                    .addProperty(
                                            "requests",
                                            JsonArraySchema.builder()
                                                    .items(
                                                            JsonObjectSchema.builder()
                                                                    .addEnumProperty(
                                                                            "role",
                                                                            List.of(
                                                                                    "LOGS",
                                                                                    "METRICS",
                                                                                    "TRACES"))
                                                                    .addStringProperty("goal")
                                                                    .required("role", "goal")
                                                                    .additionalProperties(false)
                                                                    .build())
                                                    .build())
                                    .required("requests")
                                    .additionalProperties(false)
                                    .build()));

    private static JsonObjectSchema metricAnalysisSchema() {
        return JsonObjectSchema.builder()
                .addStringProperty("service")
                .addStringProperty("name")
                .addStringProperty("kind")
                .addStringProperty("instance")
                .addStringProperty("labelKey")
                .addStringProperty("labelValue")
                .addStringProperty("start")
                .addStringProperty("end")
                .required("name", "kind")
                .additionalProperties(false)
                .build();
    }

    private static Definition tool(
            String name,
            Handler handler,
            boolean roleConfigurable,
            ToolPolicy.Decision policy,
            EvidenceKind kind,
            String source,
            boolean checkpoint,
            String description,
            JsonObjectSchema schema) {
        return new Definition(
                ToolSpecification.builder()
                        .name(name)
                        .description(description)
                        .parameters(schema)
                        .build(),
                handler,
                roleConfigurable,
                policy,
                kind,
                source,
                checkpoint);
    }

    static List<Definition> definitions() {
        return DEFINITIONS;
    }

    static Definition require(String name) {
        return DEFINITIONS.stream()
                .filter(tool -> tool.name().equals(name))
                .findFirst()
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        "AGENT_TOOL_DENIED", "工具未注册", HttpStatus.FORBIDDEN));
    }

    static Set<String> rootNames() {
        return DEFINITIONS.stream().map(Definition::name).collect(Collectors.toUnmodifiableSet());
    }

    static Set<String> effectiveTools(ToolPolicy policy, boolean allowDelegation) {
        return DEFINITIONS.stream().filter(tool -> switch (tool.handler()) {
                    case LOGS, OBSERVATIONS, READ_EVIDENCE -> true;
                    case DELEGATION -> allowDelegation;
                    default -> false;
                }).map(Definition::name).filter(name -> policy.decision(name) != DENY)
                .collect(Collectors.toUnmodifiableSet());
    }

    static Set<String> rootNames(boolean workspaceEnabled) {
        var names = new HashSet<>(rootNames());
        if (!workspaceEnabled) names.remove("workspace");
        return Set.copyOf(names);
    }

    static Set<String> roleConfigurableNames() {
        return DEFINITIONS.stream()
                .filter(Definition::roleConfigurable)
                .map(Definition::name)
                .collect(Collectors.toUnmodifiableSet());
    }

    static List<ToolSpecification> all() {
        return DEFINITIONS.stream().map(Definition::specification).toList();
    }

    static List<ToolSpecification> allowed(Set<String> names) {
        return all().stream().filter(spec -> names.contains(spec.name())).toList();
    }

    static boolean observationSource(String source) {
        return DEFINITIONS.stream()
                .anyMatch(
                        tool ->
                                tool.evidenceKind() == OBSERVATION
                                        && Objects.equals(tool.source(), source));
    }

    static boolean checkpointSource(String source) {
        return DEFINITIONS.stream()
                .anyMatch(tool -> tool.checkpoint() && Objects.equals(tool.source(), source));
    }

    static boolean checkpoint(String name, DiagnosticTools.Result result) {
        var tool = require(name);
        return tool.checkpoint() && Objects.equals(tool.source(), result.source());
    }
}
