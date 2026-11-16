package io.rcagent.agent;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;
import java.util.*;
import java.util.stream.Collectors;
import static io.rcagent.agent.ToolDefinitions.Handler.*;
import static io.rcagent.agent.ToolDefinitions.EvidenceKind.*;
import static io.rcagent.agent.ToolPolicy.Decision.*;

/** Closed catalog of implemented tools, not a discovery or plugin mechanism. */
final class ToolDefinitions {
    enum Handler { LOGS, OBSERVATIONS, KNOWLEDGE, WORKSPACE, READ_EVIDENCE, DELEGATION }
    enum EvidenceKind { OBSERVATION, REFERENCE, MATERIAL, SUMMARY, NONE }
    record Definition(ToolSpecification specification, Handler handler, boolean roleConfigurable,
                      ToolPolicy.Decision defaultPolicy, boolean requiresConfirmation, EvidenceKind evidenceKind, String source, boolean checkpoint) {
        String name() { return specification.name(); }
    }
    private ToolDefinitions() {}
    private static final List<Definition> DEFINITIONS = List.of(
            tool("workspace", WORKSPACE, true, DENY, true, MATERIAL, "WORKSPACE", false, "隔离材料与脚本分析。kind=READ/WRITE/LIST/SHELL，path为materials或artifacts相对路径。WRITE/SHELL的input为文本或命令，seconds可选1至30。始终按完整参数人工确认；默认禁用、离线。仅SHELL可选networkTarget，必须为部署白名单内精确小写域名:443，审批后只经限目标CONNECT代理；不允许宿主机/SSH。生成脚本不代表获准执行。",
                JsonObjectSchema.builder().addEnumProperty("kind", List.of("READ", "WRITE", "LIST", "SHELL")).addStringProperty("path")
                    .addStringProperty("input").addIntegerProperty("seconds").addStringProperty("networkTarget").required("kind", "path").additionalProperties(false).build()),
            tool("query_logs", LOGS, true, AUTO, false, OBSERVATION, "CLICKHOUSE_LOGS", true, "查询任务服务日志；keyword可选，offset分页。保留就绪与覆盖信息。",
                JsonObjectSchema.builder().addStringProperty("keyword").addIntegerProperty("offset").additionalProperties(false).build()),
            tool("query_metrics", OBSERVATIONS, true, AUTO, false, OBSERVATION, "CLICKHOUSE_QUERY_METRICS", true, "查询任务服务指标。必须明确指标name和kind（GAUGE或COUNTER）。返回RAW样本，不把计数器值当作速率。",
                JsonObjectSchema.builder().addStringProperty("name").addStringProperty("kind").required("name", "kind").additionalProperties(false).build()),
            tool("search_traces", OBSERVATIONS, true, AUTO, false, OBSERVATION, "CLICKHOUSE_SEARCH_TRACES", true, "在任务服务与窗口内发现Trace；keyword可选。Trace可能采样，返回不等于完整。",
                JsonObjectSchema.builder().addStringProperty("keyword").additionalProperties(false).build()),
            tool("get_trace", OBSERVATIONS, true, AUTO, false, OBSERVATION, "CLICKHOUSE_GET_TRACE", true, "重建指定traceId的已观测链路，必须包含本任务服务。保留缺失span与歧义；可查看上下游服务。",
                JsonObjectSchema.builder().addStringProperty("traceId").required("traceId").additionalProperties(false).build()),
            tool("query_topology", OBSERVATIONS, true, AUTO, false, OBSERVATION, "CLICKHOUSE_QUERY_TOPOLOGY", true, "基于本任务服务的已观测Trace查询依赖拓扑；并非完整环境清单或真实请求总量。",
                JsonObjectSchema.builder().additionalProperties(false).build()),
            tool("search_knowledge", KNOWLEDGE, true, AUTO, false, REFERENCE, "KNOWLEDGE", false, "检索知识参考；query是字面关键词，limit可选1至5默认3。返回来源、版本、匹配模式和受限内容；知识不是当前任务观测，空库正常。",
                JsonObjectSchema.builder().addStringProperty("query").addIntegerProperty("limit").required("query").additionalProperties(false).build()),
            tool("read_evidence", READ_EVIDENCE, false, AUTO, false, NONE, null, false, "读取本运行的原始证据；省略evidenceId则刷新共享索引。不能读取其他任务或运行。",
                JsonObjectSchema.builder().addStringProperty("evidenceId").additionalProperties(false).build()),
            tool("delegate_roles", DELEGATION, false, AUTO, false, SUMMARY, "ROLE_SUMMARIES", false, "按需委派1至3个预定义角色并行分析；每角色本运行至多一次，子角色不能再委派。返回部分成功/失败及原始证据引用。",
                JsonObjectSchema.builder().addProperty("requests", JsonArraySchema.builder().items(
                    JsonObjectSchema.builder().addEnumProperty("role", List.of("LOGS", "METRICS", "TRACES"))
                        .addStringProperty("goal").required("role", "goal").additionalProperties(false).build()).build())
                    .required("requests").additionalProperties(false).build())
    );
    private static Definition tool(String name, Handler handler, boolean roleConfigurable,
            ToolPolicy.Decision policy, boolean requiresConfirmation, EvidenceKind kind, String source, boolean checkpoint,
            String description, JsonObjectSchema schema) {
        return new Definition(ToolSpecification.builder().name(name).description(description).parameters(schema).build(),
            handler, roleConfigurable, policy, requiresConfirmation, kind, source, checkpoint);
    }
    static List<Definition> definitions() { return DEFINITIONS; }
    static Definition require(String name) {
        return DEFINITIONS.stream().filter(tool -> tool.name().equals(name)).findFirst().orElseThrow(() ->
            new BusinessException("AGENT_TOOL_DENIED", "工具未注册", HttpStatus.FORBIDDEN));
    }
    static Set<String> rootNames() { return DEFINITIONS.stream().map(Definition::name).collect(Collectors.toUnmodifiableSet()); }
    static Set<String> roleConfigurableNames() {
        return DEFINITIONS.stream().filter(Definition::roleConfigurable).map(Definition::name).collect(Collectors.toUnmodifiableSet());
    }
    static List<ToolSpecification> all() { return DEFINITIONS.stream().map(Definition::specification).toList(); }
    static List<ToolSpecification> allowed(Set<String> names) {
        return all().stream().filter(spec -> names.contains(spec.name())).toList();
    }
    static boolean observationSource(String source) {
        return DEFINITIONS.stream().anyMatch(tool -> tool.evidenceKind() == OBSERVATION && Objects.equals(tool.source(), source));
    }
    static boolean checkpointSource(String source) {
        return DEFINITIONS.stream().anyMatch(tool -> tool.checkpoint() && Objects.equals(tool.source(), source));
    }
    static boolean checkpoint(String name, DiagnosticTools.Result result) {
        var tool = require(name);
        return tool.checkpoint() && Objects.equals(tool.source(), result.source());
    }
}
