package io.rcagent.agent.model;

import io.rcagent.agent.AgentLimits;

import java.util.List;

/** Model protocol adapter; no persistence, permissions or runtime ownership. */
public interface DiagnosticModel {
    record Message(String role, String callId, String name, String content, List<Call> calls) {
        public Message {
            calls = List.copyOf(calls);
        }

        public static Message text(String role, String text) {
            return new Message(role, null, null, text, List.of());
        }
    }

    record Call(String id, String name, String arguments) {}

    record Usage(
            Integer inputTokens,
            Integer outputTokens,
            Integer totalTokens,
            String finishReason,
            Integer cacheHitTokens) {
        public Usage(
                Integer inputTokens,
                Integer outputTokens,
                Integer totalTokens,
                String finishReason) {
            this(inputTokens, outputTokens, totalTokens, finishReason, null);
        }
    }

    record Turn(String content, List<Call> calls, Usage usage, String model) {
        public Turn(String content, List<Call> calls) { this(content, calls, null, null); }
        public Turn(String content, List<Call> calls, Usage usage) { this(content, calls, usage, null); }
        public Turn {
            calls = List.copyOf(calls);
        }
    }

    Turn chat(List<Message> context, AgentLimits limits);

    default Turn reportOnly(List<Message> context, AgentLimits limits) { return chat(context, limits); }
}
