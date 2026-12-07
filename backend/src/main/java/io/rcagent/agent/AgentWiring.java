package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.agent.model.ModelGateway;
import io.rcagent.agent.model.ModelProperties;
import io.rcagent.agent.model.ModelTransport;
import io.rcagent.agent.model.RestModelTransport;
import io.rcagent.agent.store.InvocationLedger;
import io.rcagent.agent.tools.AttachmentDiagnosticTools;
import io.rcagent.agent.tools.ChangeEventDiagnosticTools;
import io.rcagent.agent.tools.KnowledgeDiagnosticTools;
import io.rcagent.agent.tools.LogDiagnosticTools;
import io.rcagent.agent.tools.MultiSignalDiagnosticTools;
import io.rcagent.attachment.AttachmentService;
import io.rcagent.task.DiagnosticExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Spring wiring for the diagnosis runtime; the run itself lives in {@link DiagnosticRun}. */
@Configuration
public class AgentWiring {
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
            AgentSettingsService settingsService,
            ModelProperties secrets,
            ModelGateway modelGateway,
            LogDiagnosticTools logs,
            MultiSignalDiagnosticTools observations,
            ChangeEventDiagnosticTools changes,
            KnowledgeDiagnosticTools knowledge,
            AgentJournal journal,
            ObjectMapper json,
            ToolPolicyService policies,
            InvocationLedger ledger,
            AttachmentDiagnosticTools attachments,
            AttachmentService attachmentService) {
        return new DiagnosticRun(
                settingsService,
                secrets,
                modelGateway,
                logs,
                observations,
                changes,
                knowledge,
                journal,
                json,
                policies,
                ledger,
                attachments,
                attachmentService);
    }
}
