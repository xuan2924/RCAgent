package io.rcagent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.task.TaskView;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.mockito.Mockito.*;

class ParameterRiskTest {
    @Test void deepPaginationAndBroadScansRequireFingerprintApprovalWhileBoundedReadsRunAuto() {
        var store=mock(ApprovalStore.class);
        var task=UUID.randomUUID(); var run=UUID.randomUUID(); var approval=UUID.randomUUID();
        when(store.request(eq(task),eq(run),anyString(),anyString(),anyString(),anyInt())).thenReturn(approval);
        when(store.consume(eq(task),eq(run),eq(approval),anyString())).thenReturn(ApprovalStore.State.CONSUMED);
        var gate=new ApprovalGate(ToolPolicy.defaults(),store,new ObjectMapper());
        var shortTask=new TaskView(task,"err","orders",Instant.EPOCH,Instant.EPOCH.plusSeconds(900),"RUNNING","admin",Instant.EPOCH,null);
        var longTask=new TaskView(task,"err","orders",Instant.EPOCH,Instant.EPOCH.plusSeconds(7200),"RUNNING","admin",Instant.EPOCH,null);

        gate.authorize(shortTask,run,new DiagnosticModel.Call("one","query_logs","{}"),() -> {});
        gate.authorize(shortTask,run,new DiagnosticModel.Call("two","aggregate_log_patterns","{\"severity\":\"ERROR\"}"),() -> {});
        gate.authorize(shortTask,run,new DiagnosticModel.Call("three","compare_metric_baseline","{\"name\":\"http.server.request.count\",\"kind\":\"COUNTER\"}"),() -> {});
        verifyNoInteractions(store);

        gate.authorize(shortTask,run,new DiagnosticModel.Call("four","query_logs","{\"offset\":2000}"),() -> {});
        gate.authorize(shortTask,run,new DiagnosticModel.Call("five","aggregate_log_patterns","{}"),() -> {});
        gate.authorize(longTask,run,new DiagnosticModel.Call("six","compare_metric_baseline","{\"name\":\"http.server.request.count\",\"kind\":\"COUNTER\"}"),() -> {});
        verify(store,times(3)).consume(eq(task),eq(run),eq(approval),anyString());
    }
}
