package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.model.DeepSeekDiagnosticModel;
import io.rcagent.agent.model.ModelGateway;
import io.rcagent.agent.model.ModelTransport;
import io.rcagent.agent.model.ModelCallException;
import io.rcagent.agent.model.ModelEndpoint;
import io.rcagent.agent.model.ModelProperties;
import io.rcagent.agent.tools.ToolDefinitions;
import io.rcagent.common.BoundedModelHttp;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;

class DeepSeekDiagnosticModelTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> TOOLS = ToolDefinitions.rootNames();

    @Test
    void sendsOpenAiCompatibleRequestAndPreservesCallIdsWithoutThinking() throws Exception {
        var captured = new AtomicReference<String>();
        var capturedEndpoint = new AtomicReference<ModelEndpoint>();
        ModelTransport transport =
                (endpoint, request) -> {
                    captured.set(request);
                    capturedEndpoint.set(endpoint);
                    return """
                        {"choices":[{"message":{"content":"summary","reasoning_content":"private reasoning",
                          "tool_calls":[{"id":"call2","type":"function","function":{"name":"query_logs","arguments":"{}"}}]},
                          "finish_reason":"tool_calls"}],
                         "usage":{"prompt_tokens":12,"completion_tokens":5,"total_tokens":17}}
                        """;
                };
        var adapter = model(properties("http://127.0.0.1:1", "test-placeholder-key", ""), transport);
        var turn =
                adapter.chat(
                        List.of(
                                DiagnosticModel.Message.text("system", "policy"),
                                DiagnosticModel.Message.text("user", "symptom"),
                                new DiagnosticModel.Message(
                                        "assistant",
                                        null,
                                        null,
                                        null,
                                        List.of(
                                                new DiagnosticModel.Call(
                                                        "call1", "query_logs", "{}"))),
                                new DiagnosticModel.Message(
                                        "tool", "call1", "query_logs", "evidence", List.of())),
                        AgentLimits.defaults());

        assertThat(turn.usage())
                .isEqualTo(new DiagnosticModel.Usage(12, 5, 17, "tool_calls"));
        assertThat(turn.content()).isEqualTo("summary");
        assertThat(turn.model()).isEqualTo("deepseek-chat");
        assertThat(turn.toString()).doesNotContain("private reasoning");
        assertThat(turn.calls())
                .containsExactly(new DiagnosticModel.Call("call2", "query_logs", "{}"));
        assertThat(capturedEndpoint.get().apiKey()).isEqualTo("test-placeholder-key");

        JsonNode request = JSON.readTree(captured.get());
        assertThat(request.path("model").asText()).isEqualTo("deepseek-chat");
        assertThat(request.path("temperature").asDouble()).isEqualTo(0.1);
        assertThat(request.path("max_tokens").asInt()).isEqualTo(4096);
        assertThat(request.path("stream").asBoolean()).isFalse();
        assertThat(request.at("/thinking/type").asText()).isEqualTo("disabled");
        assertThat(request.at("/messages/2/tool_calls/0/id").asText()).isEqualTo("call1");
        assertThat(request.at("/messages/2/tool_calls/0/function/name").asText())
                .isEqualTo("query_logs");
        assertThat(request.at("/messages/3/role").asText()).isEqualTo("tool");
        assertThat(request.at("/messages/3/tool_call_id").asText()).isEqualTo("call1");
        assertThat(request.at("/messages/3/content").asText()).isEqualTo("evidence");
        assertThat(request.path("tools"))
                .extracting(node -> node.at("/function/name").asText())
                .containsExactlyInAnyOrderElementsOf(
                        List.of(
                                "list_attachments",
                                "read_attachment",
                                "query_logs",
                                "aggregate_log_patterns",
                                "query_metrics",
                                "compare_metric_baseline",
                                "query_histogram_quantiles",
                                "list_metrics",
                                "search_traces",
                                "get_trace",
                                "query_topology",
                                "query_change_events",
                                "search_knowledge",
                                "read_evidence",
                                "submit_report"));
    }

    @Test
    void providerErrorIsSanitizedAndNoKeyDisablesDiagnosis() {
        ModelTransport broken =
                (endpoint, request) -> {
                    throw new IllegalStateException("secret-provider-payload");
                };
        var adapter = model(properties("http://127.0.0.1:1", "test-placeholder-key", ""), broken);
        assertThatThrownBy(() -> adapter.chat(List.of(), AgentLimits.defaults()))
                .isInstanceOf(BusinessException.class)
                .hasMessageNotContaining("secret-provider-payload")
                .extracting("code")
                .isEqualTo("MODEL_PROVIDER_FAILED");

        ModelTransport mustNotRun =
                (endpoint, request) -> {
                    throw new AssertionError("no transport call without a key");
                };
        assertThatThrownBy(
                        () ->
                                model(
                                                properties("http://127.0.0.1:1", "", ""),
                                                mustNotRun)
                                        .chat(List.of(), AgentLimits.defaults()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("DIAGNOSTICS_NOT_CONFIGURED");
    }

    @Test
    void failoverSendsTheBackupModelInTheBodyAndReportsTheModelThatActuallyAnswered()
            throws Exception {
        var sent = new java.util.concurrent.ConcurrentHashMap<String, String>();
        ModelTransport transport =
                (endpoint, request) -> {
                    sent.put(endpoint.model(), request);
                    if (endpoint.model().equals("deepseek-chat"))
                        throw ModelCallException.transientFailure("MODEL_PROVIDER_FAILED");
                    return "{\"choices\":[{\"message\":{\"content\":\"from backup\"}}]}";
                };
        var properties =
                properties(
                        "http://primary.invalid", "test-placeholder-primary-key", "http://backup.invalid");
        var adapter = model(properties, transport);
        var turn = adapter.chat(List.of(), AgentLimits.defaults());
        assertThat(turn.model()).isEqualTo("backup-chat");
        assertThat(turn.content()).isEqualTo("from backup");
        assertThat(JSON.readTree(sent.get("deepseek-chat")).path("model").asText())
                .isEqualTo("deepseek-chat");
        assertThat(JSON.readTree(sent.get("backup-chat")).path("model").asText())
                .as("the backup endpoint must receive its own model name")
                .isEqualTo("backup-chat");
        assertThat(JSON.readTree(sent.get("deepseek-chat")).at("/thinking/type").asText())
                .isEqualTo("disabled");
        assertThat(JSON.readTree(sent.get("backup-chat")).has("thinking"))
                .as("an OpenAI-compatible backup rejects the DeepSeek thinking field with HTTP 400")
                .isFalse();
    }

    @Test
    void reportOnlyForcesTheSubmitReportToolChoice() throws Exception {
        var captured = new AtomicReference<String>();
        ModelTransport transport =
                (endpoint, request) -> {
                    captured.set(request);
                    return "{\"choices\":[{\"message\":{\"tool_calls\":[{\"id\":\"r1\",\"type\":\"function\","
                            + "\"function\":{\"name\":\"submit_report\",\"arguments\":\"{}\"}}]}}]}";
                };
        var adapter = model(properties("http://127.0.0.1:1", "test-placeholder-key", ""), transport);
        adapter.reportOnly(List.of(), AgentLimits.defaults());
        JsonNode request = JSON.readTree(captured.get());
        assertThat(request.at("/tool_choice/type").asText()).isEqualTo("function");
        assertThat(request.at("/tool_choice/function/name").asText()).isEqualTo("submit_report");
        assertThat(request.path("tools")).hasSize(1);
        assertThat(request.at("/tools/0/function/name").asText()).isEqualTo("submit_report");
    }

    @Test
    void transportCancelsBeforeRetainingOversizedResponse() {
        var body = new BoundedModelHttp.LimitedBody();
        var subscription = mock(Flow.Subscription.class);
        body.onSubscribe(subscription);
        body.onNext(List.of(ByteBuffer.wrap(new byte[256 * 1024])));
        body.onNext(List.of(ByteBuffer.wrap(new byte[1])));
        verify(subscription).cancel();
        assertThat(body.getBody().toCompletableFuture()).isCompletedExceptionally();
    }

    private static DeepSeekDiagnosticModel model(
            ModelProperties properties, ModelTransport transport) {
        return new DeepSeekDiagnosticModel(
                properties,
                AgentSettings.defaults(),
                TOOLS,
                new ModelGateway(properties, transport),
                JSON);
    }

    private static ModelProperties properties(String baseUrl, String key, String backupBaseUrl) {
        return new ModelProperties(
                baseUrl,
                key,
                backupBaseUrl,
                backupBaseUrl.isBlank() ? "" : "test-placeholder-backup-key",
                backupBaseUrl.isBlank() ? "" : "backup-chat",
                1,
                10,
                2.0,
                1,
                30,
                1_000_000,
                BigDecimal.ONE,
                BigDecimal.ZERO,
                BigDecimal.ZERO);
    }
}
