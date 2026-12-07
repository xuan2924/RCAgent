package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskService;
import io.rcagent.task.TaskView;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

class RemediationApprovalServiceTest {
    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();
    final UUID id = UUID.randomUUID();
    final TaskService tasks = mock(TaskService.class);
    final RemediationRequestStore store = mock(RemediationRequestStore.class);
    final ActionDispatcher dispatcher = mock(ActionDispatcher.class);
    final ObjectMapper json = new ObjectMapper();
    final ActionDispatcherProperties properties =
            new ActionDispatcherProperties("https://itsm.example/actions", "x".repeat(32), java.util.List.of(), 900);
    final RemediationActions actions = new RemediationActions(properties);
    final RemediationApprovalService service =
            new RemediationApprovalService(tasks, store, dispatcher, properties, actions, json);

    final String serviceName = "orders";
    final ObjectNode parameters = json.createObjectNode().put("service", serviceName);
    final String fingerprint = sha256("{\"action\":\"EXPAND_DB_POOL\",\"parameters\":{\"service\":\"orders\"}}");

    @BeforeEach
    void publishedReport() {
        when(tasks.get(task))
                .thenReturn(
                        new TaskView(
                                task,
                                "symptom",
                                serviceName,
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(60),
                                "COMPLETED",
                                "operator",
                                Instant.EPOCH,
                                null));
        when(store.publishedRun(task)).thenReturn(Optional.of(run));
        when(dispatcher.configured()).thenReturn(true);
    }

    @Test
    void createBindsThePublishedRunAndTheCanonicalParameterFingerprint() {
        when(store.find(task, id))
                .thenReturn(Optional.of(row("PENDING", parametersText(), fingerprint, "operator", future())));

        service.create(task, new RemediationCreateCommand(id, "EXPAND_DB_POOL", parameters), "operator");

        var inserted = ArgumentCaptor.forClass(String.class);
        verify(store)
                .insert(eq(id), eq(task), eq(run), eq("EXPAND_DB_POOL"), inserted.capture(), eq(fingerprint), eq("operator"), eq(900));
        assertThat(inserted.getValue()).isEqualTo("{\"service\":\"orders\"}");
    }

