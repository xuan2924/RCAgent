package io.rcagent.alias;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import io.rcagent.common.BusinessException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** Real PostgreSQL: two simultaneous creates of one alias must end as one row plus ALIAS_CONFLICT, never a 500. */
@Testcontainers
class ServiceAliasConcurrencyIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    private JdbcTemplate jdbc;

    private ServiceAliasService migratedService() throws Exception {
        var ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword());
        ds.setMaximumPoolSize(4);
        Flyway.configure().dataSource(ds).cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = new JdbcTemplate((DataSource) ds);
        jdbc.update("INSERT INTO domain(id,name) VALUES ('shop','Shop')");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setMapperLocations(new ClassPathResource("mappers/AliasMapper.xml"));
        var store = new MyBatisAliasStore(new SqlSessionTemplate(factory.getObject()).getMapper(AliasMapper.class));
        return new ServiceAliasService(store);
    }

    private static List<Object> raceCreates(ServiceAliasService service, ServiceAlias a, ServiceAlias b) throws Exception {
        var barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (ServiceAlias row : List.of(a, b)) {
                Callable<Object> task = () -> {
                    barrier.await();
                    try { service.create(row, "admin"); return "created"; }
                    catch (RuntimeException e) { return e; }
                };
                futures.add(pool.submit(task));
            }
            List<Object> outcomes = new ArrayList<>();
            for (var f : futures) outcomes.add(f.get());
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void twoConcurrentCreatesWithDifferentMappingsYieldOneWinnerAndAliasConflict() throws Exception {
        var service = migratedService();
        for (int round = 0; round < 20; round++) {
            String alias = "order-svc-" + round;
            var outcomes = raceCreates(service,
                    new ServiceAlias(alias, "prometheus", "orders", "shop"),
                    new ServiceAlias(alias, "prometheus", "billing", "shop"));

            assertThat(outcomes).as("round %d", round).filteredOn(o -> "created".equals(o)).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o instanceof RuntimeException).singleElement()
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.code()).isEqualTo("ALIAS_CONFLICT");
                        assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    });
            assertThat(jdbc.queryForObject("SELECT count(*) FROM service_alias WHERE alias = ?", Integer.class, alias)).isEqualTo(1);
        }
    }

    @Test void twoConcurrentCreatesWithTheIdenticalMappingBothSucceed() throws Exception {
        var service = migratedService();
        for (int round = 0; round < 20; round++) {
            var row = new ServiceAlias("same-" + round, "zabbix", "orders", "shop");
            var outcomes = raceCreates(service, row, row);

            assertThat(outcomes).as("round %d", round).containsExactly("created", "created");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM service_alias WHERE alias = ?", Integer.class, row.alias())).isEqualTo(1);
        }
    }
}
