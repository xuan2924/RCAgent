package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.task.DiagnosticExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AgentRuntimeConfiguration {
    @Bean
    DiagnosticExecutor diagnosticExecutor(
            AgentConfigurationService configuration,
            ModelProperties secrets,
            LogDiagnosticTools logs,
            MultiSignalDiagnosticTools observations,
            KnowledgeDiagnosticTools knowledge,
            AgentJournal journal,
            ObjectMapper json,
            ChildExecutions children,
            RoleExecutorPool roles,
            ToolPolicyService policies,
            ApprovalStore approvals,
            io.rcagent.workspace.WorkspaceService workspace) {
        return (task, run) -> {
            journal.checkActive(task, run);
            var settings = configuration.settings();
            var policy = policies.settings();
            var authorization = new ApprovalGate(policy, approvals, json, workspace);
            var allowedTools =
                    ToolDefinitions.rootNames(workspace.isEnabled()).stream()
                            .filter(name -> policy.decision(name) != ToolPolicy.Decision.DENY)
                            .collect(java.util.stream.Collectors.toUnmodifiableSet());
            var model = new DeepSeekDiagnosticModel(secrets, settings, allowedTools);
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
                                settings.systemPrompt(),
                                authorization)
                        .execute(task, run, context);
            } finally {
                workspace.cleanup(task, run);
            }
        };
    }
}