    @Test
    void aRequesterCannotApproveTheirOwnRequest() {
        when(store.find(task, id))
                .thenReturn(Optional.of(row("PENDING", parametersText(), fingerprint, "operator", future())));

        assertThatThrownBy(
                        () ->
                                service.decide(
                                        task,
                                        id,
                                        new RemediationDecision("APPROVE", fingerprint),
                                        "operator"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("FOUR_EYES_VIOLATION");
        verify(store, never()).decide(any(), any(), any(), any(), any());
        verifyNoInteractions(dispatcher);
    }

    @Test
    void tamperedParametersNoLongerMatchTheStoredFingerprint() {
        when(store.find(task, id))
                .thenReturn(
                        Optional.of(
                                row("PENDING", "{\"service\":\"other\"}", fingerprint, "operator", future())));

        assertThatThrownBy(
                        () ->
                                service.decide(
                                        task,
                                        id,
                                        new RemediationDecision("APPROVE", fingerprint),
                                        "approver"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("FINGERPRINT_MISMATCH");
        verify(store, never()).decide(any(), any(), any(), any(), any());
        verifyNoInteractions(dispatcher);
    }

    @Test
    void theApproverMustPresentTheExactStoredFingerprint() {
        when(store.find(task, id))
                .thenReturn(Optional.of(row("PENDING", parametersText(), fingerprint, "operator", future())));

        assertThatThrownBy(
                        () ->
                                service.decide(
                                        task,
                                        id,
                                        new RemediationDecision("APPROVE", "0".repeat(64)),
                                        "approver"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("FINGERPRINT_MISMATCH");
        verify(store, never()).decide(any(), any(), any(), any(), any());
    }

    @Test
    void anExpiredRequestCannotBeApprovedOrDispatched() {
        when(store.find(task, id))
                .thenReturn(
                        Optional.of(
                                row("EXPIRED", parametersText(), fingerprint, "operator", Instant.EPOCH)));

        assertThatThrownBy(
                        () ->
                                service.decide(
                                        task,
                                        id,
                                        new RemediationDecision("APPROVE", fingerprint),
                                        "approver"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("APPROVAL_EXPIRED");
        verify(store, never()).decide(any(), any(), any(), any(), any());
        verifyNoInteractions(dispatcher);
    }

    @Test
    void aRejectionNeverDispatches() {
        var pending = row("PENDING", parametersText(), fingerprint, "operator", future());
        var rejected = row("REJECTED", parametersText(), fingerprint, "operator", future());
        when(store.find(task, id)).thenReturn(Optional.of(pending), Optional.of(rejected));
        when(store.decide(task, id, "REJECT", "approver", fingerprint)).thenReturn(1);

        var view =
                service.decide(
                        task, id, new RemediationDecision("REJECT", fingerprint), "approver");

        assertThat(view.state()).isEqualTo("REJECTED");
        verifyNoInteractions(dispatcher);
        verify(store, never()).consume(any(), any(), any());
    }

    @Test
    void approveConsumesOnceThenDispatchesAndPersistsTheConfirmedReceipt() {
        var approved = row("APPROVED", parametersText(), fingerprint, "operator", future());
        var consumed = row("CONSUMED", parametersText(), fingerprint, "operator", future());
        var dispatched = row("DISPATCHED", parametersText(), fingerprint, "operator", future());
        when(store.find(task, id))
                .thenReturn(Optional.of(approved), Optional.of(consumed), Optional.of(dispatched));
        when(store.consume(task, id, fingerprint)).thenReturn(1);
        when(store.complete(eq(task), eq(id), eq(1L), any(), any(), any())).thenReturn(1);
        when(dispatcher.dispatch(any()))
                .thenReturn(ActionDispatcher.Result.dispatched("{\"status\":\"APPLIED\"}"));

        var view = service.dispatch(task, id);

        assertThat(view.state()).isEqualTo("DISPATCHED");
        var command = ArgumentCaptor.forClass(ActionDispatcher.Command.class);
        verify(dispatcher).dispatch(command.capture());
        assertThat(command.getValue().requestId()).isEqualTo(id);
        assertThat(command.getValue().action()).isEqualTo("EXPAND_DB_POOL");
        assertThat(command.getValue().fingerprint()).isEqualTo(fingerprint);
        assertThat(command.getValue().service()).isEqualTo("orders");
        verify(store).complete(task, id, 1L, "DISPATCHED", "{\"status\":\"APPLIED\"}", null);
    }

    @Test
    void anUncertainDispatchIsTerminalAndNeverAutomaticallyReplayed() {
        var approved = row("APPROVED", parametersText(), fingerprint, "operator", future());
        var consumed = row("CONSUMED", parametersText(), fingerprint, "operator", future());
        var uncertain = row("UNCERTAIN", parametersText(), fingerprint, "operator", future());
        when(store.find(task, id))
                .thenReturn(Optional.of(approved), Optional.of(consumed), Optional.of(uncertain));
        when(store.consume(task, id, fingerprint)).thenReturn(1);
        when(dispatcher.dispatch(any())).thenReturn(ActionDispatcher.Result.uncertain("DISPATCH_TIMEOUT"));
        when(store.complete(eq(task), eq(id), anyLong(), any(), any(), any())).thenReturn(1);

        service.dispatch(task, id);
        assertThatThrownBy(() -> service.dispatch(task, id))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("APPROVAL_NOT_APPROVED");

        verify(dispatcher, times(1)).dispatch(any());
        verify(store, times(1)).consume(task, id, fingerprint);
        verify(store).complete(task, id, 1L, "UNCERTAIN", null, "DISPATCH_TIMEOUT");
    }

    @Test
    void aConfirmedReceiverRejectionIsPersistedAsFailed() {
        var approved = row("APPROVED", parametersText(), fingerprint, "operator", future());
        var consumed = row("CONSUMED", parametersText(), fingerprint, "operator", future());
        var failed = row("FAILED", parametersText(), fingerprint, "operator", future());
        when(store.find(task, id))
                .thenReturn(Optional.of(approved), Optional.of(consumed), Optional.of(failed));
        when(store.consume(task, id, fingerprint)).thenReturn(1);
        when(store.complete(eq(task), eq(id), anyLong(), any(), any(), any())).thenReturn(1);
        when(dispatcher.dispatch(any()))
                .thenReturn(ActionDispatcher.Result.rejected("ALREADY_NORMAL"));

        assertThat(service.dispatch(task, id).state()).isEqualTo("FAILED");
        verify(store).complete(task, id, 1L, "FAILED", null, "ALREADY_NORMAL");
    }

    @Test
    void aDispatcherFailureStaysUncertainWithoutLeakingTheExceptionText() {
        var approved = row("APPROVED", parametersText(), fingerprint, "operator", future());
        var consumed = row("CONSUMED", parametersText(), fingerprint, "operator", future());
        var uncertain = row("UNCERTAIN", parametersText(), fingerprint, "operator", future());
        when(store.find(task, id))
                .thenReturn(Optional.of(approved), Optional.of(consumed), Optional.of(uncertain));
        when(store.consume(task, id, fingerprint)).thenReturn(1);
        when(dispatcher.dispatch(any())).thenThrow(new IllegalStateException("credential-secret"));
        when(store.complete(eq(task), eq(id), anyLong(), any(), any(), any())).thenReturn(1);

        assertThat(service.dispatch(task, id).state()).isEqualTo("UNCERTAIN");
        verify(store).complete(task, id, 1L, "UNCERTAIN", null, "DISPATCH_EXCEPTION");
    }

    @Test
    void aRequestCannotBeCreatedWithoutAPublishedReport() {
        when(store.publishedRun(task)).thenReturn(Optional.empty());

        assertThatThrownBy(
                        () ->
                                service.create(
                                        task,
                                        new RemediationCreateCommand(id, "EXPAND_DB_POOL", parameters),
                                        "operator"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_NOT_PUBLISHED");
        verify(store, never()).insert(any(), any(), any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void aRequestCannotBeCreatedWhenTheDispatcherIsNotConfigured() {
        when(dispatcher.configured()).thenReturn(false);

        assertThatThrownBy(
                        () ->
                                service.create(
                                        task,
                                        new RemediationCreateCommand(id, "EXPAND_DB_POOL", parameters),
                                        "operator"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("ACTION_DISPATCH_NOT_CONFIGURED");
        verify(store, never()).insert(any(), any(), any(), any(), any(), any(), any(), anyInt());
    }

    @Test
    void parametersMustTargetTheTaskService() {
        var other = json.createObjectNode().put("service", "another-service");

        assertThatThrownBy(
                        () ->
                                service.create(
                                        task,
                                        new RemediationCreateCommand(id, "EXPAND_DB_POOL", other),
                                        "operator"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("ACTION_PARAMETERS_INVALID");
        verify(store, never()).insert(any(), any(), any(), any(), any(), any(), any(), anyInt());
    }

    private String parametersText() {
        return "{\"service\":\"orders\"}";
    }

    private static Instant future() {
        return Instant.now().plusSeconds(600);
    }

    private RemediationRequestMapper.Row row(
            String state, String parameters, String fp, String requester, Instant deadline) {
        return new RemediationRequestMapper.Row(
                id,
                task,
                run,
                "EXPAND_DB_POOL",
                parameters,
                fp,
                state,
                1,
                requester,
                Instant.EPOCH,
                "APPROVED".equals(state) || "CONSUMED".equals(state) || "DISPATCHED".equals(state)
                                || "UNCERTAIN".equals(state)
                        ? "approver"
                        : null,
                Instant.EPOCH,
                deadline,
                "CONSUMED".equals(state) || "DISPATCHED".equals(state) || "UNCERTAIN".equals(state)
                        ? Instant.EPOCH
                        : null,
                null,
                null);
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception impossible) {
            throw new AssertionError(impossible);
        }
    }
}
