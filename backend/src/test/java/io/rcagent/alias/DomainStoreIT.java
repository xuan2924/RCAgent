package io.rcagent.alias;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class DomainStoreIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.0-pg17").asCompatibleSubstituteFor("postgres"));

    @Test void storeRoundTripsAndProtectsDomainsReferencedByAliases() throws Exception {
        var ds = new HikariDataSource();
        ds.setJdbcUrl(pg.getJdbcUrl()); ds.setUsername(pg.getUsername()); ds.setPassword(pg.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        var jdbc = new JdbcTemplate(ds);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setMapperLocations(new ClassPathResource("mappers/DomainMapper.xml"));
        DomainStore store = new MyBatisDomainStore(new SqlSessionTemplate(factory.getObject()).getMapper(DomainMapper.class));

        store.insert(new Domain("shop", "Shop"));
        store.insert(new Domain("finance", "Finance"));
        assertThatThrownBy(() -> store.insert(new Domain("shop", "Dup"))).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(store.find("shop")).contains(new Domain("shop", "Shop"));
        assertThat(store.list()).extracting(Domain::id).containsExactly("finance", "shop");

        assertThat(store.update(new Domain("shop", "Online Shop"))).isEqualTo(1);
        assertThat(store.update(new Domain("missing", "X"))).isZero();
        assertThat(store.find("shop").orElseThrow().name()).isEqualTo("Online Shop");

        jdbc.update("INSERT INTO service_alias(alias,source_system,canonical_service,domain_id,updated_by) VALUES ('a','zabbix','orders','shop','admin')");
        assertThat(store.hasAliases("shop")).isTrue();
        assertThat(store.hasAliases("finance")).isFalse();
        assertThatThrownBy(() -> store.delete("shop")).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(store.delete("finance")).isEqualTo(1);
        assertThat(store.delete("finance")).isZero();
    }
}
