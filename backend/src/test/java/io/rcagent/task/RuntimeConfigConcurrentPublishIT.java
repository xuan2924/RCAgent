package io.rcagent.task;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.mybatis.UuidTypeHandler;
import java.util.*;
import java.util.concurrent.*;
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

/** Concurrent publishes must all succeed with distinct, gap-free versions instead of colliding on the primary key. */
@Testcontainers
class RuntimeConfigConcurrentPublishIT {
    @Container
    static final PostgreSQLContainer<?> pg =
            new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    HikariDataSource ds;
    JdbcTemplate db;
    RuntimeConfigStore configs;

    @BeforeEach
    void setup() throws Exception {
        ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl());
        ds.setUsername(pg.getUsername());
        ds.setPassword(pg.getPassword());
        ds.setMaximumPoolSize(16);
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.execute("DELETE FROM runtime_config WHERE version > 1");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setTypeHandlers(new UuidTypeHandler());
        factory.setMapperLocations(new ClassPathResource("mappers/RuntimeConfigMapper.xml"));
        configs = new RuntimeConfigStore(new SqlSessionTemplate(factory.getObject()).getMapper(RuntimeConfigMapper.class));
    }

    @AfterEach
    void close() {
        ds.close();
    }

    @Test
    void parallelPublishesAllSucceedWithDistinctContiguousVersions() throws Exception {
        int publishers = 12;
        var barrier = new CyclicBarrier(publishers);
        var versions = new ConcurrentLinkedQueue<Long>();
        try (var pool = Executors.newFixedThreadPool(publishers)) {
            var futures = new ArrayList<Future<?>>();
            for (int i = 0; i < publishers; i++) {
                int lease = 30 + i;
                futures.add(pool.submit(() -> {
                    barrier.await();
                    versions.add(configs.publish(new RuntimeParameters(lease, 600, 3), "admin").version());
                    return null;
                }));
            }
            for (var f : futures) f.get(30, TimeUnit.SECONDS);
        }
        assertThat(versions).hasSize(publishers).doesNotHaveDuplicates();
        assertThat(new TreeSet<>(versions)).containsExactlyElementsOf(
                java.util.stream.LongStream.rangeClosed(2, publishers + 1).boxed().toList());
    }
}
