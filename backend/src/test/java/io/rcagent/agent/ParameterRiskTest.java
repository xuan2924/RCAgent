package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.mockito.Mockito.*;

class ParameterRiskTest {
    @Test void deepPaginationRequiresFingerprintApprovalEvenUnderAutoPolicy() {
        var store=mock(ApprovalStore.class);
        var task=UUID.randomUUID(); var run=UUID.randomUUID(); var approval=UUID.randomUUID();
        when(store.request(eq(task),eq(run),eq("query_logs"),anyString(),anyString(),anyInt())).thenReturn(approval);
        when(store.consume(eq(task),eq(run),eq(approval),anyString())).thenReturn(ApprovalStore.State.CONSUMED);
        var gate=new ApprovalGate(ToolPolicy.defaults(),store,new ObjectMapper());
        gate.authorize(task,run,new DiagnosticModel.Call("one","query_logs","{}"),() -> {});
        verifyNoInteractions(store);
        gate.authorize(task,run,new DiagnosticModel.Call("two","query_logs","{\"offset\":2000}"),() -> {});
        verify(store).consume(eq(task),eq(run),eq(approval),anyString());
    }
}
