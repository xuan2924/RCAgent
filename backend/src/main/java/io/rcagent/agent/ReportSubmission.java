package io.rcagent.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.Objects;

/**
 * Decodes structured {@code submit_report} arguments. There is no text extraction or regex repair:
 * the model must use the native tool, and malformed structure is feedback with
 * {@code AGENT_REPORT_INVALID} while report-content validation keeps its own codes.
 */
final class ReportSubmission {
    private final ObjectMapper json;

    ReportSubmission(ObjectMapper json) {
        this.json = Objects.requireNonNull(json);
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

    private static BusinessException invalid() {
        return new BusinessException(
                "AGENT_REPORT_INVALID", "报告结构无效；仅通过 submit_report 提交", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
