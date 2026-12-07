package io.rcagent.agent;

import io.rcagent.agent.tools.DiagnosticTools;
import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.*;

class DiagnosticReportTest {
    @org.junit.jupiter.api.Test
    void legacyRecommendationsRemainReadableButNewPublicationRequiresStructure() throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var legacy =
                json.readValue(
                        "{\"action\":\"inspect\",\"risk\":\"read only\"}",
                        DiagnosticReport.Recommendation.class);
        assertThat(legacy.structured()).isFalse();
        var current =
                new DiagnosticReport.Recommendation(
                        "inspect",
                        "read only",
                        "mock-orders",
                        List.of("review observations"),
                        List.of(),
                        List.of("source is mock"),
                        "no mutation");
        assertThat(current.structured()).isTrue();
        assertThat(
                        json.readValue(
                                json.writeValueAsString(current),
                                DiagnosticReport.Recommendation.class))
                .isEqualTo(current);
    }

    private final UUID evidence = UUID.randomUUID();

    private DiagnosticReport report(
            DiagnosticReport.Verdict verdict,
            List<DiagnosticReport.Hypothesis> causes,
            List<DiagnosticReport.Observation> observations,
            List<String> missing) {
        return new DiagnosticReport(
                verdict,
                "请求失败，需要继续检查",
                List.of("orders"),
                causes,
                observations,
                missing,
                List.of("相关不等于因果"),
                List.of(new DiagnosticReport.Recommendation(
                        "检查连接池配置", "不要直接重启服务", null, null, null, null, null)));
    }

    private DiagnosticReport candidate(UUID id) {
        return report(
                DiagnosticReport.Verdict.CANDIDATES,
                List.of(new DiagnosticReport.Hypothesis("连接池压力", List.of(id))),
                List.of(new DiagnosticReport.Observation("查询发现连接等待超时", List.of(id))),
                List.of("观测覆盖未知"));
    }

    @Test
    void anotherUncitedObservationCannotJustifySuspectedSource() {
        var ledger = new RunEvidence(UUID.randomUUID(), UUID.randomUUID());
        ledger.saved(evidence, new DiagnosticTools.Result("CLICKHOUSE_LOGS", "orders", true, Set.of("orders")));
        ledger.saved(UUID.randomUUID(), new DiagnosticTools.Result("CLICKHOUSE_LOGS", "payments", true, Set.of("payments")));
        ledger.viewed(evidence);
        var base = candidate(evidence);
        var result = new DiagnosticReport(base.verdict(), base.summary(), base.affectedServices(), base.causes(), base.observations(), base.missingData(), base.uncertainties(), List.of(),
                List.of(new DiagnosticReport.SuspectedSource("payments", List.of(evidence))), List.of());
        assertThatThrownBy(() -> ledger.validate(result)).extracting("code").isEqualTo("REPORT_SERVICE_INVALID");
    }

    @Test
    void acceptsCurrentRunEvidenceWithoutClaimingCausalVerification() {
        assertThatCode(() -> candidate(evidence).validate(Map.of(evidence, true), Set.of("orders")))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsUnknownOrOtherRunReferences() {
        assertThatThrownBy(
                        () ->
                                candidate(UUID.randomUUID())
                                        .validate(Map.of(evidence, true), Set.of("orders")))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_REFERENCE_INVALID");
    }

    @Test
    void emptyQueryCanExplainInsufficiencyButCannotSupportACause() {
        var insufficient =
                report(
                        DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                        List.of(),
                        List.of(new DiagnosticReport.Observation("指定窗口没有返回日志", List.of(evidence))),
                        List.of("窗口内日志缺失"));
        assertThatCode(() -> insufficient.validate(Map.of(evidence, false), Set.of("orders")))
                .doesNotThrowAnyException();
        assertThatThrownBy(
                        () ->
                                candidate(evidence)
                                        .validate(Map.of(evidence, false), Set.of("orders")))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_SUPPORT_MISSING");
    }

    @Test
    void cannotInventAnAffectedService() {
        assertThatThrownBy(
                        () ->
                                candidate(evidence)
                                        .validate(Map.of(evidence, true), Set.of("payments")))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_SERVICE_INVALID");
    }

    @Test
    void rejectsMalformedOrUnboundedReports() {
        assertThatThrownBy(() -> report(null, List.of(), List.of(), List.of()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                report(
                                        DiagnosticReport.Verdict.CANDIDATES,
                                        List.of(),
                                        List.of(),
                                        List.of()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () -> new DiagnosticReport.Observation("x".repeat(2001), List.of(evidence)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new DiagnosticReport.Hypothesis("推测", List.of()))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new DiagnosticReport.Recommendation("操作", " ", null, null, null, null, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void traceReferencesMustOccurInTheCitedCurrentRunEvidence() {
        String trace = "0123456789abcdef0123456789abcdef";
        var base = candidate(evidence);
        var report =
                new DiagnosticReport(
                        base.verdict(),
                        base.summary(),
                        base.affectedServices(),
                        base.causes(),
                        base.observations(),
                        base.missingData(),
                        base.uncertainties(),
                        base.recommendations(),
                        List.of(new DiagnosticReport.SuspectedSource("orders", List.of(evidence))),
                        List.of(new DiagnosticReport.RelatedTrace(trace, List.of(evidence))));
        assertThatCode(
                        () ->
                                report.validate(
                                        Map.of(evidence, true),
                                        Set.of("orders"),
                                        Map.of(evidence, Set.of(trace))))
                .doesNotThrowAnyException();
        assertThatThrownBy(
                        () -> report.validate(Map.of(evidence, true), Set.of("orders"), Map.of()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_TRACE_INVALID");
    }

    @Test
    void copiesListsAndAllowsExplicitUnableToDetermine() {
        var missing = new ArrayList<>(List.of("尚无可查询证据"));
        var report =
                report(
                        DiagnosticReport.Verdict.INSUFFICIENT_EVIDENCE,
                        List.of(),
                        List.of(),
                        missing);
        missing.clear();
        assertThat(report.missingData()).containsExactly("尚无可查询证据");
        assertThatCode(() -> report.validate(Map.of(), Set.of("orders")))
                .doesNotThrowAnyException();
    }
}
