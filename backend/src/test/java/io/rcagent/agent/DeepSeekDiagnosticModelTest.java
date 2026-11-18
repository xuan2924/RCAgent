package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;

class DeepSeekDiagnosticModelTest {
    @Test
    void sdkAdapterPreservesCallIdsAndNeverReturnsThinking() {
        var sdk = mock(ChatModel.class);
        var response =
                AiMessage.builder()
                        .text("summary")
                        .thinking("private reasoning")
                        .toolExecutionRequests(
                                List.of(
                                        ToolExecutionRequest.builder()
                                                .id("call2")
                                                .name("query_logs")
                                                .arguments("{}")
                                                .build()))
                        .build();
        when(sdk.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(response).tokenUsage(new dev.langchain4j.model.output.TokenUsage(12, 5)).finishReason(dev.langchain4j.model.output.FinishReason.TOOL_EXECUTION).build());
        var adapter = new DeepSeekDiagnosticModel(sdk);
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
        assertThat(turn.usage()).isEqualTo(new DiagnosticModel.Usage(12, 5, 17, "TOOL_EXECUTION"));
        assertThat(turn.content()).isEqualTo("summary");
        assertThat(turn.toString()).doesNotContain("private reasoning");
        assertThat(turn.calls())
                .containsExactly(new DiagnosticModel.Call("call2", "query_logs", "{}"));
        var request = ArgumentCaptor.forClass(ChatRequest.class);
        verify(sdk).chat(request.capture());
        assertThat(request.getValue().messages().getLast())
                .isEqualTo(ToolExecutionResultMessage.from("call1", "query_logs", "evidence"));
        assertThat(request.getValue().toolSpecifications())
                .extracting("name")
                .containsExactly(
                        "workspace",
                        "query_logs",
                        "aggregate_log_patterns",
                        "query_metrics",
                        "compare_metric_baseline",
                        "query_histogram_quantiles",
                        "list_metrics",
                        "search_traces",
                        "get_trace",
                        "query_topology",
                        "search_knowledge",
                        "read_evidence",
                        "delegate_roles");
    }

    @Test
    void disabledWorkspaceIsNotAdvertisedToModel() {
        var sdk = mock(ChatModel.class);
        when(sdk.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("done")).build());
        new DeepSeekDiagnosticModel(sdk, ToolDefinitions.rootNames(false))
                .chat(
                        List.of(DiagnosticModel.Message.text("user", "diagnose")),
                        AgentLimits.defaults());
        var request = ArgumentCaptor.forClass(ChatRequest.class);
        verify(sdk).chat(request.capture());
        assertThat(request.getValue().toolSpecifications())
                .extracting("name")
                .contains("list_metrics")
                .doesNotContain("workspace");
    }

    @Test
    void providerErrorIsSanitizedAndNoKeyDisablesDiagnosis() {
        var sdk = mock(ChatModel.class);
        when(sdk.chat(any(ChatRequest.class)))
                .thenThrow(new IllegalStateException("secret-provider-payload"));
        assertThatThrownBy(
                        () ->
                                new DeepSeekDiagnosticModel(sdk)
                                        .chat(List.of(), AgentLimits.defaults()))
                .isInstanceOf(BusinessException.class)
                .hasMessageNotContaining("secret-provider-payload");
        assertThatThrownBy(
                        () ->
                                new DeepSeekDiagnosticModel(
                                        new ModelProperties("https://api.deepseek.com", ""),
                                        AgentSettings.defaults()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("DIAGNOSTICS_NOT_CONFIGURED");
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
}
