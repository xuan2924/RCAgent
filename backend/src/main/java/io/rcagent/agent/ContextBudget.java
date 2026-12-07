package io.rcagent.agent;

import io.rcagent.agent.model.DiagnosticModel;
import static io.rcagent.agent.AgentSupport.failure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Folds only copies already saved this run; never breaks the call/result protocol. Eviction is
 * importance-aware instead of FIFO: empty observations and metadata views go first, then repeated
 * directory queries, then large raw bodies become compact pointer cards. The largest token cost wins
 * inside a class, so a long table folds before a short one that still carries signal.
 */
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
            int index = choose(messages, savedReplies);
            if (index < 0) throw failure("AGENT_CONTEXT_LIMIT");
            var message = messages.get(index);
            String replacement = savedReplies.remove(index);
            if (replacement.length() < message.content().length()) {
                messages.set(
                        index,
                        new DiagnosticModel.Message(
                                "tool",
                                message.callId(),
                                message.name(),
                                replacement,
                                List.of()));
                folds++;
            }
        }
        return folds;
    }

    /** Lowest-value, then most expensive, then oldest saved reply; -1 when nothing is foldable. */
    private int choose(
            List<DiagnosticModel.Message> messages, LinkedHashMap<Integer, String> savedReplies) {
        var foldable =
                savedReplies.entrySet().stream()
                        .filter(
                                entry ->
                                        entry.getValue().length()
                                                < messages.get(entry.getKey()).content().length())
                        .min(
                                Comparator.<Map.Entry<Integer, String>>comparingInt(
                                                entry -> priority(messages, entry))
                                        .thenComparingDouble(
                                                entry ->
                                                        -TokenEstimator.estimate(
                                                                messages.get(entry.getKey())
                                                                        .content()))
                                        .thenComparingInt(Map.Entry::getKey));
        if (foldable.isPresent()) return foldable.get().getKey();
        // No pointer is smaller than its message: discard one candidate per pass so the caller
        // eventually receives an honest AGENT_CONTEXT_LIMIT instead of looping forever.
        return savedReplies.isEmpty() ? -1 : savedReplies.keySet().iterator().next();
    }

    private int priority(
            List<DiagnosticModel.Message> messages, Map.Entry<Integer, String> candidate) {
        var message = messages.get(candidate.getKey());
        try {
            JsonNode pointer = json.readTree(candidate.getValue());
            if (pointer != null
                    && pointer.has("hasObservations")
                    && !pointer.path("hasObservations").asBoolean(true)) return 0;
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            // Non-JSON pointers are treated as raw bodies below.
        }
        boolean repeated =
                messages.stream()
                        .skip(candidate.getKey() + 1L)
                        .anyMatch(
                                later ->
                                        later.role().equals("tool")
                                                && Objects.equals(later.name(), message.name()));
        return repeated || "list_metrics".equals(message.name()) ? 1 : 2;
    }

    private String encode(Object value) {
        return AgentSupport.encode(json, value);
    }
}
