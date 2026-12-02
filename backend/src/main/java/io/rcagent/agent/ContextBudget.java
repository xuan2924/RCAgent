package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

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
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw failure("AGENT_SERIALIZATION_FAILED");
        }
    }

    private static BusinessException failure(String code) {
        return new BusinessException(
                code, "诊断未能在有效权限与资源限制内完成", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
