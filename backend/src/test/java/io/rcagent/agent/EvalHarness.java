package io.rcagent.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.model.DiagnosticModel;
import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.tools.ReadOnlyGuardrail;
import io.rcagent.agent.tools.ToolDefinitions;
import io.rcagent.agent.tools.ToolPolicy;
import io.rcagent.task.TaskView;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Shared real-runtime harness for the offline benchmark. The model is the only difference between
 * deterministic smoke tests and the operator-run real-model ablation; tools, guardrails, budget,
 * journal and scoring are the production path.
 */
final class EvalHarness {
    private static final ObjectMapper JSON = ProtocolReplay.JSON;
    private static final int MAX_ERROR_CHARS = 200;
    /** Report-content failures that indicate an unsupported citation or conclusion. */
    private static final Set<String> HALLUCINATION_CODES =
            Set.of(
                    "REPORT_REFERENCE_INVALID",
                    "REPORT_UNREAD_EVIDENCE",
                    "REPORT_SERVICE_INVALID",
                    "REPORT_SUPPORT_MISSING",
                    "REPORT_OBSERVATION_REFERENCE_INVALID",
                    "REPORT_TRACE_INVALID",
                    "REPORT_INGESTION_LAGGING");

    private EvalHarness() {}

    static EvalScorecard.CaseResult runCase(
            EvalCase benchmark,
            DiagnosticModel model,
            boolean prefetch,
            boolean changeSignals,
            boolean knowledge,
            AgentLimits limits,
            RunBudget budget) {
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        var input = benchmark.trace().task();
        var task =
                new TaskView(
                        taskId,
                        input.symptom(),
                        input.service(),
                        input.start(),
                        input.end(),
                        "RUNNING",
                        "eval",
                        Instant.now(),
                        null);
        var evidence = new RunEvidence(taskId, runId, JSON);
        var journal = new Journal(task);
        var tools = fixtureTools(benchmark, changeSignals, knowledge);
        Set<String> allowed = ToolDefinitions.rootNames();
        var runtime =
                new DiagnosticRuntime(
                        model,
                        tools,
                        journal,
                        JSON,
                        limits,
                        AgentSettings.defaults().systemPrompt(allowed),
                        new ReadOnlyGuardrail(ToolPolicy.defaults()),
                        prefetch);
        long began = System.nanoTime();
        String error = null;
        try {
            runtime.execute(taskId, runId, new AnalysisContext(evidence, budget, allowed));
        } catch (RuntimeException failure) {
            error = truncate(failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
        long latencyMs = Math.max(0, (System.nanoTime() - began) / 1_000_000);
        return score(benchmark, journal, evidence, budget, latencyMs, error);
    }

    /**
     * Fixture-backed tools: the model still selects and orders real tool calls, but the data is the
     * case file. Baseline arms return no change/RAG data, which is exactly the feature being ablated.
     */
    static DiagnosticTools fixtureTools(
            EvalCase benchmark, boolean changeSignals, boolean knowledge) {
        return (scope, call, active) -> {
            active.run();
            var definition = ToolDefinitions.require(call.name());
            boolean enabled =
                    switch (call.name()) {
                        case "query_change_events" -> changeSignals;
                        case "search_knowledge" -> knowledge;
                        default -> true;
                    };
            JsonNode data = enabled ? benchmark.toolData().get(call.name()) : null;
            var evidenceScope =
                    new DiagnosticTools.EvidenceScope(
                            scope.service(),
                            scope.start().toString(),
                            scope.end().toString(),
                            null,
                            null,
                            null,
                            null,
                            null,
                            false,
                            false);
            if (data == null) {
                return new DiagnosticTools.Result(
                        definition.source(),
                        "{\"coverage\":\"UNAVAILABLE\",\"reason\":\"not enabled in this ablation arm\"}",
                        false,
                        Set.of(),
                        Set.of(),
                        evidenceScope,
                        false);
            }
            boolean observed = data.path("hasObservations").asBoolean();
            var services = new java.util.HashSet<String>();
            data.path("services").forEach(service -> services.add(service.asText()));
            if (observed && services.isEmpty()) services.add(scope.service());
            return new DiagnosticTools.Result(
                    definition.source(),
                    data.path("content").toString(),
                    observed,
                    services,
                    Set.of(),
                    evidenceScope,
                    data.path("ingestionLagging").asBoolean(false));
        };
    }

    private static EvalScorecard.CaseResult score(
            EvalCase benchmark,
            Journal journal,
            RunEvidence evidence,
            RunBudget budget,
            long latencyMs,
            String error) {
        DiagnosticReport report = journal.report;
        String verdict =
                report == null ? (error == null ? "NO_REPORT" : "ERROR") : report.verdict().name();
        boolean verdictMatched = benchmark.expectedVerdict().equals(verdict);
        String topCause =
                report == null || report.causes().isEmpty()
                        ? ""
                        : report.causes().getFirst().description();
        boolean rootCauseCorrect;
        if (benchmark.expectedRootCause().isEmpty()) {
            rootCauseCorrect = verdictMatched;
        } else {
            String normalized = topCause.toLowerCase(Locale.ROOT);
            rootCauseCorrect =
                    report != null
                            && report.verdict() == DiagnosticReport.Verdict.CANDIDATES
                            && benchmark.expectedRootCause().stream()
                                    .anyMatch(
                                            keyword ->
                                                    normalized.contains(
                                                            keyword.toLowerCase(Locale.ROOT)));
        }
        boolean grounded =
                report != null
                        && report.allEvidenceIds().stream().allMatch(evidence::isViewed);
        return new EvalScorecard.CaseResult(
                benchmark.id(),
                benchmark.expectedVerdict(),
                verdict,
                truncate(topCause),
                verdictMatched,
                rootCauseCorrect,
                grounded,
                journal.receipts.size(),
                budget.totalTokens(),
                budget.estimatedCostUsd().doubleValue(),
                latencyMs,
                journal.hallucinationCodes.size(),
                error);
    }

    private static String truncate(String text) {
        if (text == null) return null;
        return text.length() <= MAX_ERROR_CHARS ? text : text.substring(0, MAX_ERROR_CHARS);
    }

    static final class Journal implements AgentJournal {
        final TaskView task;
        final List<Receipt> receipts = new ArrayList<>();
        final Map<UUID, Integer> rounds = new HashMap<>();
        final List<String> hallucinationCodes = new ArrayList<>();
        DiagnosticReport report;

        Journal(TaskView task) {
            this.task = task;
        }

        public TaskView checkActive(UUID taskId, UUID runId) {
            return task;
        }

        public void event(UUID taskId, UUID runId, String type, String summary) {
            if ("REPORT_REPAIR_REQUESTED".equals(type)
                    && HALLUCINATION_CODES.contains(summary)) {
                hallucinationCodes.add(summary);
            }
        }

        public void event(
                UUID taskId, UUID runId, String type, String summary, UUID invocation) {
            event(taskId, runId, type, summary);
        }

        public UUID evidence(
                UUID taskId, UUID runId, DiagnosticTools.Result result, UUID invocation) {
            return UUID.randomUUID();
        }

        public List<AlertContext> alertContext(UUID taskId) {
            return List.of();
        }

        public void modelStart(
                UUID id, UUID taskId, UUID runId, int round, String mode) {
            rounds.put(id, round);
        }

        public void modelFinish(
                UUID id, String state, DiagnosticModel.Usage usage, long latency) {
            Integer round = rounds.remove(id);
            receipts.add(new Receipt(round == null ? 0 : round, state, usage, latency));
        }

        public void report(UUID taskId, UUID runId, DiagnosticReport value) {
            report = value;
        }

        record Receipt(int round, String state, DiagnosticModel.Usage usage, long latencyMs) {}
    }
}
