package io.rcagent.agent;

import dev.langchain4j.agent.tool.*;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.openai.OpenAiChatModel;
import io.rcagent.common.BusinessException;
import java.time.Duration;
import java.util.*;
import org.springframework.http.HttpStatus;

public final class DeepSeekDiagnosticModel implements DiagnosticModel {
    private final ChatModel model;
    public DeepSeekDiagnosticModel(ModelProperties secrets, AgentSettings settings) {
        if (secrets.apiKey() == null || secrets.apiKey().isBlank()) {
            throw new BusinessException("DIAGNOSTICS_NOT_CONFIGURED", "请通过环境配置模型密钥", HttpStatus.SERVICE_UNAVAILABLE);
        }
        model = OpenAiChatModel.builder().baseUrl(secrets.baseUrl()).apiKey(secrets.apiKey()).modelName(settings.model())
            .httpClientBuilder(new BoundedModelHttp()).timeout(Duration.ofSeconds(30)).maxRetries(0)
            .maxTokens(4096).temperature(0.1).logRequests(false).logResponses(false).returnThinking(false)
            .customParameters(Map.of("thinking", Map.of("type", "disabled"))).build();
    }
    /** Adapter seam for deterministic SDK protocol tests, never a production canned answer. */
    DeepSeekDiagnosticModel(ChatModel model) { this.model = model; }
    public Turn chat(List<Message> context, AgentLimits limits) {
        var messages = new ArrayList<ChatMessage>();
        for (var item : context) {
            messages.add(switch (item.role()) {
                case "system" -> SystemMessage.from(item.content());
                case "user" -> UserMessage.from(item.content());
                case "tool" -> ToolExecutionResultMessage.from(item.callId(), item.name(), item.content());
                case "assistant" -> AiMessage.from(item.content(), item.calls().stream().map(call ->
                    ToolExecutionRequest.builder().id(call.id()).name(call.name()).arguments(call.arguments()).build()).toList());
                default -> throw new IllegalArgumentException("Unknown message role");
            });
        }
        var tool = ToolSpecification.builder().name("query_logs")
            .description("查询本任务服务和时间范围的日志；keyword可选，offset用于继续获取分页。返回证据标识和覆盖信息。")
            .parameters(JsonObjectSchema.builder().addStringProperty("keyword").addIntegerProperty("offset")
                .additionalProperties(false).build()).build();
        try {
            var response = model.chat(ChatRequest.builder().messages(messages).toolSpecifications(tool).build()).aiMessage();
            return new Turn(response.text(), response.toolExecutionRequests().stream()
                .map(call -> new Call(call.id(), call.name(), call.arguments())).toList());
        } catch (BusinessException e) { throw e; }
        catch (RuntimeException e) {
            // Provider messages may contain request data or credentials; never expose them.
            throw new BusinessException("MODEL_PROVIDER_FAILED", "远端模型请求失败", HttpStatus.BAD_GATEWAY);
        }
    }
}
