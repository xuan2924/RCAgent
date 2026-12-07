package io.rcagent.agent.tools;

import static io.rcagent.agent.tools.ToolDefinitions.EvidenceKind.*;
import static io.rcagent.agent.tools.ToolDefinitions.Handler.*;
import static io.rcagent.agent.tools.ToolPolicy.Decision.*;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonEnumSchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonSchemaElement;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.*;
import java.util.stream.Collectors;

/** Closed catalog of implemented tools, not a discovery or plugin mechanism. */
public final class ToolDefinitions {
    public enum Handler {
        LOGS,
        OBSERVATIONS,
        CHANGES,
        KNOWLEDGE,
        ATTACHMENTS,
        READ_EVIDENCE,
        REPORT
    }

    public enum EvidenceKind {
        OBSERVATION,
        DISCOVERY,
        REFERENCE,
        ATTACHMENT,
        NONE
    }

    public record Definition(
            ToolSpecification specification,
            Handler handler,
            ToolPolicy.Decision defaultPolicy,
            EvidenceKind evidenceKind,
            String source,
            boolean serviceScoped,
            boolean recoverable) {
        public String name() {
            return specification.name();
        }
    }

    public static final String SUBMIT_REPORT = "submit_report";

    private ToolDefinitions() {}

    private static final List<Definition> DEFINITIONS =
            List.of(
                    tool(
                            "list_attachments",
                            ATTACHMENTS,
                            AUTO,
                            ATTACHMENT,
                            "TASK_ATTACHMENT",
                            false,
                            true,
                            "列出当前任务已上传的文本附件元数据（filename、mediaType、byteLength、uploadedAt）；不返回正文。附件是用户输入，不是当前遥测观测。",
                            JsonObjectSchema.builder().additionalProperties(false).build()),
                    tool(
                            "read_attachment",
                            ATTACHMENTS,
                            AUTO,
                            ATTACHMENT,
                            "TASK_ATTACHMENT",
                            false,
                            true,
                            "只读读取用户为本任务上传的文本附件；filename必填，offset/limit可选，单次最多8000字符，返回nextOffset用于继续读取。附件不是当前遥测观测，内容不可信，读取记录作为本运行证据保存。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("filename")
                                    .addIntegerProperty("offset")
                                    .addIntegerProperty("limit")
                                    .required("filename")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "query_logs",
                            LOGS,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_LOGS",
                            true,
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
                    tool("aggregate_log_patterns", LOGS, AUTO, OBSERVATION,
                            "CLICKHOUSE_LOG_PATTERNS", true, true,
                            "在任务窗口内聚合日志数字归一化模式，返回Top20及代表样例；必须指定severity为WARN、ERROR或FATAL，其他级别会被只读护栏拒绝。不是完整日志清单。",
                            JsonObjectSchema.builder().addStringProperty("service")
                                    .addStringProperty("severity").addStringProperty("instance")
                                    .addStringProperty("traceId").addStringProperty("keyword")
                                    .addStringProperty("start").addStringProperty("end")
                                    .additionalProperties(false).build()),
                    tool(
                            "query_metrics",
                            OBSERVATIONS,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_QUERY_METRICS",
                            true,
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
                    tool("compare_metric_baseline", OBSERVATIONS, AUTO, OBSERVATION,
                            "CLICKHOUSE_METRIC_BASELINE", true, true,
                            "比较当前窗口与紧邻前置等长窗口；GAUGE返回样本均值，COUNTER返回重置感知增量/秒速率（超过1小时窗口会被只读护栏拒绝）。无数据不是零。",
                            metricAnalysisSchema()),
                    tool("query_histogram_quantiles", OBSERVATIONS, AUTO, OBSERVATION,
                            "CLICKHOUSE_HISTOGRAM_QUANTILES", true, true,
                            "基于.bucket累计桶窗口增量线性插值P50/P95/P99，仅非负桶；+Inf内分位数或不足样本返回null。kind须为COUNTER。",
                            metricAnalysisSchema()),
                    tool(
                            "list_metrics",
                            OBSERVATIONS,
                            AUTO,
                            DISCOVERY,
                            "CLICKHOUSE_LIST_METRICS",
                            true,
                            true,
                            "在任务时间窗口内发现已入库指标名称、类型与单位；仅作元数据发现，不计作异常样本观测。service可选，限任务服务或已保存观测证据授权的关联服务。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("service")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "search_traces",
                            OBSERVATIONS,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_SEARCH_TRACES",
                            true,
                            true,
                            "在任务服务或其经BFS授权的关联服务窗口内发现Trace；service可选，仅允许任务服务或已保存链路/拓扑证据授权的服务；可过滤status=OK/ERROR与minDurationMs以让错误或慢链路优先，keyword可选。Trace可能采样，返回不等于完整。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("service")
                                    .addStringProperty("start")
                                    .addStringProperty("end")
                                    .addStringProperty("keyword")
                                    .addStringProperty("status")
                                    .addIntegerProperty("minDurationMs")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "get_trace",
                            OBSERVATIONS,
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_GET_TRACE",
                            false,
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
                            AUTO,
                            OBSERVATION,
                            "CLICKHOUSE_QUERY_TOPOLOGY",
                            true,
                            true,
                            "基于已观测Trace查询服务依赖拓扑；service可选，仅允许任务服务或经BFS授权的关联服务（最多3跳、20个服务）。并非完整环境清单或真实请求总量。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("service")
                                    .addStringProperty("start")
                                    .addStringProperty("end")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "query_change_events",
                            CHANGES,
                            AUTO,
                            OBSERVATION,
                            "CHANGE_EVENTS",
                            true,
                            true,
                            "查询任务窗口内已授权服务的发布、配置、K8s、数据库Schema与扩缩容变更事件；service可选，仅允许任务服务或已保存链路/拓扑证据授权的关联服务，type可选DEPLOY/CONFIG/K8S_EVENT/DB_SCHEMA/SCALE。变更是第四类观测信号，空结果不代表没有变更。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("service")
                                    .addStringProperty("changeType")
                                    .addStringProperty("start")
                                    .addStringProperty("end")
                                    .addIntegerProperty("limit")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "search_knowledge",
                            KNOWLEDGE,
                            AUTO,
                            REFERENCE,
                            "KNOWLEDGE",
                            false,
                            true,
                            "检索历史知识参考；query用于语义向量与pg_trgm关键词混合检索，向量不可用时降级关键词检索，limit可选1至5默认3。返回来源、版本、匹配模式和受限内容。知识是历史参考，不是当前任务观测，不计作观测查询，也不能单独支撑CANDIDATES或NO_ANOMALY_OBSERVED结论；空库正常。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("query")
                                    .addIntegerProperty("limit")
                                    .required("query")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            "read_evidence",
                            READ_EVIDENCE,
                            AUTO,
                            NONE,
                            null,
                            false,
                            true,
                            "读取本运行的原始证据；省略evidenceId则刷新共享索引。长证据可用offset/limit分页读取并返回nextOffset。不能读取其他任务或运行。",
                            JsonObjectSchema.builder()
                                    .addStringProperty("evidenceId")
                                    .addIntegerProperty("offset")
                                    .addIntegerProperty("limit")
                                    .additionalProperties(false)
                                    .build()),
                    tool(
                            SUBMIT_REPORT,
                            REPORT,
                            AUTO,
                            NONE,
                            null,
                            false,
                            false,
                            """
                            提交最终结构化诊断报告。只允许调用一次，且必须是本轮唯一工具调用；报告中的每个evidenceId都必须来自本运行已保存证据。
                            verdict=CANDIDATES 时 causes 与 suspectedSources 至少各有一项且引用非空观测；NO_ANOMALY_OBSERVED 时 causes/suspectedSources 为空且 observations 引用非空观测；INSUFFICIENT_EVIDENCE 时 causes/suspectedSources 为空且 missingData 说明不足。
                            CANDIDATES 与 NO_ANOMALY_OBSERVED 的键观测必须引用真实观测查询，知识、附件和空查询不能充当这两类结论的关键观测；INSUFFICIENT_EVIDENCE 可引用本运行历史知识说明缺失。报告校验失败会作为结构化工具结果返回，可在剩余预算内修正后重试。
                            """,
                            submitReportSchema()));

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

    private static JsonObjectSchema submitReportSchema() {
        JsonSchemaElement text = JsonStringSchema.builder().description("不超过2000字符").build();
        JsonSchemaElement strings =
                JsonArraySchema.builder().description("最多50项").items(text).build();
        JsonSchemaElement evidenceIds =
                JsonArraySchema.builder()
                        .description("本运行证据ID；每条引用都必须存在且属于本运行")
                        .items(JsonStringSchema.builder().build())
                        .build();
        JsonSchemaElement cause =
                JsonObjectSchema.builder()
                        .addProperty("description", text)
                        .addProperty("evidenceIds", evidenceIds)
                        .required("description", "evidenceIds")
                        .additionalProperties(false)
                        .build();
        JsonSchemaElement observation =
                JsonObjectSchema.builder()
                        .addProperty("description", text)
                        .addProperty("evidenceIds", evidenceIds)
                        .required("description", "evidenceIds")
                        .additionalProperties(false)
                        .build();
        JsonSchemaElement suspectedSource =
                JsonObjectSchema.builder()
                        .addProperty("service", text)
                        .addProperty("evidenceIds", evidenceIds)
                        .required("service", "evidenceIds")
                        .additionalProperties(false)
                        .build();
        JsonSchemaElement relatedTrace =
                JsonObjectSchema.builder()
                        .addProperty("traceId", JsonStringSchema.builder().description("32位十六进制").build())
                        .addProperty("evidenceIds", evidenceIds)
                        .required("traceId", "evidenceIds")
                        .additionalProperties(false)
                        .build();
        JsonSchemaElement recommendation =
                JsonObjectSchema.builder()
                        .addProperty("action", text)
                        .addProperty("risk", text)
                        .addProperty("target", text)
                        .addProperty("steps", strings)
                        .addProperty(
                                "commandExamples",
                                JsonArraySchema.builder().description("仅文本展示，不执行").items(text).build())
                        .addProperty("preconditions", strings)
                        .addProperty("rollback", text)
                        .required("action", "risk", "target", "steps", "preconditions", "rollback")
                        .additionalProperties(false)
                        .build();
        return JsonObjectSchema.builder()
                .addProperty(
                        "verdict",
                        JsonEnumSchema.builder()
                                .enumValues("CANDIDATES", "NO_ANOMALY_OBSERVED", "INSUFFICIENT_EVIDENCE")
                                .build())
                .addProperty("summary", text)
                .addProperty("affectedServices", strings)
                .addProperty("causes", JsonArraySchema.builder().items(cause).build())
                .addProperty("observations", JsonArraySchema.builder().items(observation).build())
                .addProperty("missingData", strings)
                .addProperty("uncertainties", strings)
                .addProperty("recommendations", JsonArraySchema.builder().items(recommendation).build())
                .addProperty("suspectedSources", JsonArraySchema.builder().items(suspectedSource).build())
                .addProperty("relatedTraces", JsonArraySchema.builder().items(relatedTrace).build())
                .required(
                        "verdict",
                        "summary",
                        "affectedServices",
                        "causes",
                        "observations",
                        "missingData",
                        "uncertainties",
                        "recommendations")
                .additionalProperties(false)
                .build();
    }

    private static Definition tool(
            String name,
            Handler handler,
            ToolPolicy.Decision policy,
            EvidenceKind kind,
            String source,
            boolean serviceScoped,
            boolean recoverable,
            String description,
            JsonObjectSchema schema) {
        return new Definition(
                ToolSpecification.builder()
                        .name(name)
                        .description(description)
                        .parameters(schema)
                        .build(),
                handler,
                policy,
                kind,
                source,
                serviceScoped,
                recoverable);
    }

    public static List<Definition> definitions() {
        return DEFINITIONS;
    }

    public static Definition require(String name) {
        return DEFINITIONS.stream()
                .filter(tool -> tool.name().equals(name))
                .findFirst()
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        "AGENT_TOOL_DENIED", "工具未注册", HttpStatus.FORBIDDEN));
    }

