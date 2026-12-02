package io.rcagent.remediation;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.auth.SecurityConfig;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@WebMvcTest(
        controllers = RemediationApprovalController.class,
        properties = {
            "rcagent.auth.accounts[0].username=admin", "rcagent.auth.accounts[0].role=ADMIN",
            "rcagent.auth.accounts[0].password-hash=$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
        })
@Import(SecurityConfig.class)
class RemediationApprovalControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean RemediationApprovalService service;
    @MockitoBean RecoveryVerificationService verifications;

    final UUID task = UUID.randomUUID();
    final UUID id = UUID.randomUUID();
    final UUID run = UUID.randomUUID();
    final String fingerprint = "a".repeat(64);

    @Test
    void anOperatorCanRequestWithCsrfButCannotDecide() throws Exception {
        when(service.create(eq(task), any(), eq("operator")))
                .thenReturn(view("PENDING", "operator", null));
        String body =
                "{\"requestId\":\""
                        + id
                        + "\",\"action\":\"EXPAND_DB_POOL\",\"parameters\":{\"service\":\"orders\"}}";
        String base = "/api/tasks/" + task + "/remediation-requests";

        mvc.perform(post(base).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(base)
                                .with(user("operator").roles("OPERATOR"))
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(base)
                                .with(user("operator").roles("OPERATOR"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("PENDING"));
        verify(service).create(eq(task), any(), eq("operator"));

        String decision =
                "{\"decision\":\"APPROVE\",\"fingerprint\":\"" + fingerprint + "\"}";
        mvc.perform(
                        post(base + "/" + id + "/decision")
                                .with(user("operator").roles("OPERATOR"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(decision))
                .andExpect(status().isForbidden());
        verify(service, never()).decide(any(), any(), any(), any());
    }

    @Test
    void onlyAnApproverCanDecideAndCsrfIsRequired() throws Exception {
        when(service.decide(eq(task), eq(id), any(), eq("approver")))
                .thenReturn(view("DISPATCHED", "operator", "approver"));
        String path = "/api/tasks/" + task + "/remediation-requests/" + id + "/decision";
        String body =
                "{\"decision\":\"APPROVE\",\"fingerprint\":\"" + fingerprint + "\"}";

        mvc.perform(
                        post(path)
                                .with(user("approver").roles("APPROVER"))
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(path)
                                .with(user("viewer").roles("VIEWER"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(path)
                                .with(user("approver").roles("APPROVER"))
                                .with(csrf())
                                .contentType("application/json")
                                .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DISPATCHED"));
        verify(service).decide(eq(task), eq(id), any(), eq("approver"));
    }

    @Test
    void dispatchIsApproverOnlyAndRequiresCsrf() throws Exception {
        when(service.dispatch(task, id)).thenReturn(view("DISPATCHED", "operator", "approver"));
        String path = "/api/tasks/" + task + "/remediation-requests/" + id + "/dispatch";

        mvc.perform(
                        post(path)
                                .with(user("operator").roles("OPERATOR"))
                                .with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).with(user("approver").roles("APPROVER")))
                .andExpect(status().isForbidden());
        mvc.perform(
                        post(path)
                                .with(user("approver").roles("APPROVER"))
                                .with(csrf()))
                .andExpect(status().isOk());
        verify(service).dispatch(task, id);
    }

    @Test
    void viewersCanReadEveryAppendedRecoveryVersion() throws Exception {
        when(verifications.list(task, id))
                .thenReturn(
                        List.of(
                                new RecoveryVerificationView(
                                        id,
                                        1,
                                        task,
                                        "baseline-health-v1",
                                        Instant.EPOCH,
                                        Instant.EPOCH.plusSeconds(60),
                                        "SIMULATED_RECOVERED",
                                        "ALL_RULES_MET",
                                        json.createObjectNode().put("round", 1),
                                        Instant.EPOCH.plusSeconds(61))));

        mvc.perform(
                        get("/api/tasks/" + task + "/remediation-requests/" + id + "/verifications")
                                .with(user("viewer").roles("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].version").value(1))
                .andExpect(jsonPath("$[0].verdict").value("SIMULATED_RECOVERED"))
                .andExpect(jsonPath("$[0].reason").value("ALL_RULES_MET"))
                .andExpect(jsonPath("$[0].observations.round").value(1));
        verify(verifications).list(task, id);
    }

    @Test
    void viewersCanReadTheQueryableState() throws Exception {
        when(service.list(task)).thenReturn(List.of(view("PENDING", "operator", null)));
        when(service.catalog(task))
                .thenReturn(
                        new RemediationCatalog(
                                true,
                                true,
                                run,
                                "orders",
                                RemediationActions.OPTIONS));

        mvc.perform(
                        get("/api/tasks/" + task + "/remediation-requests")
                                .with(user("viewer").roles("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].state").value("PENDING"));
        mvc.perform(
                        get("/api/tasks/" + task + "/remediation-requests/catalog")
                                .with(user("viewer").roles("VIEWER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("orders"));
    }

    private RemediationRequestView view(String state, String requestedBy, String decidedBy) {
        ObjectNode parameters = json.createObjectNode().put("service", "orders");
        return new RemediationRequestView(
                id,
                task,
                run,
                "EXPAND_DB_POOL",
                parameters,
                fingerprint,
                state,
                1,
                requestedBy,
                Instant.EPOCH,
                decidedBy,
                decidedBy == null ? null : Instant.EPOCH,
                Instant.EPOCH.plusSeconds(600),
                null,
                null,
                null);
    }
}
