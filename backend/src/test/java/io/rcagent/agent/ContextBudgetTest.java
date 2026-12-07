package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

class ContextBudgetTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AgentLimits limits = new AgentLimits(2, 4, 1000, 16000);
    private final ContextBudget budget = new ContextBudget(limits, json);

    private static DiagnosticModel.Message tool(String callId, String content) {
        return new DiagnosticModel.Message("tool", callId, "query_logs", content, List.of());
    }

    @Test
    void foldsOldestSavedReplyAndKeepsCallResultProtocol() throws Exception {
        var messages = new ArrayList<DiagnosticModel.Message>();
        messages.add(DiagnosticModel.Message.text("system", "s".repeat(600)));
        messages.add(tool("call1", "x".repeat(600)));
        var saved = new LinkedHashMap<Integer, String>();
        saved.put(1, "{\"contentOmitted\":true}");
        assertThat(json.writeValueAsString(messages).length()).isGreaterThan(1000);

        int folds = budget.check(messages, saved);

        assertThat(folds).isEqualTo(1);
        assertThat(json.writeValueAsString(messages).length()).isLessThanOrEqualTo(1000);
        assertThat(messages.get(1).role()).isEqualTo("tool");
        assertThat(messages.get(1).callId()).isEqualTo("call1");
        assertThat(messages.get(1).name()).isEqualTo("query_logs");
        assertThat(messages.get(1).content()).isEqualTo("{\"contentOmitted\":true}");
        assertThat(messages.get(1).calls()).isEmpty();
        assertThat(saved).isEmpty();
    }

    @Test
    void evictsSavedRepliesInSaveOrderUntilTheContextFits() throws Exception {
        var messages = new ArrayList<DiagnosticModel.Message>();
        messages.add(DiagnosticModel.Message.text("system", "s".repeat(300)));
        messages.add(tool("call1", "x".repeat(700)));
        messages.add(tool("call2", "y".repeat(40)));
        var saved = new LinkedHashMap<Integer, String>();
        saved.put(1, "first-small");
        saved.put(2, "second-small");

        int folds = budget.check(messages, saved);

        assertThat(folds).isEqualTo(1);
        assertThat(messages.get(1).content()).isEqualTo("first-small");
        assertThat(messages.get(2).content()).isEqualTo("y".repeat(40));
        assertThat(saved).containsOnlyKeys(2);
        assertThat(json.writeValueAsString(messages).length()).isLessThanOrEqualTo(1000);
    }

    @Test
    void failsWithContextLimitWhenNoSavedReplyCanBeEvicted() {
        var messages = new ArrayList<DiagnosticModel.Message>();
        messages.add(DiagnosticModel.Message.text("system", "s".repeat(500)));
        messages.add(tool("call1", "x".repeat(500)));

        assertThatThrownBy(() -> budget.check(messages, new LinkedHashMap<>()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_CONTEXT_LIMIT");
    }

    @Test
    void neverReplacesACopyThatIsNotSmallerAndFailsWhenExhausted() {
        var messages = new ArrayList<DiagnosticModel.Message>();
        messages.add(DiagnosticModel.Message.text("system", "s".repeat(500)));
        messages.add(tool("call1", "x".repeat(500)));
        var saved = new LinkedHashMap<Integer, String>();
        saved.put(1, "y".repeat(600));

        assertThatThrownBy(() -> budget.check(messages, saved))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_CONTEXT_LIMIT");
        assertThat(messages.get(1).content()).isEqualTo("x".repeat(500));
        assertThat(saved).isEmpty();
    }

    @Test
    void foldsAnEmptyObservationBeforeAUniqueHighSignalReply() throws Exception {
        var messages = new ArrayList<DiagnosticModel.Message>();
        messages.add(DiagnosticModel.Message.text("system", "s".repeat(100)));
        messages.add(tool("empty", "e".repeat(500)));
        messages.add(tool("signal", "q".repeat(500)));
        var saved = new LinkedHashMap<Integer, String>();
        saved.put(1, "{\"evidenceId\":\"00000000-0000-0000-0000-000000000001\",\"hasObservations\":false,\"contentOmitted\":true}");
        saved.put(2, "{\"evidenceId\":\"00000000-0000-0000-0000-000000000002\",\"hasObservations\":true,\"contentOmitted\":true}");
        assertThat(json.writeValueAsString(messages).length()).isGreaterThan(1000);

        int folds = budget.check(messages, saved);

        assertThat(folds).isEqualTo(1);
        assertThat(messages.get(1).content()).contains("contentOmitted");
        assertThat(messages.get(2).content()).isEqualTo("q".repeat(500));
        assertThat(saved).containsOnlyKeys(2);
    }

    @Test
    void leavesMessagesAndSavedRepliesUntouchedWithinBudget() {
        var messages = new ArrayList<DiagnosticModel.Message>();
        messages.add(DiagnosticModel.Message.text("system", "small"));
        messages.add(tool("call1", "reply"));
        var saved = new LinkedHashMap<Integer, String>();
        saved.put(1, "omitted");

        assertThat(budget.check(messages, saved)).isZero();
        assertThat(messages.get(1).content()).isEqualTo("reply");
        assertThat(saved).containsOnlyKeys(1);
    }
}
