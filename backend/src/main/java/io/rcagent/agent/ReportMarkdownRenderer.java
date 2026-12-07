package io.rcagent.agent;

import java.util.List;

/**
 * Renders a published diagnostic report as a clean Chinese retrospective. Evidence UUIDs and the
 * raw JSON envelope are deliberately omitted: they are meaningless in a knowledge runbook and
 * polluted retrieval before this renderer existed.
 */
public final class ReportMarkdownRenderer {
    private ReportMarkdownRenderer() {}

    public static String render(String title, DiagnosticReport report) {
        var markdown = new StringBuilder();
        markdown.append("# ").append(oneLine(title)).append("\n\n");
        markdown.append("## 结论\n\n").append(verdict(report.verdict())).append("\n\n");
        markdown.append(oneLine(report.summary())).append("\n\n");
        section(markdown, "影响服务", report.affectedServices());
        if (!report.causes().isEmpty()) {
            markdown.append("## 根因候选\n\n");
            for (var cause : report.causes())
                markdown.append("- ").append(oneLine(cause.description())).append('\n');
            markdown.append('\n');
        }
        if (!report.observations().isEmpty()) {
            markdown.append("## 关键观测\n\n");
            for (var observation : report.observations())
                markdown.append("- ").append(oneLine(observation.description())).append('\n');
            markdown.append('\n');
        }
        section(markdown, "缺失数据", report.missingData());
        section(markdown, "不确定性", report.uncertainties());
        if (!report.recommendations().isEmpty()) {
            markdown.append("## 排查与回滚预案\n\n");
            int index = 1;
            for (var recommendation : report.recommendations()) {
                markdown.append("### ").append(index++).append(". ").append(oneLine(recommendation.action())).append("\n\n");
                list(markdown, "目标", List.of(nullToEmpty(recommendation.target())));
                list(markdown, "风险", List.of(nullToEmpty(recommendation.risk())));
                list(markdown, "前置条件", recommendation.preconditions());
                markdown.append("- 步骤：\n");
                int step = 1;
                for (String value : recommendation.steps())
                    markdown.append("  ").append(step++).append(". ").append(oneLine(value)).append('\n');
                if (!recommendation.commandExamples().isEmpty()) {
                    markdown.append("- 命令示例（仅文本，不代表授权执行）：\n");
                    for (String command : recommendation.commandExamples())
                        markdown.append("  - `").append(oneLine(command)).append("`\n");
                }
                list(markdown, "回滚", List.of(nullToEmpty(recommendation.rollback())));
                markdown.append('\n');
            }
        }
        if (!report.relatedTraces().isEmpty()) {
            markdown.append("## 相关调用链\n\n");
            for (var trace : report.relatedTraces())
                markdown.append("- ").append(trace.traceId()).append('\n');
            markdown.append('\n');
        }
        markdown.append("> 本复盘由 RCaas 诊断报告自动生成；证据 UUID 已省略，完整证据请查看原诊断任务。\n");
        return markdown.toString();
    }

    private static void section(StringBuilder markdown, String heading, List<String> values) {
        if (values.isEmpty()) return;
        markdown.append("## ").append(heading).append("\n\n");
        for (String value : values) markdown.append("- ").append(oneLine(value)).append('\n');
        markdown.append('\n');
    }

    private static void list(StringBuilder markdown, String label, List<String> values) {
        if (values.isEmpty()) return;
        markdown.append("- ").append(label).append("：");
        if (values.size() == 1) {
            markdown.append(oneLine(values.getFirst())).append('\n');
            return;
        }
        markdown.append('\n');
        for (String value : values) markdown.append("  - ").append(oneLine(value)).append('\n');
    }

    private static String verdict(DiagnosticReport.Verdict verdict) {
        return switch (verdict) {
            case CANDIDATES -> "候选根因（尚非确定性结论）";
            case NO_ANOMALY_OBSERVED -> "所查窗口内未观测到异常";
            case INSUFFICIENT_EVIDENCE -> "证据不足，无法给出根因";
        };
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String oneLine(String value) {
        return value == null ? "" : value.replace('\r', ' ').replace('\n', ' ').strip();
    }
}
