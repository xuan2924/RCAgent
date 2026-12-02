package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;
import io.rcagent.task.TaskView;

import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

class RoleDelegationsTest {
    final UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    final ObjectMapper json = new ObjectMapper();
    final RoleExecutorPool pool = new RoleExecutorPool();
    final AtomicBoolean cancelled = new AtomicBoolean();
    final List<String> events = new CopyOnWriteArrayList<>();
    final Map<UUID, DiagnosticReport> completed = new ConcurrentHashMap<>();
    final Map<UUID, String> failures = new ConcurrentHashMap<>();
    final AtomicInteger started = new AtomicInteger(),
            parentReports = new AtomicInteger(),
            queries = new AtomicInteger();
    final AgentSettings settings = AgentSettings.defaults();
    final AnalysisContext parent =
            new AnalysisContext(
                    new RunEvidence(task, run),
                    new RunBudget(settings.limits()),
                    ToolDefinitions.rootNames(),
                    false,
                    "");
    final TaskView scope =
            new TaskView(
                    task,
                    "timeout",
                    "orders",
                    Instant.parse("2026-01-01T00:00:00Z"),
                    Instant.parse("2026-01-01T00:01:00Z"),
                    "RUNNING",
                    "admin",
                    Instant.EPOCH,
                    null);
    final Map<UUID, DiagnosticTools.Result> checkpoints = new ConcurrentHashMap<>();
    final AgentJournal journal =
            new AgentJournal() {
                public TaskView checkActive(UUID task, UUID run) {
                    active();
                    return scope;
                }

                public void event(UUID task, UUID run, String type, String summary) {
                    active();
                    events.add(type + " " + summary);
                }

                public UUID evidence(UUID task, UUID run, DiagnosticTools.Result result) {
                    active();
                    return UUID.randomUUID();
                }

                public UUID evidence(
                        UUID task, UUID run, DiagnosticTools.Result result, boolean checkpoint) {
                    UUID id = evidence(task, run, result);
                    if (checkpoint) checkpoints.put(id, result);
                    return id;
                }

                public Map<UUID, DiagnosticTools.Result> resume(UUID task, UUID run) {
                    active();
                    return Map.of();
                }

                public void report(UUID task, UUID run, DiagnosticReport report) {
                    active();
                    parentReports.incrementAndGet();
                }

                public java.util.List<AgentJournal.AlertContext> alertContext(UUID task) {
                    return java.util.List.of();
                }

                public void modelStart(UUID id, UUID task, UUID run, String role, UUID child, int round, String mode) {}

                public void modelFinish(UUID id, String state, DiagnosticModel.Usage usage, long ms) {}

                public void event(UUID task, UUID run, String type, String summary, UUID invocation) {
                    event(task, run, type, summary);
                }

                public UUID evidence(
                        UUID task, UUID run, DiagnosticTools.Result result, boolean checkpoint, UUID invocation) {
                    return evidence(task, run, result, checkpoint);
                }
            };
    final ChildExecutions children =
            new ChildExecutions() {
                public UUID begin(UUID task, UUID run, DiagnosticRole role, String goal) {
                    active();
                    started.incrementAndGet();
                    return UUID.randomUUID();
                }

                public void finish(
                        UUID task, UUID run, UUID child, DiagnosticReport report, String failure) {
                    active();
                    if (failure != null) failures.put(child, failure);
                    else completed.put(child, report);
                }

                public List<View> list(UUID task) {
                    return List.of();
                }
            };
    final DiagnosticTools queryTools =
            (scope, call, control) -> {
                control.run();
                queries.incrementAndGet();
                return new DiagnosticTools.Result(
                        call.name().equals("query_logs")
                                ? "CLICKHOUSE_LOGS"
                                : "CLICKHOUSE_QUERY_METRICS",
                        call.name() + " observation",
                        true,
                        Set.of("orders"));
            };

    @AfterEach
    void stop() {
        pool.stop();
    }

    void active() {
        if (cancelled.get())
            throw new BusinessException("LEASE_LOST", "cancelled", HttpStatus.CONFLICT);
    }

    RoleDelegations coordinator(RoleModelFactory models) {
        return new RoleDelegations(
                task,
                run,
                settings,
                parent,
                queryTools,
                journal,
                children,
                pool,
                models,
                json,
                TestAuthorization.ALLOW);
    }

    DiagnosticModel.Call request(String roles) {
        return new DiagnosticModel.Call(
                "delegate", "delegate_roles", "{\"requests\":[" + roles + "]}");
    }

    String role(String name) {
        return "{\"role\":\"" + name + "\",\"goal\":\"检查实际观测\"}";
    }

    DiagnosticModel.Turn query(String tool) {
        return new DiagnosticModel.Turn(null, List.of(new DiagnosticModel.Call("q", tool, "{}")));
    }

