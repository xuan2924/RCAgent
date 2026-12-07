package io.rcagent.alias;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

/** Real PostgreSQL: the alias key is scoped by (source_system, domain_id, alias), so gateway/api may coexist. */
@Testcontainers
class ServiceAliasScopedKeyIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    private AliasStore migratedStore(JdbcTemplate[] jdbc) throws Exception {
        var ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc[0] = new JdbcTemplate(ds);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setMapperLocations(new ClassPathResource("mappers/AliasMapper.xml"));
        return new MyBatisAliasStore(new SqlSessionTemplate(factory.getObject()).getMapper(AliasMapper.class));
    }

    @Test void theSameAliasCanCoexistAcrossDomainsAndSourceSystems() throws Exception {
        var jdbc = new JdbcTemplate[1];
        var store = migratedStore(jdbc);
        jdbc[0].update("INSERT INTO domain(id,name) VALUES ('shop','Shop'),('finance','Finance')");

        store.insert(new ServiceAlias("gateway", "prometheus", "edge", "shop"), "admin");
        store.insert(new ServiceAlias("gateway", "prometheus", "api", "finance"), "admin");

        assertThat(store.findAll(List.of("gateway"))).extracting(ServiceAlias::domainId)
                .containsExactly("finance", "shop");
        assertThat(store.delete("gateway", "prometheus", "finance")).isEqualTo(1);
        assertThat(store.findAll(List.of("gateway"))).extracting(ServiceAlias::domainId).containsExactly("shop");
    }
}
