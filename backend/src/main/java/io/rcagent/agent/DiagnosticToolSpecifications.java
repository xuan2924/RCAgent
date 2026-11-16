package io.rcagent.agent;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import java.util.List;

final class DiagnosticToolSpecifications {
    private DiagnosticToolSpecifications() {}
    static List<ToolSpecification> all() {
        return List.of(
            tool("query_logs", "查询任务服务日志；keyword可选，offset分页。保留就绪与覆盖信息。",
                JsonObjectSchema.builder().addStringProperty("keyword").addIntegerProperty("offset").additionalProperties(false).build()),
            tool("query_metrics", "查询任务服务指标。必须明确指标name和kind（GAUGE或COUNTER）。返回RAW样本，不把计数器值当作速率。",
                JsonObjectSchema.builder().addStringProperty("name").addStringProperty("kind").required("name", "kind").additionalProperties(false).build()),
            tool("search_traces", "在任务服务与窗口内发现Trace；keyword可选。Trace可能采样，返回不等于完整。",
                JsonObjectSchema.builder().addStringProperty("keyword").additionalProperties(false).build()),
            tool("get_trace", "重建指定traceId的已观测链路，必须包含本任务服务。保留缺失span与歧义；可查看上下游服务。",
                JsonObjectSchema.builder().addStringProperty("traceId").required("traceId").additionalProperties(false).build()),
            tool("query_topology", "基于本任务服务的已观测Trace查询依赖拓扑；并非完整环境清单或真实请求总量。",
                JsonObjectSchema.builder().additionalProperties(false).build())
        );
    }
    private static ToolSpecification tool(String name, String description, JsonObjectSchema schema) {
        return ToolSpecification.builder().name(name).description(description).parameters(schema).build();
    }
}