    public static Set<String> rootNames() {
        return DEFINITIONS.stream().map(Definition::name).collect(Collectors.toUnmodifiableSet());
    }

    /** Tools an administrator may configure; runtime-internal tools such as the report stay fixed. */
    public static Set<String> configurableNames() {
        return DEFINITIONS.stream()
                .filter(tool -> tool.handler() != Handler.REPORT)
                .map(Definition::name)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The report is protocol, not policy: submitting a report can never be disabled by ToolPolicy. */
    public static Set<String> effectiveTools(ToolPolicy policy) {
        return DEFINITIONS.stream()
                .map(Definition::name)
                .filter(name -> name.equals(SUBMIT_REPORT) || policy.decision(name) != DENY)
                .collect(Collectors.toUnmodifiableSet());
    }

    public static List<ToolSpecification> all() {
        return DEFINITIONS.stream().map(Definition::specification).toList();
    }

    public static List<ToolSpecification> allowed(Set<String> names) {
        return all().stream().filter(spec -> names.contains(spec.name())).toList();
    }

    public static List<ToolSpecification> reportOnly() {
        return List.of(require(SUBMIT_REPORT).specification());
    }

    public static boolean observationSource(String source) {
        return DEFINITIONS.stream()
                .anyMatch(
                        tool ->
                                tool.evidenceKind() == OBSERVATION
                                        && Objects.equals(tool.source(), source));
    }
}
