package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.task.DiagnosticExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AgentRuntimeConfiguration {
    private static String sha256(String text) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    @Bean
    DiagnosticExecutor diagnosticExecutor(
            AgentConfigurationService configuration,
            ModelProperties secrets,
            LogDiagnosticTools logs,
            MultiSignalDiagnosticTools observations,
            KnowledgeDiagnosticTools knowledge,
            AgentJournal journal,
            ObjectMapper json,
            ToolPolicyService policies,
            InvocationLedger ledger,
            io.rcagent.attachment.AttachmentDiagnosticTools attachments,
            io.rcagent.task.SchedulingProperties scheduling) {
        return (task, run) -> {
            journal.checkActive(task, run);
            var settings = configuration.settings();
            var policy = policies.settings();
            var authorization = new ReadOnlyGuardrail(policy, json);
            var allowedTools = ToolDefinitions.effectiveTools(policy);
            var model = new DeepSeekDiagnosticModel(secrets, settings, allowedTools);
            String prompt = settings.systemPrompt(allowedTools);
            if (ledger.manifest(task, run, json.valueToTree(java.util.Map.of("model", settings.model(), "maxTokens", 4096, "temperature", 0.1, "budget", settings.limits(), "tools", new java.util.TreeSet<>(allowedTools), "promptDigest", sha256(PromptAssembler.effectivePrompt(prompt)))).toString(), scheduling.timeoutSeconds()) != 1)
                throw new io.rcagent.common.BusinessException(
                        "LEASE_LOST", "诊断运行已失去执行权限", org.springframework.http.HttpStatus.CONFLICT);
            var context =
                    new AnalysisContext(
                            new RunEvidence(task, run),
                            new RunBudget(settings.limits()),
                            allowedTools);
            var tools =
                    new DiagnosticToolDispatcher(
                            logs, observations, knowledge, attachments);
            new DiagnosticRuntime(
                            model,
                            tools,
                            journal,
                            json,
                            settings.limits(),
                            prompt,
                            authorization,
                            true)
                    .execute(task, run, context);
        };
    }
}
