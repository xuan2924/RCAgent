package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

class ApprovalGateTest {
    final UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    final AtomicInteger requested = new AtomicInteger(), paused = new AtomicInteger();
    ApprovalStore.State result = ApprovalStore.State.CONSUMED;
    String storedParameters, storedFingerprint;
    final ApprovalStore store =
            new ApprovalStore() {
                public UUID request(
                        UUID task,
                        UUID run,
                        String tool,
                        String fingerprint,
                        String parameters,
                        int seconds) {
                    requested.incrementAndGet();
                    storedParameters = parameters;
                    storedFingerprint = fingerprint;
                    return UUID.randomUUID();
                }

                public State consume(UUID task, UUID run, UUID id, String fingerprint) {
                    return paused.get() == 0 ? State.PENDING : result;
                }

                public View decide(
                        UUID task,
                        UUID approval,
                        String fingerprint,
                        boolean approve,
                        String administrator) {
                    throw new AssertionError();
                }

                public List<View> list(UUID task) {
                    return List.of();
                }
            };

    ApprovalGate gate(ToolPolicy.Decision decision) {
        return new ApprovalGate(
                new ToolPolicy(Map.of("query_logs", decision), 120),
                store,
                new ObjectMapper(),
                paused::incrementAndGet);
    }

    DiagnosticModel.Call call(String parameters) {
        return new DiagnosticModel.Call("call", "query_logs", parameters);
    }

    @Test
    void confirmationWaitsAndReturnsOnlyAfterThisAuthorizationWasConsumed() {
        gate(ToolPolicy.Decision.CONFIRM)
                .authorize(task, run, call("{\"keyword\":\"password=secret\"}"), () -> {});
        assertThat(requested).hasValue(1);
        assertThat(paused).hasValue(1);
        assertThat(storedParameters).doesNotContain("secret");
        assertThat(storedFingerprint).hasSize(64);
    }

    @Test
    void displayRedactsDecodedStringsAndCredentialFieldsBeforeJsonSerialization() throws Exception {
        var json = new ObjectMapper();
        String arguments =
                json.writeValueAsString(
                        Map.of(
                                "keyword",
                                "password=\"sample-secret\"",
                                "nested",
                                List.of(
                                        Map.of(
                                                "authorization",
                                                "custom-secret",
                                                "note",
                                                "token='nested-secret'")),
                                "password",
                                Map.of("value", "structured-secret")));
        var gate = gate(ToolPolicy.Decision.CONFIRM);
        gate.authorize(task, run, call(arguments), () -> {});
        assertThat(storedParameters)
                .doesNotContain(
                        "sample-secret", "custom-secret", "nested-secret", "structured-secret");
        assertThat(json.readTree(storedParameters).path("password").asText())
                .isEqualTo("[REDACTED]");
        assertThat(storedFingerprint)
                .isEqualTo(
                        ApprovalGate.fingerprint(
                                task, run, "query_logs", gate.canonicalParameters(arguments)));
    }

    @Test
    void rejectionAndExpiryNeverAuthorizeTheOperation() {
        for (var failure :
                List.of(
                        ApprovalStore.State.REJECTED,
                        ApprovalStore.State.EXPIRED,
                        ApprovalStore.State.INTERRUPTED)) {
            result = failure;
            paused.set(0);
            assertThatThrownBy(
                            () ->
                                    gate(ToolPolicy.Decision.CONFIRM)
                                            .authorize(task, run, call("{}"), () -> {}))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo("APPROVAL_" + failure);
        }
    }

