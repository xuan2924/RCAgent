package io.rcagent.agent;

import dev.langchain4j.agent.tool.*;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.openai.OpenAiChatModel;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.*;

public final class DeepSeekDiagnosticModel implements DiagnosticModel {
    private final ChatModel model;
    private final List<ToolSpecification> specifications;

    public DeepSeekDiagnosticModel(ModelProperties secrets, AgentSettings settings) {
        this(secrets, settings, ToolDefinitions.rootNames());
    }

    public DeepSeekDiagnosticModel(
            ModelProperties secrets, AgentSettings settings, Set<String> allowed) {
        specifications = ToolDefinitions.allowed(allowed);
        if (secrets.apiKey() == null || secrets.apiKey().isBlank()) {
            throw new BusinessException(
                    "DIAGNOSTICS_NOT_CONFIGURED", "请通过环境配置模型密钥", HttpStatus.SERVICE_UNAVAILABLE);
        }
        model =
                OpenAiChatModel.builder()
                        .baseUrl(secrets.baseUrl())
                        .apiKey(secrets.apiKey())
                        .modelName(settings.model())
                        .httpClientBuilder(new BoundedModelHttp())
                        .timeout(Duration.ofSeconds(30))
                        .maxRetries(0)
                        .maxTokens(4096)
                        .temperature(0.1)
                        .logRequests(false)
                        .logResponses(false)
                        .returnThinking(false)
                        .customParameters(Map.of("thinking", Map.of("type", "disabled")))
                        .build();
    }

    /** Adapter seam for deterministic SDK protocol tests, never a production canned answer. */
    DeepSeekDiagnosticModel(ChatModel model) {
        this(model, ToolDefinitions.rootNames());
    }

    DeepSeekDiagnosticModel(ChatModel model, Set<String> allowed) {
        this.model = model;
        this.specifications = ToolDefinitions.allowed(allowed);
    }

    public Turn chat(List<Message> context, AgentLimits limits) {
        return request(context, specifications);
    }

    @Override public Turn reportOnly(List<Message> context, AgentLimits limits) {
        // The terminal round can no longer query or read evidence; it may only submit the report.
        return request(context, ToolDefinitions.reportOnly());
    }

    private Turn request(List<Message> context, List<ToolSpecification> tools) {
        var messages = new ArrayList<ChatMessage>();
        for (var item : context) {
            messages.add(
                    switch (item.role()) {
                        case "system" -> SystemMessage.from(item.content());
                        case "user" -> UserMessage.from(item.content());
                        case "tool" ->
                                ToolExecutionResultMessage.from(
                                        item.callId(), item.name(), item.content());
                        case "assistant" ->
                                AiMessage.from(
                                        item.content(),
                                        item.calls().stream()
                                                .map(
                                                        call ->
                                                                ToolExecutionRequest.builder()
                                                                        .id(call.id())
                                                                        .name(call.name())
                                                                        .arguments(call.arguments())
                                                                        .build())
                                                .toList());
                        default -> throw new IllegalArgumentException("Unknown message role");
                    });
        }
        try {
            var response =
                    model.chat(
                                    ChatRequest.builder()
                                            .messages(messages)
                                            .toolSpecifications(tools)
                                            .build());
            var tokens = response.tokenUsage();
            var usage = new Usage(tokens == null ? null : tokens.inputTokenCount(),
                    tokens == null ? null : tokens.outputTokenCount(), tokens == null ? null : tokens.totalTokenCount(),
                    response.finishReason() == null ? null : response.finishReason().name());
            return new Turn(
                    response.aiMessage().text(),
                    response.aiMessage().toolExecutionRequests().stream()
                            .map(call -> new Call(call.id(), call.name(), call.arguments()))
                            .toList(), usage);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            // Provider messages may contain request data or credentials; never expose them.
            throw new BusinessException(
                    "MODEL_PROVIDER_FAILED", "远端模型请求失败", HttpStatus.BAD_GATEWAY);
        }
    }
}
