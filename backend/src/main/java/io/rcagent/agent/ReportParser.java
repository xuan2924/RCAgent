package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.Objects;

/** Strict single-report decoding plus the bounded repair decision; no loop or journal side effects. */
final class ReportParser {
    private final ObjectMapper json;

    ReportParser(ObjectMapper json) {
        this.json = Objects.requireNonNull(json);
    }

    DiagnosticReport parse(String content, RunEvidence evidence) {
        try {
            DiagnosticReport report =
                    json.readerFor(DiagnosticReport.class)
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                            .readValue(extractReportJson(content));
            if (report == null) throw failure("AGENT_REPORT_INVALID");
            evidence.validate(report);
            return report;
        } catch (JsonProcessingException e) {
            throw failure("AGENT_REPORT_INVALID");
        }
    }

    boolean repairAllowed(
            BusinessException failure,
            int repairs,
            int round,
            AgentLimits limits,
            RunBudget budget,
            boolean child) {
        return (failure.code().equals("AGENT_REPORT_INVALID")
                        || failure.code().startsWith("REPORT_"))
                && repairs == 0
                && round + 1 < limits.rounds()
                && budget.remainingModels(child) > 0
                && budget.reserveRepair();
    }

    static String extractReportJson(String content) {
        String text = content == null ? "" : content.strip();
        int newline = text.indexOf('\n');
        if (newline > 0
                && text.substring(0, newline).stripTrailing().equalsIgnoreCase("```json")
                && text.endsWith("\n```"))
            return text.substring(newline + 1, text.length() - 3).strip();
        return text;
    }

    private static BusinessException failure(String code) {
        return new BusinessException(
                code, "诊断未能在有效权限与资源限制内完成", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
