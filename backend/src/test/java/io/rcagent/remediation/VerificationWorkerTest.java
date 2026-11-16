package io.rcagent.remediation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class VerificationWorkerTest {
    final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    final VerificationMapper mapper=mock(VerificationMapper.class);
    final RecoveryObservation query=mock(RecoveryObservation.class);
    final VerificationProperties config=new VerificationProperties(60,20,5,5,.05,1,.8);
    final UUID task=UUID.randomUUID(),action=UUID.randomUUID(),epoch=UUID.randomUUID();
    final Instant applied=Instant.parse("2026-01-01T00:00:00Z");
    @Test void registrationUsesReceiptTimeNotWorkerRestartTimeAndQueriesOnlyAfterStorageClaim() throws Exception {
        var state=new MockControl.State(epoch,2,MockControl.Phase.NORMAL,applied);
        var receipt=new MockControl.Receipt(action,state,state,true,false);
        when(mapper.unregistered()).thenReturn(List.of(new RemediationMapper.Row(action,task,UUID.randomUUID(),"RESTORE_MOCK_OUTPUT","mock-orders",epoch,1,"APPLIED","admin",applied,applied,json.writeValueAsString(receipt),null)));
        var now=new java.util.concurrent.atomic.AtomicReference<>(applied.plusSeconds(84));
        var row=new VerificationMapper.Row(action,task,epoch,2,applied.plusSeconds(5),applied.plusSeconds(65),applied.plusSeconds(85),json.writeValueAsString(config),"CHECKING",null,null,null,null);
        when(mapper.claim(any())).thenAnswer(invocation -> now.get().isBefore(row.evaluateAfter())?List.of():List.of(row));
        var worker=new VerificationWorker(mapper,query,config,json);
        worker.tick(); verifyNoInteractions(query);
        verify(mapper).insert(action,task,epoch,2,applied.plusSeconds(5),applied.plusSeconds(65),applied.plusSeconds(85),json.writeValueAsString(config));
        // The storage clock crosses the ingestion grace; late-arriving observations are now queried in the original window.
        now.set(applied.plusSeconds(85));
        when(query.evaluate(any())).thenReturn(new RecoveryObservation.Result("SIMULATED_RECOVERED","OBSERVED_REQUESTS_AND_POOL_WITHIN_LIMITS",Map.of("pool.peakPending",0d)));
        worker.tick();
        verify(query).evaluate(argThat(scope -> scope.start().equals(applied.plusSeconds(5)) && scope.end().equals(applied.plusSeconds(65))));
        verify(mapper).finish(eq(action),any(),eq("SIMULATED_RECOVERED"),eq("OBSERVED_REQUESTS_AND_POOL_WITHIN_LIMITS"),contains("0.0"));
    }
    @Test void queryFailureBecomesInsufficientNotHealthyAndDoesNotCallSourceControl() throws Exception {
        when(mapper.unregistered()).thenReturn(List.of());
        when(mapper.claim(any())).thenReturn(List.of(new VerificationMapper.Row(action,task,epoch,2,applied,applied.plusSeconds(60),applied.plusSeconds(80),json.writeValueAsString(config),"CHECKING",null,null,null,null)));
        when(query.evaluate(any())).thenThrow(new IllegalStateException("not to be exposed"));
        new VerificationWorker(mapper,query,config,json).tick();
        verify(mapper).finish(eq(action),any(),eq("INSUFFICIENT_DATA"),eq("QUERY_OR_CONFIGURATION_FAILED"),eq("{}"));
    }
}
