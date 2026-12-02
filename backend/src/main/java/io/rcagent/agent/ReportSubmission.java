package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.LinkedHashMap;
import java.util.Objects;

/**
 * Decodes structured {@code submit_report} arguments and owns the report repair protocol: strict
 * structure, run-owned evidence validation, structured rejection feedback and the remaining-budget
 * decision. Ticket 24's earlier text-extraction {@code ReportParser} was superseded by ticket 13 /
 * ADR 0024, so there is no free-text extraction or regex repair here; malformed structure is
 * feedback with {@code AGENT_REPORT_INVALID} while report-content validation keeps its own codes.
 */
final class ReportSubmission {
    private final ObjectMapper json;

    ReportSubmission(ObjectMapper json) {
        this.json = Objects.requireNonNull(json);
    }

    /** Loop and budget state that decides whether a rejected report may be repaired and retried. */
    record RepairBudget(int submittedRound, int rounds, int remainingModels, String capReached) {
        boolean canRepair() {
            return capReached == null && submittedRound < rounds && remainingModels > 0;
        }

        /** A reached hard cap wins over the report failure, exactly as the run-level stop does. */
        BusinessException terminalFailure(BusinessException failure) {
            return capReached == null ? failure : AgentSupport.failure(capReached);
        }
    }

    /** A validated report, or the structured rejection plus whether another submission is possible. */
    record Submission(
            DiagnosticReport report, BusinessException failure, String feedback, boolean repair) {
        boolean accepted() {
            return report != null;
        }

        BusinessException terminalFailure(RepairBudget budget) {
            return budget.terminalFailure(failure);
        }
    }

    Submission submit(String arguments, RunEvidence evidence, RepairBudget budget) {
        try {
            return new Submission(parse(arguments, evidence), null, null, false);
        } catch (BusinessException invalid) {
            if (AgentSupport.fatal(invalid.code())) throw invalid;
            return new Submission(
                    null,
                    invalid,
                    feedback(
                            invalid.code(),
                            "报告未保存；按结构修正后重新调用 submit_report。",
                            evidence),
                    budget.canRepair());
        }
    }

    DiagnosticReport parse(String arguments, RunEvidence evidence) {
        if (arguments == null) throw invalid();
        DiagnosticReport report;
        try {
            report =
                    json.readerFor(DiagnosticReport.class)
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                            .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                            .readValue(arguments);
        } catch (JsonProcessingException e) {
            throw invalid();
        }
        if (report == null) throw invalid();
        evidence.validate(report);
        return report;
    }

    String feedback(String code, String message, RunEvidence evidence) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("status", "REPORT_REJECTED");
        payload.put("errorCode", code);
        payload.put("message", message);
        payload.put("evidenceIndex", PromptAssembler.evidenceIndex(evidence));
        payload.put("notice", "报告未保存。修正后重新调用 submit_report；每条 evidenceId 必须存在且属于本运行。");
        return AgentSupport.encode(json, payload);
    }

    private static BusinessException invalid() {
        return new BusinessException(
                "AGENT_REPORT_INVALID", "报告结构无效；仅通过 submit_report 提交", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