    @Test
    void deniedAndUnimplementedCapabilitiesCannotCreateAnApproval() {
        var gate = gate(ToolPolicy.Decision.DENY);
        assertThatThrownBy(() -> gate.authorize(task, run, call("{}"), () -> {}))
                .isInstanceOf(BusinessException.class);
        for (String tool : List.of("host_shell", "simulate_remediation", "import_knowledge"))
            assertThatThrownBy(
                            () ->
                                    gate.authorize(
                                            task,
                                            run,
                                            new DiagnosticModel.Call("x", tool, "{}"),
                                            () -> {}))
                    .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                new ToolPolicy(
                                        Map.of("host_shell", ToolPolicy.Decision.CONFIRM), 120))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(requested).hasValue(0);
    }

    @Test
    void workspaceCommandChangeRequiresDistinctExactParameterApproval() {
        var gate =
                new ApprovalGate(
                        new ToolPolicy(Map.of("workspace", ToolPolicy.Decision.CONFIRM), 120),
                        store,
                        new ObjectMapper(),
                        paused::incrementAndGet);
        String arguments = "{\"kind\":\"SHELL\",\"path\":\"artifacts\",\"input\":\"printf first\"}";
        gate.authorize(
                task, run, new DiagnosticModel.Call("one", "workspace", arguments), () -> {});
        String first = storedFingerprint;
        gate.authorize(
                task,
                run,
                new DiagnosticModel.Call("two", "workspace", arguments.replace("first", "second")),
                () -> {});
        assertThat(requested).hasValue(2);
        assertThat(storedFingerprint).isNotEqualTo(first);
        assertThat(storedParameters).contains("printf second");
    }

    @Test
    void workspaceReadBypassesConfirmationButWriteWaitsAndDenyAlwaysWins() {
        var json = new ObjectMapper();
        var workspace = new io.rcagent.workspace.WorkspaceService(null, null, null, json);
        var approvals = org.mockito.Mockito.mock(ApprovalStore.class);
        UUID approval = UUID.randomUUID();
        org.mockito.Mockito.when(
                        approvals.request(
                                org.mockito.ArgumentMatchers.any(),
                                org.mockito.ArgumentMatchers.any(),
                                org.mockito.ArgumentMatchers.anyString(),
                                org.mockito.ArgumentMatchers.anyString(),
                                org.mockito.ArgumentMatchers.anyString(),
                                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(approval);
        org.mockito.Mockito.when(
                        approvals.consume(
                                org.mockito.ArgumentMatchers.any(),
                                org.mockito.ArgumentMatchers.any(),
                                org.mockito.ArgumentMatchers.any(),
                                org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(ApprovalStore.State.CONSUMED);
        var gate =
                new ApprovalGate(
                        new ToolPolicy(Map.of("workspace", ToolPolicy.Decision.CONFIRM), 120),
                        approvals,
                        json,
                        workspace, true);
        gate.authorize(
                task,
                run,
                new DiagnosticModel.Call(
                        "r", "workspace", "{\"kind\":\"READ\",\"path\":\"materials/a.txt\"}"),
                () -> {});
        org.mockito.Mockito.verifyNoInteractions(approvals);
        gate.authorize(
                task,
                run,
                new DiagnosticModel.Call(
                        "w",
                        "workspace",
                        "{\"kind\":\"WRITE\",\"path\":\"artifacts/a.txt\",\"input\":\"ok\"}"),
                () -> {});
        org.mockito.Mockito.verify(approvals)
                .consume(
                        org.mockito.ArgumentMatchers.eq(task),
                        org.mockito.ArgumentMatchers.eq(run),
                        org.mockito.ArgumentMatchers.eq(approval),
                        org.mockito.ArgumentMatchers.anyString());
        var denied =
                new ApprovalGate(
                        new ToolPolicy(Map.of("workspace", ToolPolicy.Decision.DENY), 120),
                        approvals,
                        json,
                        workspace, true);
        assertThatThrownBy(
                        () ->
                                denied.authorize(
                                        task,
                                        run,
                                        new DiagnosticModel.Call(
                                                "r",
                                                "workspace",
                                                "{\"kind\":\"LIST\",\"path\":\"materials\"}"),
                                        () -> {}))
                .extracting("code")
                .isEqualTo("AGENT_TOOL_DENIED");
        var auto =
                new ApprovalGate(
                        new ToolPolicy(Map.of("workspace", ToolPolicy.Decision.AUTO), 120),
                        approvals,
                        json,
                        workspace, true);
        org.mockito.Mockito.clearInvocations(approvals);
        auto.authorize(task, run, new DiagnosticModel.Call("w", "workspace", "{}"), () -> {});
        org.mockito.Mockito.verifyNoInteractions(approvals);
        assertThatThrownBy(
                        () ->
                                gate.authorize(
                                        task,
                                        run,
                                        new DiagnosticModel.Call(
                                                "r",
                                                "workspace",
                                                "{\"kind\":\"WRITE\",\"path\":\"artifacts/a\",\"requiresApproval\":false}"),
                                        () -> {}))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void interruptingTheWaitCannotGrantPermission() {
        var gate =
                new ApprovalGate(
                        new ToolPolicy(Map.of("query_logs", ToolPolicy.Decision.CONFIRM), 120),
                        store,
                        new ObjectMapper(),
                        () -> {
                            throw new InterruptedException("cancelled");
                        });
        try {
            assertThatThrownBy(() -> gate.authorize(task, run, call("{}"), () -> {}))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo("AGENT_INTERRUPTED");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void automaticQueriesDoNotPretendToHaveHumanApproval() {
        gate(ToolPolicy.Decision.AUTO).authorize(task, run, call("{}"), () -> {});
        assertThat(requested).hasValue(0);
        assertThat(paused).hasValue(0);
    }

    @Test
    void fullCanonicalParametersAndRunIdentityAreBoundNotOnlyTheRedactedDisplay() {
        var gate = gate(ToolPolicy.Decision.CONFIRM);
        String one = gate.canonicalParameters("{\"z\":1,\"nested\":{\"b\":2,\"a\":1}}");
        String two = gate.canonicalParameters("{\"nested\":{\"a\":1,\"b\":2},\"z\":1}");
        assertThat(one).isEqualTo(two);
        assertThat(ApprovalGate.fingerprint(task, run, "query_logs", one))
                .isEqualTo(ApprovalGate.fingerprint(task, run, "query_logs", two));
        assertThat(ApprovalGate.fingerprint(task, run, "query_logs", one))
                .isNotEqualTo(ApprovalGate.fingerprint(task, UUID.randomUUID(), "query_logs", one));
        assertThat(ApprovalGate.fingerprint(task, run, "query_logs", "{\"password\":\"one\"}"))
                .isNotEqualTo(
                        ApprovalGate.fingerprint(
                                task, run, "query_logs", "{\"password\":\"two\"}"));
    }
}
