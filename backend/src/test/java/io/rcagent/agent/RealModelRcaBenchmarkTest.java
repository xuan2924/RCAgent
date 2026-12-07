package io.rcagent.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.rcagent.agent.model.DeepSeekDiagnosticModel;
import io.rcagent.agent.model.ModelGateway;
import io.rcagent.agent.model.ModelProperties;
import io.rcagent.agent.model.RestModelTransport;
import io.rcagent.agent.tools.ToolDefinitions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Operator-run real-model ablation. It never runs in CI: both an explicit authorization flag and a
 * model key must be injected. The deterministic suite is the CI gate; this suite exists to produce
 * a reproducible scorecard for the five headline metrics.
 *
 * <pre>
 * RCAGENT_EVAL_AUTHORIZED=yes \
 * RCAGENT_EVAL_MODEL_KEY=... \
 * mvn -B -f backend/pom.xml test -Dtest=RealModelRcaBenchmarkTest
 * </pre>
 *
 * Optional: RCAGENT_EVAL_MODEL_BASE_URL, RCAGENT_EVAL_MODEL, RCAGENT_EVAL_CASE_LIMIT,
 * RCAGENT_EVAL_OUTPUT_DIR. No credential is written to the scorecard or logs.
 */
@EnabledIfEnvironmentVariable(named = "RCAGENT_EVAL_AUTHORIZED", matches = "(?i)yes")
class RealModelRcaBenchmarkTest {
    @Test
    void realModelAblationProducesTheFiveMetricScorecard() throws Exception {
        String key = System.getenv("RCAGENT_EVAL_MODEL_KEY");
        assertThat(key)
                .as("inject RCAGENT_EVAL_MODEL_KEY together with RCAGENT_EVAL_AUTHORIZED=yes")
                .isNotBlank();
        String baseUrl = env("RCAGENT_EVAL_MODEL_BASE_URL", "https://api.deepseek.com");
        String modelName = env("RCAGENT_EVAL_MODEL", "deepseek-chat");
        List<EvalCase> cases = selectedCases();

        var baseline = run("baseline", false, false, false, cases, key, baseUrl, modelName);
        var prefetch = run("prefetch", true, false, false, cases, key, baseUrl, modelName);
        var full = run("full", true, true, true, cases, key, baseUrl, modelName);
        var variants = List.of(baseline, prefetch, full);

        Path directory = Path.of(env("RCAGENT_EVAL_OUTPUT_DIR", "../checks/eval/results"));
        Files.createDirectories(directory);
        String stamp =
                DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                        .withZone(ZoneOffset.UTC)
                        .format(Instant.now());
        Path json = directory.resolve("eval-" + stamp + ".json");
        Path markdown = directory.resolve("eval-" + stamp + ".md");
        Files.writeString(
                json,
                EvalScorecard.json(variants, cases.size(), modelName),
                StandardOpenOption.CREATE_NEW);
        Files.writeString(
                markdown,
                EvalScorecard.markdown(variants, cases.size(), modelName),
                StandardOpenOption.CREATE_NEW);

        assertThat(json)
                .exists()
                .content()
                .contains(
                        "rootCauseAccuracy",
                        "evidenceGroundingRate",
                        "avgRounds",
                        "avgTokens",
                        "latencyP95Ms");
        assertThat(markdown)
                .exists()
                .content()
                .contains(
                        "Top-1 根因准确率",
                        "证据引用合规率",
                        "幻觉拦截率",
                        "平均轮次",
                        "平均 Token",
                        "P95 ms");
        System.out.println(
                "eval scorecard written to "
                        + json.toAbsolutePath()
                        + " and "
                        + markdown.toAbsolutePath());
    }

    private EvalScorecard.VariantResult run(
            String name,
            boolean prefetch,
            boolean changeSignals,
            boolean knowledge,
            List<EvalCase> cases,
            String key,
            String baseUrl,
            String modelName) {
        var settings =
                new AgentSettings(modelName, AgentSettings.defaults().prompt(), AgentLimits.defaults());
        var properties = ModelProperties.of(baseUrl, key);
        var gateway = new ModelGateway(properties, new RestModelTransport(properties));
        Set<String> allowed = ToolDefinitions.rootNames();
        var model = new DeepSeekDiagnosticModel(properties, settings, allowed, gateway, ProtocolReplay.JSON);
        var limits = AgentLimits.defaults();
        var results = new ArrayList<EvalScorecard.CaseResult>();
        for (EvalCase benchmark : cases) {
            var budget = new RunBudget(limits, properties.caps(), properties.pricing(modelName));
            results.add(
                    EvalHarness.runCase(
                            benchmark,
                            model,
                            prefetch,
                            changeSignals,
                            knowledge,
                            limits,
                            budget));
        }
        return EvalScorecard.aggregate(name, prefetch, changeSignals, knowledge, results);
    }

    private static List<EvalCase> selectedCases() throws java.io.IOException {
        List<EvalCase> cases = EvalCase.loadAll();
        int limit = Integer.parseInt(env("RCAGENT_EVAL_CASE_LIMIT", "0"));
        return limit > 0 && limit < cases.size() ? cases.subList(0, limit) : cases;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
