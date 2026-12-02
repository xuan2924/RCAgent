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
    /** One Spring RestClient and one set of retry/circuit state for the whole application. */
    @Bean
    ModelTransport modelTransport(ModelProperties properties) {
        return new RestModelTransport(properties);
    }

    @Bean
    ModelGateway modelGateway(ModelProperties properties, ModelTransport transport) {
        return new ModelGateway(properties, transport);
    }

    @Bean
    DiagnosticExecutor diagnosticExecutor(
            AgentConfigurationService configuration,
            ModelProperties secrets,
            ModelGateway modelGateway,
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
            var model = new DeepSeekDiagnosticModel(secrets, settings, allowedTools, modelGateway, json);
            String prompt = settings.systemPrompt(allowedTools);
            var manifest = new java.util.LinkedHashMap<String, Object>();
            manifest.put("model", settings.model());
            if (secrets.backupConfigured())
                manifest.put("backupModel", secrets.backupModelOr(settings.model()));
            manifest.put("maxTokens", DeepSeekDiagnosticModel.MAX_OUTPUT_TOKENS);
            manifest.put("temperature", DeepSeekDiagnosticModel.TEMPERATURE);
            manifest.put("budget", settings.limits());
            manifest.put("hardCaps", secrets.caps());
            manifest.put("tools", new java.util.TreeSet<>(allowedTools));
            manifest.put("promptDigest", sha256(PromptAssembler.effectivePrompt(prompt)));
            if (ledger.manifest(task, run, json.valueToTree(manifest).toString(), scheduling.timeoutSeconds()) != 1)
                throw new io.rcagent.common.BusinessException(
                        "LEASE_LOST", "诊断运行已失去执行权限", org.springframework.http.HttpStatus.CONFLICT);
            var context =
                    new AnalysisContext(
                            new RunEvidence(task, run),
                            new RunBudget(settings.limits(), secrets.caps()),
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
