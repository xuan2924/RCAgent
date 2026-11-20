package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.BusinessException;
import io.rcagent.common.mybatis.UuidTypeHandler;
import io.rcagent.telemetry.DiagnosticRateLimit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.containers.GenericContainer;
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
    @Container static final GenericContainer<?> redis = new GenericContainer<>("redis:7.4.2-alpine").withExposedPorts(6379);

    @EnableTransactionManagement
    static class Config {
        @Bean HikariDataSource dataSource() {
            var ds = new HikariDataSource();
            ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword());
            return ds;
        }
        @Bean DataSourceTransactionManager transactions(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean TaskStore store(DataSource ds) throws Exception {
            var factory = new SqlSessionFactoryBean(); factory.setDataSource(ds);
            factory.setTypeHandlers(new UuidTypeHandler()); factory.setMapperLocations(new ClassPathResource("mappers/TaskMapper.xml"));
            return new MyBatisTaskStore(new SqlSessionTemplate(factory.getObject()).getMapper(TaskMapper.class));
        }
        @Bean LettuceConnectionFactory redisConnections() { return new LettuceConnectionFactory(redis.getHost(),redis.getMappedPort(6379)); }
        @Bean StringRedisTemplate template(LettuceConnectionFactory connections) { return new StringRedisTemplate(connections); }
    }

    @Test void concurrentMissesShareAdmissionAndCommitOneTaskAndOutbox() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var ds = context.getBean(DataSource.class);
            Flyway.configure().dataSource(ds).load().migrate();
            var db = new JdbcTemplate(ds);
            var initialMisses = new CyclicBarrier(100);
            var limits = new DiagnosticRateLimit(context.getBean(StringRedisTemplate.class)) {
                @Override public void admit(String actor,String key) {
                    if (key.equals("first")) {
                        try { initialMisses.await(30,TimeUnit.SECONDS); }
                        catch (Exception e) { throw new AssertionError("expected 100 simultaneous first lookups",e); }
                    }
                    super.admit(actor,key);
                }
            };
            var service = new TaskService(context.getBean(TaskStore.class),mock(ExecutionStore.class),limits);
            var start = Instant.parse("2026-01-01T00:00:00Z");
            var first = new TaskRequest("timeout","orders",start,start.plusSeconds(60),"first");
            try (var pool = new ThreadPoolExecutor(100,100,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(100))) {
                var futures = new ArrayList<Future<TaskView>>();
                for (int i=0;i<100;i++) futures.add(pool.submit(() -> service.create(first,"admin")));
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
    private static void assertCounts(JdbcTemplate db,int expected) {
        assertThat(db.queryForObject("SELECT count(*) FROM diagnosis_task",Integer.class)).isEqualTo(expected);
        assertThat(db.queryForObject("SELECT count(*) FROM task_outbox",Integer.class)).isEqualTo(expected);
    }
}
