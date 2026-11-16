package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.task.DiagnosticExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AgentRuntimeConfiguration {
    @Bean
    DiagnosticExecutor diagnosticExecutor(AgentConfigurationService configuration, ModelProperties secrets,
                                         DiagnosticTools tools, AgentJournal journal, ObjectMapper json,
                                         ChildExecutions children, RoleExecutorPool roles, ToolPolicyService policies, ApprovalStore approvals,
                                         io.rcagent.workspace.WorkspaceService workspace) {
        return (task, run) -> {
            journal.checkActive(task, run);
            var settings = configuration.settings();
            var authorization = new ApprovalGate(policies.settings(), approvals, json);
            var model = new DeepSeekDiagnosticModel(secrets, settings);
            var context = new AnalysisContext(new RunEvidence(task, run), new RunBudget(settings.limits()), DiagnosticToolSpecifications.rootNames(), false, "");
            var scopedTools = workspace.wrap(task, run, tools);
            var delegation = new RoleDelegations(task, run, settings, context, scopedTools, journal, children, roles,
                (role, allowed) -> new DeepSeekDiagnosticModel(secrets, settings, allowed), json, authorization);
            try { new DiagnosticRuntime(model, delegation, journal, json, settings.limits(), settings.systemPrompt(), authorization).execute(task, run, context); }
            finally { workspace.cleanup(task, run); }
        };
    }
}