    DiagnosticModel.Turn report(UUID evidence) {
        try {
            return new DiagnosticModel.Turn(
                    json.writeValueAsString(
                            new DiagnosticReport(
                                    DiagnosticReport.Verdict.CANDIDATES,
                                    "候选压力",
                                    List.of("orders"),
                                    List.of(
                                            new DiagnosticReport.Hypothesis(
                                                    "需要检查", List.of(evidence))),
                                    List.of(),
                                    List.of("覆盖未知"),
                                    List.of(),
                                    List.of())),
                    List.of());
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    UUID evidence(List<DiagnosticModel.Message> messages) {
        try {
            return UUID.fromString(
                    json.readTree(messages.getLast().content()).get("evidenceId").asText());
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void modelSelectedRolesActuallyRunInParallelAndParentCanCiteTheirEvidence() {
        var barrier = new CyclicBarrier(2);
        var delegation =
                coordinator(
                        (role, allowed) ->
                                (messages, limits) -> {
                                    assertThat(allowed).doesNotContain("delegate_roles");
                                    assertThat(messages.getFirst().content()).contains(role.name());
                                    if (!messages.getLast().role().equals("tool")) {
                                        try {
                                            barrier.await(5, TimeUnit.SECONDS);
                                        } catch (Exception e) {
                                            throw new AssertionError(e);
                                        }
                                        return query(
                                                role == DiagnosticRole.LOGS
                                                        ? "query_logs"
                                                        : "query_metrics");
                                    }
                                    return report(evidence(messages));
                                });
        var result =
                delegation.execute(
                        scope, request(role("LOGS") + "," + role("METRICS")), this::active);
        assertThat(result.content()).contains("COMPLETED", "LOGS", "METRICS");
        assertThat(result.hasObservations()).isFalse();
        assertThat(completed).hasSize(2);
        assertThat(queries).hasValue(2);
        assertThat(parentReports).hasValue(0);
        assertThat(events.stream().filter(event -> event.startsWith("CHILD_EVIDENCE"))).hasSize(2);
        completed.values().forEach(parent.evidence()::validate);
        assertThat(parent.evidence().snapshot()).hasSize(2);
        assertThatThrownBy(() -> delegation.execute(scope, request(role("LOGS")), this::active))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void parentAutonomouslyDelegatesThenPublishesUsingChildObservationNotSummary() {
        var delegation =
                coordinator(
                        (role, allowed) ->
                                (messages, limits) ->
                                        messages.getLast().role().equals("tool")
                                                ? report(evidence(messages))
                                                : query("query_logs"));
        DiagnosticModel main =
                (messages, limits) -> {
                    if (!messages.getLast().role().equals("tool"))
                        return new DiagnosticModel.Turn(null, List.of(request(role("LOGS"))));
                    UUID observed =
                            parent.evidence().snapshot().entrySet().stream()
                                    .filter(entry -> entry.getValue().hasObservations())
                                    .findFirst()
                                    .orElseThrow()
                                    .getKey();
                    return report(observed);
                };
        new DiagnosticRuntime(
                        main,
                        new DiagnosticToolDispatcher(
                                queryTools, queryTools, queryTools, queryTools, delegation),
                        journal,
                        json,
                        settings.limits(),
                        settings.systemPrompt(),
                        TestAuthorization.ALLOW)
                .execute(task, run, parent);
        assertThat(parentReports).hasValue(1);
        assertThat(completed).hasSize(1);
        assertThat(started).hasValue(1);
        assertThat(
                        parent.evidence().snapshot().values().stream()
                                .filter(DiagnosticTools.Result::hasObservations))
                .hasSize(1);
    }

    @Test
    void cancellationWhileWaitingInterruptsOutstandingChild() throws Exception {
        var entered = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var delegation =
                coordinator(
                        (role, allowed) ->
                                (messages, limits) -> {
                                    entered.countDown();
                                    try {
                                        new CountDownLatch(1).await(5, TimeUnit.SECONDS);
                                    } catch (InterruptedException interrupted) {
                                        Thread.currentThread().interrupt();
                                    } finally {
                                        stopped.countDown();
                                    }
                                    return query("query_logs");
                                });
        assertThatThrownBy(
                        () ->
                                delegation.execute(
                                        scope,
                                        request(role("LOGS")),
                                        () -> {
                                            if (entered.getCount() == 0) cancelled.set(true);
                                            active();
                                        }))
                .isInstanceOf(BusinessException.class);
        assertThat(stopped.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(queries).hasValue(0);
        assertThat(completed).isEmpty();
    }

    @Test
    void roleFailureIsPartialAndCannotDispatchUnadvertisedTools() {
        var delegation =
                coordinator(
                        (role, allowed) ->
                                (messages, limits) -> {
                                    if (role == DiagnosticRole.LOGS) return query("delegate_roles");
                                    return messages.getLast().role().equals("tool")
                                            ? report(evidence(messages))
                                            : query("query_metrics");
                                });
        var result =
                delegation.execute(
                        scope, request(role("LOGS") + "," + role("METRICS")), this::active);
        assertThat(result.content()).contains("FAILED", "COMPLETED", "AGENT_TOOL_DENIED");
        assertThat(queries).hasValue(1);
        assertThat(completed).hasSize(1);
        assertThat(failures).containsValue("AGENT_TOOL_DENIED");
    }

    @Test
    void childInheritsTheParentAuthorizationGateRatherThanBypassingApproval() {
        var sawRejectionFeedback = new java.util.concurrent.atomic.AtomicBoolean();
        ToolAuthorization denied =
                (task, run, call, active) -> {
                    throw new BusinessException("APPROVAL_REJECTED", "denied", HttpStatus.CONFLICT);
                };
        var rounds = new java.util.concurrent.atomic.AtomicInteger();
        var delegation =
                new RoleDelegations(
                        task,
                        run,
                        settings,
                        parent,
                        queryTools,
                        journal,
                        children,
                        pool,
                        (role, allowed) ->
                                (messages, limits) -> {
                                    if (rounds.getAndIncrement() == 0) return query("query_logs");
                                    if (messages.getLast().content().contains("APPROVAL_REJECTED")
                                            && messages.getLast().content().contains("\"executed\":false"))
                                        sawRejectionFeedback.set(true);
                                    return new DiagnosticModel.Turn(
                                            "{\"verdict\":\"INSUFFICIENT_EVIDENCE\",\"summary\":\"审批被拒未执行\","
                                                    + "\"affectedServices\":[],\"causes\":[],\"observations\":[],"
                                                    + "\"missingData\":[\"日志查询未获批准\"],\"uncertainties\":[],\"recommendations\":[]}",
                                            List.of());
                                },
                        json,
                        denied);
        var result = delegation.execute(scope, request(role("LOGS")), this::active);
        assertThat(sawRejectionFeedback).isTrue();
        assertThat(queries).hasValue(0);
        assertThat(result.content()).contains("FAILED");
    }

    @Test
    void unknownAndDuplicateRolesFailBeforeAnyChildStarts() {
        var delegation =
                coordinator(
                        (role, allowed) -> {
                            throw new AssertionError("No model should be created");
                        });
        assertThatThrownBy(
                        () -> delegation.execute(scope, request(role("ARBITRARY")), this::active))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                delegation.execute(
                                        scope,
                                        request(role("LOGS") + "," + role("LOGS")),
                                        this::active))
                .isInstanceOf(BusinessException.class);
        assertThat(started).hasValue(0);
    }

    @Test
    void narrowedParentPermissionsDisableRatherThanExpandARole() {
        var narrowed =
                new AnalysisContext(
                        parent.evidence(),
                        parent.budget(),
                        Set.of("delegate_roles", "query_metrics"),
                        false,
                        "");
        var delegation =
                new RoleDelegations(
                        task,
                        run,
                        settings,
                        narrowed,
                        queryTools,
                        journal,
                        children,
                        pool,
                        (role, tools) -> {
                            throw new AssertionError(
                                    "Permission failure must precede model construction");
                        },
                        json,
                        TestAuthorization.ALLOW);
        assertThatThrownBy(() -> delegation.execute(scope, request(role("LOGS")), this::active))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("AGENT_ROLE_DISABLED");
        assertThat(started).hasValue(0);
    }

    @Test
    void cancellationDuringModelCallPreventsToolAndReportWrites() {
        var delegation =
                coordinator(
                        (role, allowed) ->
                                (messages, limits) -> {
                                    cancelled.set(true);
                                    return query("query_logs");
                                });
        assertThatThrownBy(() -> delegation.execute(scope, request(role("LOGS")), this::active))
                .isInstanceOf(BusinessException.class);
        assertThat(queries).hasValue(0);
        assertThat(completed).isEmpty();
        assertThat(parentReports).hasValue(0);
    }

    @Test
    void exhaustedSharedBudgetIsPartialFailureAndReservesParentRound() {
        for (int i = 0; i < settings.limits().rounds() - 1; i++) parent.budget().modelCall(false);
        var delegation =
                coordinator(
                        (role, allowed) ->
                                (messages, limits) -> {
                                    throw new AssertionError("No child model budget left");
                                });
        var result = delegation.execute(scope, request(role("LOGS")), this::active);
        assertThat(result.content()).contains("AGENT_ROUND_BUDGET", "FAILED");
        assertThatCode(() -> parent.budget().modelCall(false)).doesNotThrowAnyException();
    }

    @Test
    void poolSaturationIsARecordedFailureNotUnboundedAdmission() throws Exception {
        var entered = new CountDownLatch(4);
        var release = new CountDownLatch(1);
        try {
            Callable<Void> block =
                    () -> {
                        entered.countDown();
                        release.await();
                        return null;
                    };
            pool.submit(block);
            pool.submit(block);
            // Two waiting approvals cannot starve the next AUTO role.
            assertThat(pool.submit(() -> "AUTO").get(5, TimeUnit.SECONDS)).isEqualTo("AUTO");
            pool.submit(block);
            pool.submit(block);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            pool.submit(block);
            pool.submit(block);
            var result =
                    coordinator(
                                    (role, allowed) -> {
                                        throw new AssertionError("Pool is full");
                                    })
                            .execute(scope, request(role("LOGS")), this::active);
            assertThat(result.content()).contains("CHILD_CAPACITY");
            assertThat(failures).containsValue("CHILD_CAPACITY");
        } finally {
            release.countDown();
        }
    }
}
