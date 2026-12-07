package io.rcagent.alias;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.BusinessException;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.mybatis.spring.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

import java.util.*;
import java.util.concurrent.*;

/**
 * Real PostgreSQL: concurrent domain maintenance relies on the primary key and the alias foreign key, so a lost race
 * becomes a clear DOMAIN_CONFLICT / DOMAIN_IN_USE / ALIAS_DOMAIN_UNKNOWN response, never an uncaught 500.
 */
@Testcontainers
class DomainConcurrencyIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    private JdbcTemplate jdbc;
    private DomainService domains;
    private ServiceAliasService aliases;

    private void migrate() throws Exception {
        var ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword());
        ds.setMaximumPoolSize(8);
        Flyway.configure().dataSource(ds).cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = new JdbcTemplate(ds);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setMapperLocations(new ClassPathResource("mappers/AliasMapper.xml"),
                new ClassPathResource("mappers/DomainMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        domains = new DomainService(new MyBatisDomainStore(session.getMapper(DomainMapper.class)));
        aliases = new ServiceAliasService(new MyBatisAliasStore(session.getMapper(AliasMapper.class)));
    }

    @BeforeEach
    void setUp() throws Exception {
        migrate();
    }

    private static List<Object> race(Callable<Object> first, Callable<Object> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<Future<Object>>();
            for (var job : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    barrier.await();
                    try { return job.call(); }
                    catch (RuntimeException failure) { return failure; }
                }));
            }
            var outcomes = new ArrayList<Object>();
            for (var future : futures) outcomes.add(future.get(60, TimeUnit.SECONDS));
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void twoConcurrentCreatesOfOneDomainYieldOneWinnerAndOneConflict() throws Exception {
        var outcomes = race(() -> { domains.create(new Domain("shop", "Shop")); return "created"; },
                () -> { domains.create(new Domain("shop", "Other")); return "created"; });

        assertThat(outcomes).filteredOn("created"::equals).hasSize(1);
        assertThat(outcomes).filteredOn(BusinessException.class::isInstance).singleElement()
                .isInstanceOfSatisfying(BusinessException.class, failure -> {
                    assertThat(failure.code()).isEqualTo("DOMAIN_CONFLICT");
                    assertThat(failure.status()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM domain WHERE id='shop'", Integer.class)).isEqualTo(1);
    }

    @Test void aDeleteRacingAnAliasCreateAlwaysEndsInABusinessError() throws Exception {
        for (int round = 0; round < 20; round++) {
            String domain = "d" + round;
            domains.create(new Domain(domain, domain));
            var outcomes = race(
                    () -> { domains.delete(domain); return "deleted"; },
                    () -> { aliases.create(new ServiceAlias("alias-" + domain, "prometheus", "orders", domain), "admin"); return "created"; });

            assertThat(outcomes).as("round %d", round).hasSize(2);
            if (outcomes.contains("deleted")) {
                assertThat(outcomes).filteredOn(BusinessException.class::isInstance).singleElement()
                        .isInstanceOfSatisfying(BusinessException.class, failure -> {
                            assertThat(failure.code()).isEqualTo("ALIAS_DOMAIN_UNKNOWN");
                            assertThat(failure.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                        });
                assertThat(jdbc.queryForObject("SELECT count(*) FROM service_alias WHERE domain_id=?", Integer.class, domain))
                        .as("no alias survives its deleted domain").isZero();
            } else {
                assertThat(outcomes).contains("created");
                assertThat(outcomes).filteredOn(BusinessException.class::isInstance).singleElement()
                        .isInstanceOfSatisfying(BusinessException.class, failure -> {
                            assertThat(failure.code()).isEqualTo("DOMAIN_IN_USE");
                            assertThat(failure.status()).isEqualTo(HttpStatus.CONFLICT);
                        });
                assertThat(jdbc.queryForObject("SELECT count(*) FROM domain WHERE id=?", Integer.class, domain))
                        .as("an in-use domain survives").isEqualTo(1);
            }
        }
    }
}
