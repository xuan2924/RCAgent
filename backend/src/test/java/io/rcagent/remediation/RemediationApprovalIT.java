package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;

import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.task.TaskService;
import io.rcagent.task.TaskView;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real PostgreSQL proves the four-eyes constraint and the exactly-once CAS consume. */
@Testcontainers
class RemediationApprovalIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(
                    DockerImageName.parse("pgvector/pgvector:0.8.0-pg17")
                            .asCompatibleSubstituteFor("postgres"));

    final UUID task = UUID.randomUUID();
    final UUID run = UUID.randomUUID();
    final ObjectMapper json = new ObjectMapper();
    HikariDataSource ds;
    JdbcTemplate db;
    CountingStore store;
    FakeDispatcher dispatcher;
    RemediationApprovalService service;

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE remediation_request, agent_report, diagnosis_task CASCADE");
        db.update(
                "INSERT INTO diagnosis_task(id,symptom,service,window_start,window_end,status,created_by,created_at,completed_run)"
                        + " VALUES (?,?,?,clock_timestamp()-interval '1 hour',clock_timestamp(),'COMPLETED','operator',clock_timestamp(),?)",
                task,
                "symptom",
                "orders",
                run);
        db.update(
                "INSERT INTO agent_report(run_id,task_id,content,created_at) VALUES (?,?,'{}',clock_timestamp())",
                run,
                task);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/RemediationRequestMapper.xml"));
        var mapper =
                new SqlSessionTemplate(factory.getObject())
                        .getMapper(RemediationRequestMapper.class);
        store = new CountingStore(mapper);
        dispatcher = new FakeDispatcher(false);
        TaskService tasks = mock(TaskService.class);
        when(tasks.get(task))
                .thenReturn(
                        new TaskView(
                                task,
                                "symptom",
                                "orders",
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(60),
                                "COMPLETED",
                                "operator",
                                Instant.EPOCH,
                                null));
        var properties =
                new ActionDispatcherProperties(
                        "https://itsm.example/actions", "t".repeat(32), java.util.List.of(), 900);
        service =
                new RemediationApprovalService(
                        tasks, store, dispatcher, properties, new RemediationActions(properties), json);
    }

    @AfterEach
    void close() {
        ds.close();
    }

    @Test
    void onlyThePublishedCompletedRunCanOwnARequest() {
        db.update("DELETE FROM agent_report WHERE run_id=?", run);
        assertThatThrownBy(() -> create("EXPAND_DB_POOL"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REPORT_NOT_PUBLISHED");
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM remediation_request WHERE task_id=?",
                                Integer.class,
                                task))
                .isZero();
    }

    @Test
    void repeatedIdenticalCreateReturnsTheSameRowAndDifferentParametersAreRejected() {
        var requestId = UUID.randomUUID();
        var parameters = json.createObjectNode().put("service", "orders");
        var first =
                service.create(
                        task,
                        new RemediationCreateCommand(requestId, "EXPAND_DB_POOL", parameters),
                        "operator");
        var replay =
                service.create(
                        task,
                        new RemediationCreateCommand(requestId, "EXPAND_DB_POOL", parameters),
                        "operator");
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM remediation_request WHERE task_id=?",
                                Integer.class,
                                task))
                .isOne();
        var different =
                json.createObjectNode().put("service", "orders").put("window", "other");
        assertThatThrownBy(
                        () ->
                                service.create(
                                        task,
                                        new RemediationCreateCommand(
                                                first.id(), "EXPAND_DB_POOL", different),
                                        "operator"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("REMEDIATION_REQUEST_ID_REUSED");
    }

    @Test
    void approveByAnotherPrincipalDispatchesExactlyOnceAndStoresTheReceipt() {
        var created = create("EXPAND_DB_POOL");
        var decided =
                service.decide(
                        task,
                        created.id(),
                        new RemediationDecision("APPROVE", created.fingerprint()),
                        "approver");

        assertThat(decided.state()).isEqualTo("DISPATCHED");
        assertThat(dispatcher.calls).hasValue(1);
        assertThat(dispatcher.last.get().requestedBy()).isEqualTo("operator");
        assertThat(dispatcher.last.get().decidedBy()).isEqualTo("approver");
        assertThat(decided.receipt()).contains("APPLIED");
        assertThat(stateOf(created.id())).isEqualTo("DISPATCHED");
    }

    @Test
    void concurrentConsumeTakesEffectExactlyOnce() throws Exception {
        var created = create("EXPAND_DB_POOL");
        assertThat(store.decide(task, created.id(), "APPROVE", "approver", created.fingerprint()))
                .isOne();
        dispatcher.block();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var gate = new CyclicBarrier(2);
            Callable<Object> call =
                    () -> {
                        gate.await(5, TimeUnit.SECONDS);
                        try {
                            return service.dispatch(task, created.id());
                        } catch (BusinessException expected) {
                            return expected;
                        }
                    };
            var first = pool.submit(call);
            var second = pool.submit(call);
            assertThat(dispatcher.entered.await(5, TimeUnit.SECONDS)).isTrue();
            org.awaitility.Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> store.consumes.get() == 2);
            dispatcher.release.countDown();
            var left = first.get(10, TimeUnit.SECONDS);
            var right = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(left, right)).filteredOn(value -> value instanceof BusinessException).hasSize(1);
            assertThat(dispatcher.calls).hasValue(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(stateOf(created.id())).isEqualTo("DISPATCHED");
        assertThat(
                        db.queryForObject(
                                "SELECT count(*) FROM remediation_request WHERE task_id=? AND state='DISPATCHED'",
                                Integer.class,
                                task))
                .isOne();
    }

    @Test
    void anExpiredApprovalCannotDispatchAndBecomesExpired() {
        var created = create("EXPAND_DB_POOL");
        assertThat(store.decide(task, created.id(), "APPROVE", "approver", created.fingerprint()))
                .isOne();
        db.update(
                "UPDATE remediation_request SET requested_at=clock_timestamp()-interval '1 minute',"
                        + " deadline_at=clock_timestamp()-interval '30 seconds' WHERE id=?",
                created.id());

        assertThatThrownBy(() -> service.dispatch(task, created.id()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("APPROVAL_EXPIRED");
        assertThat(dispatcher.calls).hasValue(0);
        assertThat(stateOf(created.id())).isEqualTo("EXPIRED");
    }

    @Test
    void tamperedParametersCannotMatchTheApprovedFingerprint() {
        var created = create("EXPAND_DB_POOL");
        assertThat(store.decide(task, created.id(), "APPROVE", "approver", created.fingerprint()))
                .isOne();
        db.update(
                "UPDATE remediation_request SET parameters=CAST(? AS jsonb) WHERE id=?",
                "{\"service\":\"another\"}",
                created.id());

        assertThatThrownBy(() -> service.dispatch(task, created.id()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("FINGERPRINT_MISMATCH");
        assertThat(dispatcher.calls).hasValue(0);
        assertThat(stateOf(created.id())).isEqualTo("APPROVED");
    }

    @Test
    void anUncertainDispatchStaysQueryableAndIsNeverReplayed() {
        var dispatcherUncertain = new FakeDispatcher(false);
        dispatcherUncertain.result = ActionDispatcher.Result.uncertain("DISPATCH_TIMEOUT");
        var properties =
                new ActionDispatcherProperties(
                        "https://itsm.example/actions", "t".repeat(32), java.util.List.of(), 900);
        service =
                new RemediationApprovalService(
                        mockTaskService(),
                        store,
                        dispatcherUncertain,
                        properties,
                        new RemediationActions(properties),
                        json);
        var created = create("EXPAND_DB_POOL");

        var decided =
                service.decide(
                        task,
                        created.id(),
                        new RemediationDecision("APPROVE", created.fingerprint()),
                        "approver");
        assertThat(decided.state()).isEqualTo("UNCERTAIN");
        assertThat(dispatcherUncertain.calls).hasValue(1);

        assertThatThrownBy(() -> service.dispatch(task, created.id()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("APPROVAL_NOT_APPROVED");
        assertThat(dispatcherUncertain.calls).hasValue(1);
        assertThat(service.list(task)).singleElement().extracting("state").isEqualTo("UNCERTAIN");
    }

    @Test
    void theDatabaseAlsoRejectsSelfApprovalAndMalformedFingerprints() {
        var created = create("EXPAND_DB_POOL");
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "UPDATE remediation_request SET decided_by=requested_by WHERE id=?",
                                        created.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(
                        () ->
                                db.update(
                                        "UPDATE remediation_request SET fingerprint=? WHERE id=?",
                                        "not-a-fingerprint",
                                        created.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    private RemediationRequestView create(String action) {
        return service.create(
                task,
                new RemediationCreateCommand(
                        UUID.randomUUID(),
                        action,
                        json.createObjectNode().put("service", "orders")),
                "operator");
    }

    private TaskService mockTaskService() {
        TaskService tasks = mock(TaskService.class);
        when(tasks.get(task))
                .thenReturn(
                        new TaskView(
                                task,
                                "symptom",
                                "orders",
                                Instant.EPOCH,
                                Instant.EPOCH.plusSeconds(60),
                                "COMPLETED",
                                "operator",
                                Instant.EPOCH,
                                null));
        return tasks;
    }

    private String stateOf(UUID id) {
        return db.queryForObject(
                "SELECT state FROM remediation_request WHERE id=?", String.class, id);
    }

    static final class CountingStore extends RemediationRequestStore {
        final AtomicInteger consumes = new AtomicInteger();

        CountingStore(RemediationRequestMapper mapper) {
            super(mapper, io.rcagent.outbox.OutboundEventRecorder.noop());
        }

        @Override
        public int consume(UUID task, UUID id, String fingerprint) {
            int result = super.consume(task, id, fingerprint);
            consumes.incrementAndGet();
            return result;
        }
    }

    static final class FakeDispatcher implements ActionDispatcher {
        final AtomicInteger calls = new AtomicInteger();
        final java.util.concurrent.atomic.AtomicReference<Command> last =
                new java.util.concurrent.atomic.AtomicReference<>();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        volatile Result result = Result.dispatched("{\"status\":\"APPLIED\"}");
        private volatile boolean blocks;

        FakeDispatcher(boolean blocks) {
            this.blocks = blocks;
        }

        void block() {
            blocks = true;
        }

        @Override
        public boolean configured() {
            return true;
        }

        @Override
        public Result dispatch(Command command) {
            calls.incrementAndGet();
            last.set(command);
            entered.countDown();
            if (blocks) {
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            return result;
        }
    }
}
