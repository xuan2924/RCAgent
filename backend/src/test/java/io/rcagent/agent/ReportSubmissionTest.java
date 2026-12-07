package io.rcagent.agent;

import io.rcagent.agent.tools.DiagnosticTools;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

/** Native submit_report arguments: strict structure, then run-owned evidence validation. */
class ReportSubmissionTest {
    private final ObjectMapper json = new ObjectMapper();
    private final UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    private final UUID evidenceId = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final ReportSubmission reports = new ReportSubmission(json);

    private RunEvidence observedEvidence() {
        var evidence = new RunEvidence(task, run);
        evidence.saved(
                evidenceId,
                new DiagnosticTools.Result(
                        "CLICKHOUSE_LOGS", "connection wait timeout", true, Set.of("orders")));
        evidence.viewed(evidenceId);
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
    void parsesStructuredArgumentsAndValidatesRunOwnedReferences() {
        DiagnosticReport report = reports.parse(reportJson(evidenceId), observedEvidence());
        assertThat(report.verdict()).isEqualTo(DiagnosticReport.Verdict.CANDIDATES);
        assertThat(report.causes().getFirst().evidenceIds()).containsExactly(evidenceId);
    }

    @Test
    void rejectsMalformedUnknownOrTrailingStructureAsInvalidReport() {
        var evidence = observedEvidence();
        for (String arguments :
                new String[] {
                    "{",
                    reportJson(evidenceId) + " trailing",
                    "{\"verdict\":\"CANDIDATES\",\"summary\":\"x\",\"path\":\"/etc/passwd\"}"
                }) {
            assertThatThrownBy(() -> reports.parse(arguments, evidence))
                    .as(arguments)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.code()).isEqualTo("AGENT_REPORT_INVALID"));
        }
        assertThatThrownBy(() -> reports.parse(null, evidence))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo("AGENT_REPORT_INVALID"));
    }

    @Test
    void everyReferencedEvidenceMustBelongToThisRun() {
        assertThatThrownBy(
                        () -> reports.parse(reportJson(UUID.randomUUID()), observedEvidence()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo("REPORT_REFERENCE_INVALID"));
    }

    @Test
    void acceptedSubmissionsCarryNoRepairFeedback() {
        var outcome =
                reports.submit(
                        reportJson(evidenceId),
                        observedEvidence(),
                        new ReportSubmission.RepairBudget(1, 3, 2, null));
        assertThat(outcome.accepted()).isTrue();
        assertThat(outcome.report().verdict()).isEqualTo(DiagnosticReport.Verdict.CANDIDATES);
        assertThat(outcome.failure()).isNull();
        assertThat(outcome.feedback()).isNull();
        assertThat(outcome.repair()).isFalse();
    }

    @Test
    void recoverableRejectionsReturnStructuredFeedbackAndTheBudgetDecision() {
        var outcome =
                reports.submit(
                        "{",
                        observedEvidence(),
                        new ReportSubmission.RepairBudget(1, 3, 2, null));

        assertThat(outcome.accepted()).isFalse();
        assertThat(outcome.failure().code()).isEqualTo("AGENT_REPORT_INVALID");
        assertThat(outcome.repair()).isTrue();
        assertThat(outcome.feedback())
                .contains("\"status\":\"REPORT_REJECTED\"", "\"errorCode\":\"AGENT_REPORT_INVALID\"",
                        "\"evidenceIndex\"", "submit_report");
    }

    @Test
    void repairBudgetRequiresRemainingRoundsModelsAndNoHardCap() {
        assertThat(new ReportSubmission.RepairBudget(1, 3, 2, null).canRepair()).isTrue();
        assertThat(new ReportSubmission.RepairBudget(3, 3, 2, null).canRepair())
                .as("no rounds remain")
                .isFalse();
        assertThat(new ReportSubmission.RepairBudget(1, 3, 0, null).canRepair())
                .as("no model calls remain")
                .isFalse();
        assertThat(new ReportSubmission.RepairBudget(1, 3, 2, "AGENT_TOKEN_BUDGET").canRepair())
                .as("a reached hard cap stops the run instead of repairing")
                .isFalse();
    }

    @Test
    void aReachedHardCapWinsOverTheReportFailure() {
        var reportFailure =
                new BusinessException(
                        "AGENT_REPORT_INVALID", "invalid", org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY);
        var budget = new ReportSubmission.RepairBudget(3, 3, 0, "AGENT_TOKEN_BUDGET");
        assertThat(budget.terminalFailure(reportFailure).code()).isEqualTo("AGENT_TOKEN_BUDGET");
        assertThat(new ReportSubmission.RepairBudget(3, 3, 0, null).terminalFailure(reportFailure))
                .isSameAs(reportFailure);
    }
}
