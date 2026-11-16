package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.task.DiagnosticExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AgentRuntimeConfiguration {
    @Bean
    DiagnosticExecutor diagnosticExecutor(AgentConfigurationService configuration, ModelProperties secrets,
                                         DiagnosticTools tools, AgentJournal journal, ObjectMapper json) {
        return (task, run) -> {
            journal.checkActive(task, run);
            var settings = configuration.settings();
            var model = new DeepSeekDiagnosticModel(secrets, settings);
            new DiagnosticRuntime(model, tools, journal, json, settings.limits(), settings.systemPrompt()).execute(task, run);
        };
    }
}
