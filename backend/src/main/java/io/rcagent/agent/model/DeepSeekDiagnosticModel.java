package io.rcagent.agent.model;

import io.rcagent.agent.AgentLimits;
import io.rcagent.agent.AgentSettings;
import io.rcagent.agent.tools.ToolDefinitions;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.langchain4j.agent.tool.ToolSpecification;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.*;

/**
 * OpenAI-compatible chat-completions adapter. It owns protocol translation only: retries, circuit
 * breaking, failover, HTTP bounds and accounting live behind {@link ModelGateway}.
 */
public final class DeepSeekDiagnosticModel implements DiagnosticModel {
    public static final int MAX_OUTPUT_TOKENS = 4096;
    public static final double TEMPERATURE = 0.1;
    private final ModelGateway gateway;
    private final ModelEndpoint primary;
    private final List<ToolSpecification> specifications;
    private final ObjectMapper json;

    public DeepSeekDiagnosticModel(
            ModelProperties secrets,
            AgentSettings settings,
            Set<String> allowed,
            ModelGateway gateway,
            ObjectMapper json) {
        if (secrets.apiKey() == null || secrets.apiKey().isBlank()) {
            throw new BusinessException(
                    "DIAGNOSTICS_NOT_CONFIGURED", "请通过环境配置模型密钥", HttpStatus.SERVICE_UNAVAILABLE);
        }
        this.gateway = Objects.requireNonNull(gateway);
        this.json = Objects.requireNonNull(json);
        this.primary = new ModelEndpoint(secrets.baseUrl(), secrets.apiKey(), settings.model());
        this.specifications = ToolDefinitions.allowed(allowed);
    }

    public Turn chat(List<Message> context, AgentLimits limits) {
        return request(context, specifications);
    }

    @Override
    public Turn reportOnly(List<Message> context, AgentLimits limits) {
        // The terminal round can no longer query or read evidence; it may only submit the report.
        return request(context, ToolDefinitions.reportOnly());
    }

    private Turn request(List<Message> context, List<ToolSpecification> tools) {
        ModelGateway.Reply reply;
        try {
            // The gateway encodes the body per endpoint so a failover request names the backup model.
            reply =
                    gateway.chat(
                            primary,
                            model -> {
                                try {
                                    return requestBody(model, context, tools);
                                } catch (RuntimeException malformed) {
                                    throw providerFailure();
                                }
                            });
        } catch (BusinessException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            // Provider messages may contain request data or credentials; never expose them.
            throw providerFailure();
        }
        return parse(reply);
    }

    private String requestBody(String model, List<Message> context, List<ToolSpecification> tools) {
        ObjectNode root = json.createObjectNode();
        root.put("model", model);
        ArrayNode messages = root.putArray("messages");
        for (var item : context) {
            ObjectNode message = messages.addObject();
            switch (item.role()) {
                case "system", "user" -> {
                    message.put("role", item.role());
                    message.put("content", item.content() == null ? "" : item.content());
                }
                case "tool" -> {
                    message.put("role", "tool");
                    message.put("tool_call_id", item.callId() == null ? "" : item.callId());
                    message.put("content", item.content() == null ? "" : item.content());
                }
                case "assistant" -> {
                    message.put("role", "assistant");
                    if (item.content() == null) message.putNull("content");
                    else message.put("content", item.content());
                    if (!item.calls().isEmpty()) {
                        ArrayNode calls = message.putArray("tool_calls");
                        for (var call : item.calls()) {
                            ObjectNode node = calls.addObject();
                            node.put("id", call.id());
                            node.put("type", "function");
                            ObjectNode function = node.putObject("function");
                            function.put("name", call.name());
                            function.put("arguments", call.arguments());
                        }
                    }
                }
                default -> throw new IllegalArgumentException("Unknown message role");
            }
        }
        if (!tools.isEmpty()) {
            ArrayNode functionTools = root.putArray("tools");
            for (var specification : tools) {
                JsonNode shape;
                try {
                    shape = json.readTree(specification.toJson());
                } catch (JsonProcessingException impossible) {
                    throw new IllegalStateException("Tool schema is not serializable", impossible);
                }
                ObjectNode tool = functionTools.addObject();
                tool.put("type", "function");
                tool.set("function", shape);
            }
        }
        root.put("temperature", TEMPERATURE);
        root.put("max_tokens", MAX_OUTPUT_TOKENS);
        root.put("stream", false);
        root.putObject("thinking").put("type", "disabled");
        return root.toString();
    }

    private Turn parse(ModelGateway.Reply reply) {
        JsonNode root;
        try {
            root = json.readTree(reply.body());
        } catch (JsonProcessingException malformed) {
            throw providerFailure();
        }
        if (root == null || !root.isObject()) throw providerFailure();
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) throw providerFailure();
        JsonNode first = choices.get(0);
        JsonNode message = first.path("message");
        if (!message.isObject()) throw providerFailure();

        String content = textOrNull(message, "content");
        var calls = new ArrayList<Call>();
        JsonNode toolCalls = message.path("tool_calls");
        if (toolCalls.isArray()) {
            for (var call : toolCalls) {
                JsonNode function = call.path("function");
                JsonNode arguments = function.get("arguments");
                calls.add(
                        new Call(
                                textOrNull(call, "id"),
                                textOrNull(function, "name"),
                                arguments == null || arguments.isNull()
                                        ? null
                                        : arguments.isTextual()
                                                ? arguments.asText()
                                                : arguments.toString()));
            }
        }
        return new Turn(content, calls, usage(root.path("usage"), first), reply.model());
    }

    private static Usage usage(JsonNode usage, JsonNode choice) {
        Integer input = integerOrNull(usage, "prompt_tokens");
        Integer output = integerOrNull(usage, "completion_tokens");
        Integer total = integerOrNull(usage, "total_tokens");
        if (total == null && input != null && output != null) total = input + output;
        return new Usage(input, output, total, textOrNull(choice, "finish_reason"));
    }

    private static Integer integerOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isNumber() && value.canConvertToInt() ? value.asInt() : null;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static BusinessException providerFailure() {
        return new BusinessException(
                "MODEL_PROVIDER_FAILED", "远端模型请求失败", HttpStatus.BAD_GATEWAY);
    }
}
