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
            AgentMode mode,
            LogDiagnosticTools logs,
            MultiSignalDiagnosticTools observations,
            KnowledgeDiagnosticTools knowledge,
            AgentJournal journal,
            ObjectMapper json,
            ChildExecutions children,
            RoleExecutorPool roles,
            ToolPolicyService policies,
            ApprovalStore approvals,
            InvocationLedger ledger,
            io.rcagent.workspace.WorkspaceService workspace) {
        return (task, run) -> {
            journal.checkActive(task, run);
            var settings = configuration.settings();
            var policy = policies.settings();
            var authorization = new ApprovalGate(policy, approvals, json, workspace, mode.interactiveApproval());
            var allowedTools = ToolDefinitions.effectiveTools(policy, mode.allowDelegation());
            var model = new DeepSeekDiagnosticModel(secrets, settings, allowedTools);
            String prompt=settings.systemPrompt(allowedTools);
            ledger.manifest(task,run,json.valueToTree(java.util.Map.of("model",settings.model(),"maxTokens",4096,"temperature",0.1,"budget",settings.limits(),"tools",new java.util.TreeSet<>(allowedTools),"promptDigest",sha256(DiagnosticRuntime.effectivePrompt(prompt)))).toString());
            var context =
                    new AnalysisContext(
                            new RunEvidence(task, run),
                            new RunBudget(settings.limits()),
                            allowedTools,
                            false,
                            "");
            var workspaceTool = workspace.tool(task, run);
            DiagnosticTools noDelegation =
                    (scope, call, active) -> {
                        throw new io.rcagent.common.BusinessException(
                                "AGENT_TOOL_DENIED",
                                "子角色不能委派",
                                org.springframework.http.HttpStatus.FORBIDDEN);
                    };
            var scopedTools =
                    new DiagnosticToolDispatcher(
                            logs, observations, knowledge, workspaceTool, noDelegation);
            var delegation =
                    new RoleDelegations(
                            task,
                            run,
                            settings,
                            context,
                            scopedTools,
                            journal,
                            children,
                            roles,
                            (role, allowed) ->
                                    new DeepSeekDiagnosticModel(secrets, settings, allowed),
                            json,
                            authorization);
            var tools =
                    new DiagnosticToolDispatcher(
                            logs, observations, knowledge, workspaceTool, delegation);
            try {
                new DiagnosticRuntime(
                                model,
                                tools,
                                journal,
                                json,
                                settings.limits(),
                                prompt,
                                authorization)
                        .execute(task, run, context);
            } finally {
                workspace.cleanup(task, run);
            }
        };
    }
}
