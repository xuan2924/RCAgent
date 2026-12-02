package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Structured output; reference validation is not a proof of causality. */
public record DiagnosticReport(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Verdict verdict,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String summary,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> affectedServices,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Hypothesis> causes,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Observation> observations,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> missingData,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> uncertainties,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Recommendation> recommendations,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<SuspectedSource> suspectedSources,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RelatedTrace> relatedTraces) {
    public enum Verdict {
        CANDIDATES,
        NO_ANOMALY_OBSERVED,
        INSUFFICIENT_EVIDENCE
    }

    public DiagnosticReport(
            Verdict verdict,
            String summary,
            List<String> affectedServices,
            List<Hypothesis> causes,
            List<Observation> observations,
            List<String> missingData,
            List<String> uncertainties,
            List<Recommendation> recommendations) {
        this(
                verdict,
                summary,
                affectedServices,
                causes,
                observations,
                missingData,
                uncertainties,
                recommendations,
                List.of(),
                List.of());
    }

    public DiagnosticReport {
        if (verdict == null) throw invalid();
        summary = text(summary);
        affectedServices = texts(affectedServices);
        causes = bounded(causes);
        observations = bounded(observations);
        missingData = texts(missingData);
        uncertainties = texts(uncertainties);
        recommendations = bounded(recommendations);
        suspectedSources = suspectedSources == null ? List.of() : bounded(suspectedSources);
        relatedTraces = relatedTraces == null ? List.of() : bounded(relatedTraces);
        if (verdict == Verdict.CANDIDATES && causes.isEmpty()) throw invalid();
        if (verdict == Verdict.NO_ANOMALY_OBSERVED
                && (!causes.isEmpty() || !suspectedSources.isEmpty() || observations.isEmpty()))
            throw invalid();
        if (verdict == Verdict.INSUFFICIENT_EVIDENCE
                && (!causes.isEmpty() || !suspectedSources.isEmpty() || missingData.isEmpty()))
            throw invalid();
    }

    public record Hypothesis(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UUID> evidenceIds) {
        public Hypothesis {
            description = text(description);
            evidenceIds = references(evidenceIds);
        }
    }

    public record Observation(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String description,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UUID> evidenceIds) {
        public Observation {
            description = text(description);
            evidenceIds = references(evidenceIds);
        }
    }

    public record SuspectedSource(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String service,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UUID> evidenceIds) {
        public SuspectedSource {
            service = text(service);
            evidenceIds = references(evidenceIds);
        }
    }

    public record RelatedTrace(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String traceId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UUID> evidenceIds) {
        public RelatedTrace {
            if (traceId == null || !traceId.matches("(?!0{32}$)[0-9a-f]{32}")) throw invalid();
            evidenceIds = references(evidenceIds);
        }
    }

    public record Recommendation(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String action,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String risk,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String target,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> steps,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> commandExamples,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> preconditions,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String rollback) {
        /**
         * Legacy persisted reports remain readable; new runtime publication requires structured
         * fields.
         */
        public Recommendation(String action, String risk) {
            this(action, risk, null, null, null, null, null);
        }

        public Recommendation {
            action = text(action);
            risk = text(risk);
            target = target == null ? null : text(target);
            steps = steps == null ? List.of() : texts(steps);
            commandExamples = commandExamples == null ? List.of() : texts(commandExamples);
            preconditions = preconditions == null ? List.of() : texts(preconditions);
            rollback = rollback == null ? null : text(rollback);
        }

        public boolean structured() {
            return target != null
                    && !steps.isEmpty()
                    && !preconditions.isEmpty()
                    && rollback != null;
        }
    }

    public void validateRecommendations() {
        if (recommendations.stream().anyMatch(item -> !item.structured()))
            throw failure("REPORT_RECOMMENDATION_INCOMPLETE", "新建议必须提供目标、步骤、前置条件和回滚说明；命令示例只作文本展示");
    }

