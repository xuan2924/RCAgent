package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.SchedulingProperties;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** SQL contracts and deterministic CAS substitute; not PostgreSQL concurrency verification. */
class ApprovalPersistenceTest {
    final UUID task = UUID.randomUUID(), run = UUID.randomUUID(), id = UUID.randomUUID();
    final String fingerprint = "a".repeat(64);
    final ApprovalMapper mapper = mock(ApprovalMapper.class);
    final AgentLeaseMapper leases = mock(AgentLeaseMapper.class);
    final AgentEventMapper eventMapper = mock(AgentEventMapper.class);
    final org.springframework.context.ApplicationEventPublisher events = mock(org.springframework.context.ApplicationEventPublisher.class);
    final MyBatisApprovalStore store =
            new MyBatisApprovalStore(
                    mapper, leases, eventMapper, SchedulingProperties.defaults(), events);

    ApprovalMapper.Row row(ApprovalStore.State state) {
        return new ApprovalMapper.Row(
                id,
                run,
                "query_logs",
                "{}",
                fingerprint,
                state,
                Instant.EPOCH,
                Instant.MAX,
                "administrator",
                Instant.EPOCH,
                null);
    }

    void active() {
        when(leases.active(task, run, 600, true)).thenReturn(Optional.of(task));
        when(leases.active(task, run, 600, false)).thenReturn(Optional.of(task));
    }

    @Test
    void sqlScopesDecisionAndConsumptionAndNeverReplaysWaitingRecovery() throws Exception {
        var config = new Configuration();
        config.getTypeHandlerRegistry().register(UuidTypeHandler.class);
        for (String path :
                List.of(
                        "mappers/ApprovalMapper.xml",
                        "mappers/TaskMapper.xml",
                        "mappers/AgentLeaseMapper.xml")) {
            try (var input = getClass().getClassLoader().getResourceAsStream(path)) {
                new XMLMapperBuilder(input, config, path, config.getSqlFragments()).parse();
            }
        }
        String active =
                config.getMappedStatement("io.rcagent.agent.AgentLeaseMapper.active")
                        .getBoundSql(Map.of("lock", false))
                        .getSql();
        assertThat(active)
                .contains(
                        "status IN ('RUNNING','WAITING_APPROVAL')",
                        "lease_token=?",
                        "lease_until>clock_timestamp()",
                        "started_at>clock_timestamp()");
        for (String name : List.of("decide", "consume")) {
            String sql =
                    config.getMappedStatement("io.rcagent.agent.ApprovalMapper." + name)
                            .getBoundSql(Map.of())
                            .getSql();
            assertThat(sql)
                    .contains(
                            "a.task_id=?",
                            "a.id=?",
                            "a.fingerprint=?",
                            "a.expires_at>clock_timestamp()",
                            "t.lease_token=a.run_id",
                            "t.lease_until>clock_timestamp()",
                            "t.status IN ('RUNNING','WAITING_APPROVAL')");
            assertThat(sql)
                    .contains(name.equals("consume") ? "a.state='APPROVED'" : "a.state='PENDING'");
        }
        String recovery =
                config.getMappedStatement("io.rcagent.task.TaskMapper.recover")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(recovery)
                .contains(
                        "status='WAITING_APPROVAL' OR attempts",
                        "'APPROVAL_INTERRUPTED'",
                        "d.status IN ('RUNNING','WAITING_APPROVAL')");
        String resume =
                config.getMappedStatement("io.rcagent.agent.ApprovalMapper.resume")
                        .getBoundSql(Map.of())
                        .getSql();
        assertThat(resume).contains("NOT EXISTS", "a.state='PENDING'", "a.run_id=t.lease_token");
    }

    @Test
    void leaseLostAfterLockCannotCreateAnApproval() {
        active();
        when(leases.active(task, run, 600, false)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> store.request(task, run, "query_logs", fingerprint, "{}", 120))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(mapper);
    }

    @Test
    void consumptionRequiresMatchingParametersAndIsSingleUse() {
        active();
        when(mapper.find(task, id)).thenReturn(Optional.of(row(ApprovalStore.State.APPROVED)));
        assertThatThrownBy(() -> store.consume(task, run, id, "b".repeat(64)))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("APPROVAL_MISMATCH");
        when(mapper.consume(task, run, id, fingerprint, 600)).thenReturn(1);
        assertThat(store.consume(task, run, id, fingerprint))
                .isEqualTo(ApprovalStore.State.CONSUMED);
        when(mapper.find(task, id)).thenReturn(Optional.of(row(ApprovalStore.State.CONSUMED)));
        assertThatThrownBy(() -> store.consume(task, run, id, fingerprint))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("APPROVAL_ALREADY_USED");
        verify(mapper, times(1)).consume(task, run, id, fingerprint, 600);
    }

    @Test
    void expiryDuringConditionalDecisionCannotBecomeApproval() {
        active();
        when(mapper.find(task, id)).thenReturn(Optional.of(row(ApprovalStore.State.PENDING)));
        when(mapper.decide(task, id, fingerprint, true, "administrator", 600)).thenReturn(0);
        assertThatThrownBy(() -> store.decide(task, id, fingerprint, true, "administrator"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("APPROVAL_EXPIRED");
        verify(eventMapper, never()).event(any(), any(), any(), any());
    }

    @Test
    void competingDecisionsHaveOneWinnerWithAtomicMapperSubstitute() throws Exception {
        active();
        var state = new AtomicReference<>(ApprovalStore.State.PENDING);
        var barrier = new CyclicBarrier(2);
        when(mapper.find(task, id)).thenAnswer(invocation -> Optional.of(row(state.get())));
        when(mapper.decide(
                        eq(task),
                        eq(id),
                        eq(fingerprint),
                        anyBoolean(),
                        eq("administrator"),
                        eq(600)))
                .thenAnswer(
                        invocation -> {
                            barrier.await(5, TimeUnit.SECONDS);
                            return state.compareAndSet(
                                            ApprovalStore.State.PENDING,
                                            (boolean) invocation.getArgument(3)
                                                    ? ApprovalStore.State.APPROVED
                                                    : ApprovalStore.State.REJECTED)
                                    ? 1
                                    : 0;
                        });
        var pool =
                new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2));
        try {
            var approve = pool.submit(() -> decide(true));
            var reject = pool.submit(() -> decide(false));
            assertThat(List.of(approve.get(5, TimeUnit.SECONDS), reject.get(5, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            verify(events).publishEvent(new TaskEventCreated(task));
            verify(eventMapper, times(1)).event(any(), any(), any(), any());
        } finally {
            pool.shutdownNow();
        }
    }

    boolean decide(boolean approved) {
        try {
            store.decide(task, id, fingerprint, approved, "administrator");
            return true;
        } catch (BusinessException lostRace) {
            return false;
        }
    }
}
