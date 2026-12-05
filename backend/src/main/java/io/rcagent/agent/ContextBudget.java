package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import static io.rcagent.agent.AgentSupport.failure;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Folds only copies already saved this run; never breaks the call/result protocol. */
final class ContextBudget {
    private final AgentLimits limits;
    private final ObjectMapper json;

    ContextBudget(AgentLimits limits, ObjectMapper json) {
        this.limits = Objects.requireNonNull(limits);
        this.json = Objects.requireNonNull(json);
    }

    int check(List<DiagnosticModel.Message> messages, LinkedHashMap<Integer, String> savedReplies) {
        int folds = 0;
        while (encode(messages).length() > limits.contextCharacters()) {
            var saved = savedReplies.pollFirstEntry();
            if (saved == null) throw failure("AGENT_CONTEXT_LIMIT");
            int index = saved.getKey();
            var message = messages.get(index);
            if (saved.getValue().length() < message.content().length()) {
                messages.set(
                        index,
                        new DiagnosticModel.Message(
                                "tool",
                                message.callId(),
                                message.name(),
                                saved.getValue(),
                                List.of()));
                folds++;
            }
        }
        return folds;
    }

    private String encode(Object value) {
        return AgentSupport.encode(json, value);
    }
}
