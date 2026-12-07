package io.rcagent.agent;

import io.rcagent.agent.model.ModelGateway;
import io.rcagent.agent.model.ModelProperties;
import io.rcagent.agent.tools.ToolPolicy;
import io.rcagent.agent.tools.LogDiagnosticTools;
import io.rcagent.agent.tools.MultiSignalDiagnosticTools;
import io.rcagent.agent.tools.KnowledgeDiagnosticTools;
import io.rcagent.agent.store.InvocationLedger;
import io.rcagent.agent.tools.AttachmentDiagnosticTools;
import io.rcagent.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProtocolReplayTest {
    @ParameterizedTest
    @ValueSource(strings={"multisignal","denied-retry"})
    void tenIndependentRunsAgreeWithTheProtocol(String name) throws Exception {
        var trace=ProtocolReplay.load(name);
        ProtocolReplay.Outcome first=null;
        for(int pass=0;pass<10;pass++) {
            var outcome=ProtocolReplay.replay(trace);
            if(pass==0) first=outcome; else assertThat(outcome).as("%s pass %d",name,pass+1).isEqualTo(first);
            assertThat(outcome.modelBudget()).isEqualTo(trace.rounds().size());
            assertThat(outcome.toolBudget()).isEqualTo(2);
            assertThat(outcome.ledger()).extracting(ProtocolReplay.Receipt::usage).containsExactlyElementsOf(trace.rounds().stream().map(ProtocolReplay.Round::usage).toList());
            assertThat(outcome.ledger().getLast().mode()).isEqualTo("REPORT_ONLY");
            if(name.equals("multisignal")) {
                assertThat(outcome.executed()).containsExactlyInAnyOrder("query_logs:c0","compare_metric_baseline:c1");
                assertThat(outcome.denials()).isEmpty();
                assertThat(outcome.ledger()).allMatch(r->r.state().equals("COMPLETED"));
                assertThat(outcome.evidence()).hasSize(2);
                assertThat(outcome.evidence().getLast().scope().baselineStart()).isEqualTo("2026-01-01T01:00:00Z");
                assertThat(outcome.report()).contains("CANDIDATES","{{evidence:0}}","{{evidence:1}}");
            } else {
                assertThat(outcome.executed()).containsExactly("query_logs:safe");
                assertThat(outcome.denials()).containsExactly("query_logs: TOOL_GUARDRAIL_DENIED");
                assertThat(outcome.evidence()).hasSize(1).allMatch(e->!e.observed());
                assertThat(outcome.ledger()).extracting(ProtocolReplay.Receipt::state).containsExactly("COMPLETED","USAGE_UNKNOWN","COMPLETED");
                assertThat(outcome.report()).contains("INSUFFICIENT_EVIDENCE");
            }
        }
    }

    @ParameterizedTest @ValueSource(strings={"api_key","reasoning_content","thinking","authorization"})
    void rejectsNestedSensitiveFieldsBeforeExecutingTrace(String field) {
        var document=ProtocolReplay.JSON.valueToTree(Map.of("rounds",List.of(Map.of(field,"synthetic"))));
        assertThatThrownBy(()->ProtocolReplay.validateSanitized(document)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void unconfiguredProductionFactoryCannotSelectAReplay() {
        var configuration=mock(AgentSettingsService.class); when(configuration.settings()).thenReturn(AgentSettings.defaults());
        var policies=mock(ToolPolicyService.class); when(policies.settings()).thenReturn(ToolPolicy.defaults());
        var ledger=mock(InvocationLedger.class); var attachments=mock(AttachmentDiagnosticTools.class);
        var properties=ModelProperties.of("https://model.invalid","");
        var gateway=new ModelGateway(properties,(endpoint,request)->{throw new AssertionError("no model call without a key");});
        var executor=new AgentWiring().diagnosticExecutor(configuration,properties,gateway,
                mock(LogDiagnosticTools.class),mock(MultiSignalDiagnosticTools.class),
                mock(io.rcagent.agent.tools.ChangeEventDiagnosticTools.class),
                mock(KnowledgeDiagnosticTools.class),mock(AgentJournal.class),ProtocolReplay.JSON,
                policies,ledger,attachments,mock(io.rcagent.attachment.AttachmentService.class));
        assertThatThrownBy(()->executor.execute(UUID.randomUUID(),UUID.randomUUID())).isInstanceOf(BusinessException.class).extracting("code").isEqualTo("DIAGNOSTICS_NOT_CONFIGURED");
        verifyNoInteractions(ledger,attachments);
    }
}