    /**
     * The map contains only this run's persisted evidence; true means actual observations exist.
     */
    public void validate(Map<UUID, Boolean> currentRunEvidence, Set<String> observedServices) {
        validate(currentRunEvidence, observedServices, Map.of());
    }

    public void validate(
            Map<UUID, Boolean> currentRunEvidence,
            Set<String> observedServices,
            Map<UUID, Set<String>> evidenceTraces) {
        for (var source : suspectedSources) {
            checkReferences(source.evidenceIds(), currentRunEvidence);
            if (!observedServices.contains(source.service()))
                throw failure("REPORT_SERVICE_INVALID", "疑似来源未获观测支持");
            if (source.evidenceIds().stream()
                    .noneMatch(id -> Boolean.TRUE.equals(currentRunEvidence.get(id))))
                throw failure("REPORT_SUPPORT_MISSING", "疑似来源不能仅引用空查询");
        }
        for (var trace : relatedTraces) {
            checkReferences(trace.evidenceIds(), currentRunEvidence);
            if (trace.evidenceIds().stream()
                    .noneMatch(
                            id ->
                                    evidenceTraces
                                            .getOrDefault(id, Set.of())
                                            .contains(trace.traceId())))
                throw failure("REPORT_TRACE_INVALID", "调用链标识不在所引证据中");
        }
        if (!observedServices.containsAll(affectedServices)) {
            throw failure("REPORT_SERVICE_INVALID", "报告包含未获观测支持的服务");
        }
        for (Observation observation : observations)
            checkReferences(observation.evidenceIds(), currentRunEvidence);
        if (verdict == Verdict.NO_ANOMALY_OBSERVED
                && observations.stream()
                        .flatMap(observation -> observation.evidenceIds().stream())
                        .noneMatch(id -> Boolean.TRUE.equals(currentRunEvidence.get(id)))) {
            throw failure("REPORT_SUPPORT_MISSING", "未观测到异常结论至少须引用一项非空观测");
        }
        for (Hypothesis cause : causes) {
            checkReferences(cause.evidenceIds(), currentRunEvidence);
            if (cause.evidenceIds().stream()
                    .noneMatch(id -> Boolean.TRUE.equals(currentRunEvidence.get(id)))) {
                throw failure("REPORT_SUPPORT_MISSING", "候选原因不能仅引用空查询结果");
            }
        }
    }

    /** Every evidence id referenced anywhere in the report; all must exist in this run. */
    public List<UUID> allEvidenceIds() {
        var ids = new ArrayList<UUID>();
        causes.forEach(cause -> ids.addAll(cause.evidenceIds()));
        observations.forEach(observation -> ids.addAll(observation.evidenceIds()));
        suspectedSources.forEach(source -> ids.addAll(source.evidenceIds()));
        relatedTraces.forEach(trace -> ids.addAll(trace.evidenceIds()));
        return List.copyOf(ids);
    }

    private static void checkReferences(List<UUID> ids, Map<UUID, Boolean> evidence) {
        // allMatch, not anyMatch: one foreign or missing id invalidates the whole report.
        if (!ids.stream().allMatch(evidence::containsKey)) {
            throw failure("REPORT_REFERENCE_INVALID", "证据引用不属于当前运行");
        }
    }

    private static List<UUID> references(List<UUID> values) {
        var result = bounded(values);
        if (result.isEmpty()) throw invalid();
        return result;
    }

    private static String text(String value) {
        if (value == null || value.isBlank() || value.length() > 2000) throw invalid();
        return value;
    }

    private static List<String> texts(List<String> values) {
        var result = bounded(values);
        result.forEach(DiagnosticReport::text);
        return result;
    }

    private static <T> List<T> bounded(List<T> values) {
        if (values == null
                || values.size() > 50
                || values.stream().anyMatch(value -> value == null)) throw invalid();
        return List.copyOf(values);
    }

    private static BusinessException invalid() {
        return failure("REPORT_INVALID", "报告结构缺失或超过限制");
    }

    private static BusinessException failure(String code, String message) {
        return new BusinessException(code, message, HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
