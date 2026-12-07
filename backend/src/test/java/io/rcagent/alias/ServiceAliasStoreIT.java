package io.rcagent.alias;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class ServiceAliasStoreIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    private AliasStore migratedStore(JdbcTemplate[] jdbc) throws Exception {
        var ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc[0] = new JdbcTemplate((DataSource) ds);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setMapperLocations(new ClassPathResource("mappers/AliasMapper.xml"));
        return new MyBatisAliasStore(new SqlSessionTemplate(factory.getObject()).getMapper(AliasMapper.class));
    }

    @Test void storeRoundTripsUpdatesDeletesAndEnforcesTheDomainForeignKey() throws Exception {
        var jdbc = new JdbcTemplate[1];
        var store = migratedStore(jdbc);
        jdbc[0].update("INSERT INTO domain(id,name) VALUES ('shop','Shop'),('finance','Finance')");
        var row = new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop");

        store.insert(row, "admin");
        assertThat(store.findAll(List.of("order-svc-prom"))).containsExactly(row);
        assertThatThrownBy(() -> store.insert(row, "admin")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> store.insert(new ServiceAlias("x", "zabbix", "orders", "nope"), "admin"))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(store.update(new ServiceAlias("order-svc-prom", "prometheus", "billing", "shop"), "ops")).isEqualTo(1);
        assertThat(store.update(new ServiceAlias("missing", "zabbix", "billing", "shop"), "ops")).isZero();
        assertThat(store.findAll(List.of("order-svc-prom")).getFirst().canonicalService()).isEqualTo("billing");

        store.insert(new ServiceAlias("a-alias", "itsm", "ledger", "finance"), "admin");
        assertThat(store.list(null, null)).extracting(ServiceAlias::alias).containsExactly("a-alias", "order-svc-prom");
        assertThat(store.list("shop", null)).extracting(ServiceAlias::alias).containsExactly("order-svc-prom");
        assertThat(store.list(null, "itsm")).extracting(ServiceAlias::alias).containsExactly("a-alias");

        assertThat(store.delete("order-svc-prom", null, null)).isEqualTo(1);
        assertThat(store.delete("order-svc-prom", null, null)).isZero();
    }
}
