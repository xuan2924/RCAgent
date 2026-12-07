package io.rcagent.agent;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Structured scorecard for the operator-run real-model ablation. The five headline metrics are
 * computed from journal/ledger facts, never from an expected answer. Markdown is for humans; JSON is
 * for diffing runs. Both carry the same numbers.
 */
final class EvalScorecard {
    record CaseResult(
            String id,
            String expectedVerdict,
            String verdict,
            String topCause,
            boolean verdictMatched,
            boolean rootCauseCorrect,
            boolean grounded,
            int rounds,
            long tokens,
            double costUsd,
            double latencyMs,
            int interceptedReports,
            String error) {}

    record VariantResult(
            String name,
            boolean prefetch,
            boolean changeSignals,
            boolean knowledge,
            List<CaseResult> cases) {
        double rootCauseAccuracy() {
            return ratio(cases.stream().filter(CaseResult::rootCauseCorrect).count(), cases.size());
        }

        double evidenceGroundingRate() {
            return ratio(cases.stream().filter(CaseResult::grounded).count(), cases.size());
        }

        double hallucinationInterceptionRate() {
            long rejected =
                    cases.stream().mapToLong(CaseResult::interceptedReports).sum();
            long accepted = cases.stream().filter(result -> result.error() == null).count();
            return ratio(rejected, rejected + accepted);
        }

        double avgRounds() {
            return cases.stream().mapToInt(CaseResult::rounds).average().orElse(0);
        }

        double avgTokens() {
            return cases.stream().mapToLong(CaseResult::tokens).average().orElse(0);
        }

        double avgCostUsd() {
            return cases.stream().mapToDouble(CaseResult::costUsd).average().orElse(0);
        }

        double latencyP50Ms() {
            return percentile(0.50);
        }

        double latencyP95Ms() {
            return percentile(0.95);
        }

        private double percentile(double fraction) {
            var values =
                    cases.stream()
                            .map(CaseResult::latencyMs)
                            .sorted(Comparator.naturalOrder())
                            .toList();
            if (values.isEmpty()) return 0;
            int index = (int) Math.ceil(fraction * values.size()) - 1;
            return values.get(Math.max(0, Math.min(values.size() - 1, index)));
        }
    }

    private EvalScorecard() {}

    static VariantResult aggregate(
            String name,
            boolean prefetch,
            boolean changeSignals,
            boolean knowledge,
            List<CaseResult> cases) {
        return new VariantResult(name, prefetch, changeSignals, knowledge, List.copyOf(cases));
    }

    static String json(List<VariantResult> variants, int caseCount, String model) {
        var out = new StringBuilder();
        out.append("{\n");
        out.append("  \"mode\": \"real-model-ablation\",\n");
        out.append("  \"model\": ").append(quote(model)).append(",\n");
        out.append("  \"caseCount\": ").append(caseCount).append(",\n");
        out.append("  \"variants\": [\n");
        for (int index = 0; index < variants.size(); index++) {
            VariantResult variant = variants.get(index);
            out.append("    {\n");
            out.append("      \"name\": ").append(quote(variant.name())).append(",\n");
            out.append("      \"prefetch\": ").append(variant.prefetch()).append(",\n");
            out.append("      \"changeSignals\": ").append(variant.changeSignals()).append(",\n");
            out.append("      \"knowledge\": ").append(variant.knowledge()).append(",\n");
            out.append("      \"metrics\": {\n");
            out.append("        \"rootCauseAccuracy\": ").append(round(variant.rootCauseAccuracy())).append(",\n");
            out.append("        \"evidenceGroundingRate\": ").append(round(variant.evidenceGroundingRate())).append(",\n");
            out.append("        \"hallucinationInterceptionRate\": ").append(round(variant.hallucinationInterceptionRate())).append(",\n");
            out.append("        \"avgRounds\": ").append(round(variant.avgRounds())).append(",\n");
            out.append("        \"avgTokens\": ").append(round(variant.avgTokens())).append(",\n");
            out.append("        \"avgCostUsd\": ").append(round(variant.avgCostUsd())).append(",\n");
            out.append("        \"latencyP50Ms\": ").append(round(variant.latencyP50Ms())).append(",\n");
            out.append("        \"latencyP95Ms\": ").append(round(variant.latencyP95Ms())).append("\n");
            out.append("      },\n");
            out.append("      \"cases\": [\n");
            for (int caseIndex = 0; caseIndex < variant.cases().size(); caseIndex++) {
                CaseResult result = variant.cases().get(caseIndex);
                out.append("        {")
                        .append("\"id\": ").append(quote(result.id())).append(", ")
                        .append("\"expectedVerdict\": ").append(quote(result.expectedVerdict())).append(", ")
                        .append("\"verdict\": ").append(quote(result.verdict())).append(", ")
                        .append("\"topCause\": ").append(quote(result.topCause())).append(", ")
                        .append("\"verdictMatched\": ").append(result.verdictMatched()).append(", ")
                        .append("\"rootCauseCorrect\": ").append(result.rootCauseCorrect()).append(", ")
                        .append("\"grounded\": ").append(result.grounded()).append(", ")
                        .append("\"rounds\": ").append(result.rounds()).append(", ")
                        .append("\"tokens\": ").append(result.tokens()).append(", ")
                        .append("\"costUsd\": ").append(round(result.costUsd())).append(", ")
                        .append("\"latencyMs\": ").append(round(result.latencyMs())).append(", ")
                        .append("\"interceptedReports\": ").append(result.interceptedReports()).append(", ")
                        .append("\"error\": ").append(result.error() == null ? "null" : quote(result.error()))
                        .append("}");
                out.append(caseIndex + 1 < variant.cases().size() ? ",\n" : "\n");
            }
            out.append("      ]\n");
            out.append("    }");
            out.append(index + 1 < variants.size() ? ",\n" : "\n");
        }
        out.append("  ]\n}\n");
        return out.toString();
    }

