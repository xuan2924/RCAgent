package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.time.Instant;
import java.util.UUID;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runtime parameters are versioned; a running task keeps the version it was claimed with. */
@Testcontainers
class RuntimeConfigVersioningIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    HikariDataSource ds;
    JdbcTemplate db;
    MyBatisTaskStore tasks;
    MyBatisExecutionStore engine;
    RuntimeConfigStore configs;

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("TRUNCATE diagnosis_task, runtime_config CASCADE");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"), new ClassPathResource("mappers/RuntimeConfigMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        var settings = SchedulingProperties.defaults();
        tasks = new MyBatisTaskStore(session.getMapper(TaskMapper.class), settings);
        engine = new MyBatisExecutionStore(session.getMapper(TaskMapper.class), settings,io.rcagent.outbox.OutboundEventRecorder.noop());
        configs = new RuntimeConfigStore(session.getMapper(RuntimeConfigMapper.class));
    }

    @AfterEach
    void close() {
        ds.close();
    }

    @Test
    void changingParametersCreatesNewVersionAndClaimedTaskKeepsItsOwn() {
        var v1 = configs.publish(new RuntimeParameters(60, 600, 3), "admin");
        tasks.insertManual(new TaskView(UUID.randomUUID(), "s", "orders", Instant.EPOCH, Instant.EPOCH.plusSeconds(60),
                "QUEUED", "admin", Instant.now(), null), "k1", "d1");
        var run = engine.claimBatch(1).stream().findFirst().orElseThrow();
        var v2 = configs.publish(new RuntimeParameters(90, 300, 2), "admin");

        assertThat(v2.version()).isGreaterThan(v1.version());
        assertThat(configs.current().parameters()).isEqualTo(new RuntimeParameters(90, 300, 2));
        assertThat(configs.forTask(run.taskId()).version()).isEqualTo(v1.version());
        assertThat(configs.forTask(run.taskId()).parameters()).isEqualTo(new RuntimeParameters(60, 600, 3));
    }

    @Test
    void parametersRejectOutOfRangeValuesAndCarryNoFreeFormPrompt() {
        assertThatThrownBy(() -> new RuntimeParameters(5, 600, 3)).isInstanceOf(IllegalArgumentException.class);
        assertThat(RuntimeParameters.class.getRecordComponents())
                .allMatch(c -> c.getType() == int.class);
    }
}
