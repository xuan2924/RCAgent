package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.task.TaskView;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ParameterRiskTest {
    final ApprovalStore store=mock(ApprovalStore.class);
    final TaskView task=new TaskView(UUID.randomUUID(),"err","orders",Instant.EPOCH,Instant.EPOCH.plusSeconds(7200),"RUNNING","admin",Instant.EPOCH,null);
    final UUID run=UUID.randomUUID();
    final ApprovalGate gate=new ApprovalGate(ToolPolicy.defaults(),store,new ObjectMapper());
    void check(String name,String args) { gate.authorize(task,run,new DiagnosticModel.Call("one",name,args),() -> {}); }
    @Test void retriesWithActualBoundedScanWithoutRequestOrWait() {
        String sub="\"end\":\"1970-01-01T01:00:00Z\"";
        for (String tool:List.of("query_logs","query_metrics","compare_metric_baseline","search_traces","query_topology","query_histogram_quantiles")) {
            assertThatThrownBy(() -> check(tool,"{}")).extracting("code").isEqualTo("TOOL_CONFIRMATION_REQUIRED");
            check(tool,"{"+sub+"}");
        }
        check("aggregate_log_patterns","{"+sub+",\"severity\":\"warn\"}");
        assertThatThrownBy(() -> check("aggregate_log_patterns","{"+sub+"}")).extracting("code").isEqualTo("TOOL_CONFIRMATION_REQUIRED");
        assertThatThrownBy(() -> check("query_logs","{"+sub+",\"offset\":2000}")).extracting("code").isEqualTo("TOOL_CONFIRMATION_REQUIRED");
        for (String tool:List.of("list_metrics","get_trace","read_evidence")) check(tool,"{}");
        assertThatThrownBy(() -> check("query_logs","{")).isInstanceOf(ApprovalGate.InvalidAutoParameters.class);
        var confirm=new ApprovalGate(new ToolPolicy(Map.of("query_logs",ToolPolicy.Decision.CONFIRM),120),store,new ObjectMapper());
        assertThatThrownBy(() -> confirm.authorize(task,run,new DiagnosticModel.Call("c","query_logs","{}"),() -> {})).extracting("code").isEqualTo("TOOL_CONFIRMATION_REQUIRED");
        assertThatThrownBy(() -> confirm.authorize(task,run,new DiagnosticModel.Call("c","query_logs","{"),() -> {})).isInstanceOf(ApprovalGate.InvalidAutoParameters.class);
        verifyNoInteractions(store);
    }
    @Test void defaultCapabilitiesAreReadOnlyAndPolicyCannotExpandThem() {
        var policy=ToolPolicy.defaults();
        var allowed=ToolDefinitions.effectiveTools(policy,false);
        assertThat(allowed).containsExactlyInAnyOrder("read_evidence","read_attachment","query_logs","aggregate_log_patterns","list_metrics","query_metrics","query_histogram_quantiles","compare_metric_baseline","search_traces","get_trace","query_topology");
        assertThat(AgentSettings.defaults().systemPrompt(allowed)).doesNotContain("delegate_roles","search_knowledge","审批");
        assertThat(ToolDefinitions.effectiveTools(policy,true)).contains("delegate_roles");
        assertThat(ToolDefinitions.effectiveTools(new ToolPolicy(Map.of("read_attachment",ToolPolicy.Decision.DENY,"query_logs",ToolPolicy.Decision.CONFIRM),120),false)).containsExactly("query_logs");
    }
}