    static String markdown(List<VariantResult> variants, int caseCount, String model) {
        var out = new StringBuilder();
        out.append("# 离线 RCA 真模型消融评分卡\n\n");
        out.append("- 模式：真实模型消融（Baseline / Prefetch / Prefetch + 变更信号 + 中文分块 RAG）\n");
        out.append("- 模型：`").append(model).append("`\n");
        out.append("- 用例数：").append(caseCount).append("\n");
        out.append("- 指标口径：Top-1 根因命中由用例声明的关键词判定；证据合规率统计引用均可解析到本运行已读证据的报告；\n");
        out.append("  幻觉拦截率为被运行时报告校验拒绝的次数占（拒绝 + 成功报告）的比例；轮次、Token、成本与延迟来自本次运行账本。\n\n");
        out.append("| 变体 | Top-1 根因准确率 | 证据引用合规率 | 幻觉拦截率 | 平均轮次 | 平均 Token | 平均成本 USD | P50 ms | P95 ms |\n");
        out.append("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        for (VariantResult variant : variants) {
            out.append("| ").append(variant.name())
                    .append(" | ").append(percent(variant.rootCauseAccuracy()))
                    .append(" | ").append(percent(variant.evidenceGroundingRate()))
                    .append(" | ").append(percent(variant.hallucinationInterceptionRate()))
                    .append(" | ").append(round(variant.avgRounds()))
                    .append(" | ").append(round(variant.avgTokens()))
                    .append(" | ").append(round(variant.avgCostUsd()))
                    .append(" | ").append(round(variant.latencyP50Ms()))
                    .append(" | ").append(round(variant.latencyP95Ms()))
                    .append(" |\n");
        }
        out.append("\n## 逐用例结果\n\n");
        for (VariantResult variant : variants) {
            out.append("### ").append(variant.name()).append("\n\n");
            out.append("| 用例 | 期望结论 | 实际结论 | Top-1 原因 | 根因命中 | 证据合规 | 轮次 | Token | 延迟 ms | 错误 |\n");
            out.append("| :--- | :--- | :--- | :--- | :---: | :---: | ---: | ---: | ---: | :--- |\n");
            for (CaseResult result : variant.cases()) {
                out.append("| ").append(result.id())
                        .append(" | ").append(result.expectedVerdict())
                        .append(" | ").append(result.verdict())
                        .append(" | ").append(escape(result.topCause()))
                        .append(" | ").append(result.rootCauseCorrect() ? "是" : "否")
                        .append(" | ").append(result.grounded() ? "是" : "否")
                        .append(" | ").append(result.rounds())
                        .append(" | ").append(result.tokens())
                        .append(" | ").append(round(result.latencyMs()))
                        .append(" | ").append(result.error() == null ? "-" : escape(result.error()))
                        .append(" |\n");
            }
            out.append("\n");
        }
        return out.toString();
    }

    private static double ratio(long numerator, long denominator) {
        return denominator == 0 ? 0 : (double) numerator / denominator;
    }

    private static double round(double value) {
        return Math.round(value * 10_000d) / 10_000d;
    }

    private static String percent(double value) {
        return String.format(Locale.ROOT, "%.2f%%", value * 100);
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("|", "\\|").replace("\n", " ");
    }

    private static String quote(String text) {
        if (text == null) return "null";
        return "\""
                + text.replace("\\", "\\\\")
                        .replace("\"", "\\\"")
                        .replace("\n", "\\n")
                        .replace("\r", "\\r")
                        .replace("\t", "\\t")
                + "\"";
    }
}
