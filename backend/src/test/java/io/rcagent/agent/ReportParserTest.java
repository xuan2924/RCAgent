package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.Set;
import java.util.UUID;

class ReportParserTest {
    private final ObjectMapper json = new ObjectMapper();
    private final UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    private final UUID evidenceId = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final ReportParser parser = new ReportParser(json);

    private RunEvidence observedEvidence() {
        var evidence = new RunEvidence(task, run);
        evidence.saved(
                evidenceId,
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS", "connection wait timeout", true, Set.of("orders")));
        return evidence;
    }

    private String reportJson(UUID reference) {
        return """
                {"verdict":"CANDIDATES","summary":"连接压力","affectedServices":["orders"],
                 "causes":[{"description":"连接池压力","evidenceIds":["%s"]}],
                 "observations":[{"description":"连接等待超时","evidenceIds":["%s"]}],
                 "missingData":[],"uncertainties":[],"recommendations":[]}
                """
                .formatted(reference, reference);
    }

    @Test
    void parsesFencedReportAndValidatesReferencesAgainstRunEvidence() {
        DiagnosticReport report =
                parser.parse("```json\n" + reportJson(evidenceId) + "\n```", observedEvidence());

        assertThat(report.verdict()).isEqualTo(DiagnosticReport.Verdict.CANDIDATES);
        assertThat(report.summary()).isEqualTo("连接压力");
        assertThat(report.causes().getFirst().evidenceIds()).containsExactly(evidenceId);
        assertThat(report.observations().getFirst().evidenceIds()).containsExactly(evidenceId);
    }

    @Test
    void rejectsMalformedTrailingOrMissingJsonAsInvalidReport() {
        var evidence = observedEvidence();
        assertThatThrownBy(() -> parser.parse("{", evidence))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_REPORT_INVALID");
        assertThatThrownBy(() -> parser.parse(reportJson(evidenceId) + "\n trailing", evidence))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_REPORT_INVALID");
        assertThatThrownBy(() -> parser.parse(null, evidence))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_REPORT_INVALID");
    }

    @Test
    void propagatesReferenceValidationFailureForTheRepairPath() {
        assertThatThrownBy(
                        () -> parser.parse(reportJson(UUID.randomUUID()), observedEvidence()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_REFERENCE_INVALID");
    }

    @Test
    void repairIsAllowedOnceAndConsumesTheSharedRepairBudget() {
        var limits = new AgentLimits(3, 4, 60000, 16000);
        var budget = new RunBudget(limits);
        var invalid =
                new BusinessException(
                        "AGENT_REPORT_INVALID", "invalid", HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(parser.repairAllowed(invalid, 0, 0, limits, budget, false)).isTrue();
        assertThat(parser.repairAllowed(invalid, 0, 1, limits, budget, false)).isFalse();
        assertThat(parser.repairAllowed(invalid, 1, 1, limits, budget, false)).isFalse();
    }

    @Test
    void repairDecisionKeepsRoundModelAndFailureSemantics() {
        var limits = new AgentLimits(2, 4, 60000, 16000);
        var untouched = new RunBudget(limits);
        var invalid =
                new BusinessException(
                        "AGENT_REPORT_INVALID", "invalid", HttpStatus.UNPROCESSABLE_ENTITY);
        var unrelated =
                new BusinessException(
                        "AGENT_NO_QUERY", "no query", HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(parser.repairAllowed(unrelated, 0, 0, limits, untouched, false)).isFalse();
        assertThat(
                        parser.repairAllowed(
                                invalid, 0, 1, limits, new RunBudget(limits), false))
                .isFalse();
        var exhausted = new RunBudget(limits);
        exhausted.modelCall(false);
        exhausted.modelCall(false);
        assertThat(parser.repairAllowed(invalid, 0, 0, limits, exhausted, false)).isFalse();
        // The unrelated failure did not consume the single repair reservation.
        assertThat(parser.repairAllowed(invalid, 0, 0, limits, untouched, false)).isTrue();
    }

    @Test
    void reportPrefixedFailuresRemainRepairable() {
        var limits = new AgentLimits(3, 4, 60000, 16000);
        var invalid =
                new BusinessException(
                        "REPORT_INGESTION_LAGGING", "lagging", HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(parser.repairAllowed(invalid, 0, 0, limits, new RunBudget(limits), false))
                .isTrue();
    }
}
