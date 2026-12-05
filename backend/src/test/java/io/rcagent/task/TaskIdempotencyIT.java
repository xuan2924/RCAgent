package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Testcontainers
class TaskIdempotencyIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean HikariDataSource dataSource() {
            var ds = new HikariDataSource();
            ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword());
            return ds;
        }
        @Bean DataSourceTransactionManager transactions(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean MyBatisTaskStore store(DataSource ds) throws Exception {
            var factory = new SqlSessionFactoryBean(); factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler()); factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"));
            return new MyBatisTaskStore(new SqlSessionTemplate(factory.getObject()).getMapper(TaskMapper.class),SchedulingProperties.defaults());
        }
    }

    @Test void concurrentMissesCommitOneTaskWithoutNotifications() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var ds = context.getBean(DataSource.class);
            Flyway.configure().dataSource(ds).load().migrate();
            var db = new JdbcTemplate(ds);
            db.execute("TRUNCATE diagnosis_task CASCADE");
            var startGate = new CyclicBarrier(100);
            var service = new TaskService(context.getBean(MyBatisTaskStore.class),mock(ExecutionStore.class),new io.rcagent.alias.ServiceAliasService(mock(io.rcagent.alias.AliasStore.class)), event -> {});
            var start = Instant.parse("2026-01-01T00:00:00Z");
            var first = new TaskRequest("timeout","orders",start,start.plusSeconds(60),"first");
            try (var pool = new ThreadPoolExecutor(100,100,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(100))) {
                var futures = new ArrayList<Future<TaskView>>();
                for (int i=0;i<100;i++) futures.add(pool.submit(() -> { startGate.await(30,TimeUnit.SECONDS); return service.create(first,"admin"); }));
                var ids = new HashSet<UUID>();
                for (var future : futures) ids.add(future.get(60,TimeUnit.SECONDS).id());
                assertThat(ids).hasSize(1);
            }
            assertCounts(db,1);
            assertThatThrownBy(() -> service.create(new TaskRequest("other","orders",start,first.end(),"first"),"admin"))
                    .isInstanceOfSatisfying(BusinessException.class,e -> assertThat(e.status().value()).isEqualTo(409));
            service.create(new TaskRequest("timeout","orders",start,first.end(),"second"),"admin");
            assertCounts(db,2);
        }
    }
    @Test void sameRequestIdWithDifferentOrMissingDomainIsAnIdempotencyConflict() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var ds = context.getBean(DataSource.class);
            Flyway.configure().dataSource(ds).load().migrate();
            var db = new JdbcTemplate(ds);
            db.execute("TRUNCATE diagnosis_task CASCADE");
            var service = new TaskService(context.getBean(MyBatisTaskStore.class),mock(ExecutionStore.class),new io.rcagent.alias.ServiceAliasService(mock(io.rcagent.alias.AliasStore.class)), event -> {});
            var start = Instant.parse("2026-01-01T00:00:00Z");
            var end = start.plusSeconds(60);
            var first = service.create(new TaskRequest("timeout","orders",start,end,"domain-req","payments"),"admin");
            assertThat(service.create(new TaskRequest("timeout","orders",start,end,"domain-req","payments"),"admin").id()).isEqualTo(first.id());
            for (String other : new String[] {"ops", null}) {
                assertThatThrownBy(() -> service.create(new TaskRequest("timeout","orders",start,end,"domain-req",other),"admin"))
                        .isInstanceOfSatisfying(BusinessException.class,e -> {
                            assertThat(e.code()).isEqualTo("TASK_IDEMPOTENCY_CONFLICT");
                            assertThat(e.status().value()).isEqualTo(409);
                        });
            }
            assertCounts(db,1);
        }
    }
    private static void assertCounts(JdbcTemplate db,int expected) {
        assertThat(db.queryForObject("SELECT count(*) FROM diagnosis_task",Integer.class)).isEqualTo(expected);
    }
}
