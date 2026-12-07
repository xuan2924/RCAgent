package io.rcagent.mock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.Instant;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers=MockController.class,properties={
        "rcagent.mock.collector-url=http://localhost:4318/",
        "rcagent.mock.ingestion-token=test-ingestion-token-not-a-real-secret",
        "rcagent.mock.control-token=test-control-token-not-a-real-secret",
        "rcagent.mock.interval-millis=1000","rcagent.mock.max-attempts=3","rcagent.mock.enabled=false"})
@Import(MockSecurity.class)
@EnableConfigurationProperties(MockProperties.class)
class MockSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean ScenarioControl control;
    @MockitoBean EmissionLoop emissions;
    @MockitoBean OutboundEventInbox outboundEvents;
    @MockitoBean ChangeEventPublisher changeEventPublisher;
    private static final String AUTH="Bearer test-control-token-not-a-real-secret";
    @org.junit.jupiter.api.AfterEach void noEmission() { verifyNoInteractions(emissions); }
    @Test void controlRequiresItsOwnCredentialAndNeverReturnsSecrets() throws Exception {
        mvc.perform(get("/api/mock/state")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/mock/state").header("Authorization","Bearer test-ingestion-token-not-a-real-secret")).andExpect(status().isUnauthorized());
        when(control.snapshot()).thenReturn(new ScenarioControl.State(UUID.randomUUID(),0,ScenarioControl.Phase.NORMAL,Instant.parse("2026-01-01T00:00:00Z")));
        mvc.perform(get("/api/mock/state").header("Authorization",AUTH)).andExpect(status().isOk())
                .andExpect(jsonPath("$.phase").value("NORMAL")).andExpect(jsonPath("$.controlToken").doesNotExist());
    }
    @Test void rejectsMissingRevisionUnknownStagesAndOversizedCommands() throws Exception {
        String prefix="{\"requestId\":\"00000000-0000-0000-0000-000000000001\",\"expectedEpoch\":\"00000000-0000-0000-0000-000000000002\",";
        mvc.perform(post("/api/mock/phase").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON).content(prefix+"\"phase\":\"NORMAL\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/mock/phase").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON).content(prefix+"\"expectedRevision\":0,\"phase\":\"KILL_DATABASE\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/mock/phase").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON).content("x".repeat(4097)))
                .andExpect(status().isPayloadTooLarge());
        verifyNoInteractions(control);
    }
    @Test void authenticatedChangeReturnsOnlyStageAcknowledgement() throws Exception {
        UUID epoch=UUID.randomUUID();
        var actual=new ScenarioControl(java.time.Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"),java.time.ZoneOffset.UTC),epoch);
        when(control.change(any())).thenAnswer(call -> actual.change(call.getArgument(0)));
        mvc.perform(post("/api/mock/phase").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"00000000-0000-0000-0000-000000000001\",\"expectedEpoch\":\""+epoch+"\",\"expectedRevision\":0,\"phase\":\"POOL_TIMEOUT\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.changed").value(true))
                .andExpect(jsonPath("$.currentState.revision").value(1)).andExpect(jsonPath("$.recovered").doesNotExist());
    }
    @Test void actionWebhookRequiresControlCredentialAndAValidFingerprint() throws Exception {
        UUID requestId=UUID.randomUUID();String fingerprint="a".repeat(64);
        String body="{\"requestId\":\""+requestId+"\",\"action\":\"EXPAND_DB_POOL\",\"fingerprint\":\""+fingerprint+"\",\"service\":\"mock-orders\",\"parameters\":{\"service\":\"mock-orders\"}}";
        mvc.perform(post("/api/mock/actions").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/mock/actions").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON)
                .content(body.replace(fingerprint,"not-a-fingerprint")))
                .andExpect(status().isBadRequest());
        when(control.applyAction(any())).thenReturn(new ScenarioControl.ActionReceipt(requestId,"APPLIED",ScenarioControl.Phase.NORMAL,1,true,false));
        mvc.perform(post("/api/mock/actions").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.requestId").value(requestId.toString()))
                .andExpect(jsonPath("$.status").value("APPLIED")).andExpect(jsonPath("$.replayed").value(false));
        verify(control).applyAction(any());
    }
    @Test void eventReceiverRequiresTheControlCredentialAndEchoesTheEventId() throws Exception {
        UUID eventId=UUID.randomUUID();
        String body="{\"eventId\":\""+eventId+"\",\"eventType\":\"REPORT_PUBLISHED\","
                +"\"aggregateType\":\"DIAGNOSIS_TASK\",\"aggregateId\":\"task\",\"payload\":{\"taskId\":\"task\"}}";
        mvc.perform(post("/api/mock/events").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        when(outboundEvents.accept(any())).thenReturn(new OutboundEventInbox.EventReceipt(eventId,"ACCEPTED",false));
        mvc.perform(post("/api/mock/events").header("Authorization",AUTH)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.replayed").value(false));
        verify(outboundEvents).accept(any());
    }

    @Test void eventReceiverAcceptsLargeReportBodiesButFixedControlCommandsStayBounded() throws Exception {
        String events="{\"eventId\":\"00000000-0000-0000-0000-000000000001\",\"eventType\":\"REPORT_PUBLISHED\","
                +"\"payload\":{\"note\":\""+"x".repeat(8000)+"\"}}";
        when(outboundEvents.accept(any())).thenReturn(new OutboundEventInbox.EventReceipt(
                UUID.fromString("00000000-0000-0000-0000-000000000001"),"ACCEPTED",false));
        mvc.perform(post("/api/mock/events").header("Authorization",AUTH)
                        .contentType(MediaType.APPLICATION_JSON).content(events))
                .andExpect(status().isOk());
        mvc.perform(post("/api/mock/phase").header("Authorization",AUTH)
                        .contentType(MediaType.APPLICATION_JSON).content("x".repeat(4097)))
                .andExpect(status().isPayloadTooLarge());
    }

    @Test void staleSourceReturnsConflictRatherThanSuccessfulRecovery() throws Exception {
        when(control.change(any())).thenThrow(new ScenarioControl.Conflict("STALE_SOURCE_EPOCH"));
        mvc.perform(post("/api/mock/phase").header("Authorization",AUTH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"00000000-0000-0000-0000-000000000001\",\"expectedEpoch\":\"00000000-0000-0000-0000-000000000002\",\"expectedRevision\":0,\"phase\":\"NORMAL\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_SOURCE_EPOCH"));
    }
}
