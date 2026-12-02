package io.rcagent.alias;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.rcagent.common.BusinessException;
import org.springframework.http.HttpStatus;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ServiceAliasServiceTest {
    /** In-memory stand-in for the persistence port; real PostgreSQL behavior is covered by the IT. */
    static class MemoryAliasStore implements AliasStore {
        final Map<String, ServiceAlias> rows = new HashMap<>();
        @Override public Optional<ServiceAlias> find(String alias) { return Optional.ofNullable(rows.get(alias)); }
        @Override public void insert(ServiceAlias row, String actor) { rows.put(row.alias(), row); }
        @Override public int update(ServiceAlias row, String actor) { return rows.replace(row.alias(), row) == null ? 0 : 1; }
        @Override public int delete(String alias) { return rows.remove(alias) == null ? 0 : 1; }
        @Override public java.util.List<ServiceAlias> list(String domainId) {
            return rows.values().stream().filter(r -> domainId == null || r.domainId().equals(domainId))
                    .sorted(java.util.Comparator.comparing(ServiceAlias::alias)).toList();
        }
    }

    private final MemoryAliasStore store = new MemoryAliasStore();
    private final ServiceAliasService aliases = new ServiceAliasService(store);

    @Test void aliasResolvesToCanonicalServiceAndKeepsTheOriginalInput() {
        store.rows.put("order-svc-prom", new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop"));

        var result = aliases.resolve("order-svc-prom", null);

        assertThat(result.input()).isEqualTo("order-svc-prom");
        assertThat(result.service()).isEqualTo("orders");
        assertThat(result.domain()).isEqualTo("shop");
        assertThat(result.aliased()).isTrue();
    }

    @Test void unknownNameIsUsedAsIsAndReportedAsNotAliased() {
        var result = aliases.resolve("payments", null);

        assertThat(result.input()).isEqualTo("payments");
        assertThat(result.service()).isEqualTo("payments");
        assertThat(result.domain()).isNull();
        assertThat(result.aliased()).isFalse();
    }

    @Test void aliasFromAnotherDomainIsRejectedAsCrossDomain() {
        store.rows.put("order-svc-prom", new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop"));

        assertThatThrownBy(() -> aliases.resolve("order-svc-prom", "finance"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("CROSS_DOMAIN_DENIED");
                    assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN);
                });
    }

    @Test void aliasInTheRequestedDomainResolvesNormally() {
        store.rows.put("order-svc-prom", new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop"));

        assertThat(aliases.resolve("order-svc-prom", "shop").service()).isEqualTo("orders");
    }

    @Test void aliasMappedToTwoCanonicalServicesIsRejectedAsConflict() {
        aliases.create(new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop"), "admin");

        assertThatThrownBy(() -> aliases.create(new ServiceAlias("order-svc-prom", "prometheus", "billing", "shop"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("ALIAS_CONFLICT");
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(aliases.resolve("order-svc-prom", null).service()).isEqualTo("orders");
    }

    @Test void updateReplacesTheMappingOfAnExistingAliasOnly() {
        aliases.create(new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop"), "admin");

        aliases.update(new ServiceAlias("order-svc-prom", "prometheus", "billing", "shop"), "admin");

        assertThat(aliases.resolve("order-svc-prom", null).service()).isEqualTo("billing");
        assertThatThrownBy(() -> aliases.update(new ServiceAlias("missing", "zabbix", "orders", "shop"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("ALIAS_NOT_FOUND");
                    assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND);
                });
    }

    @Test void deletedAliasFallsBackToPassThroughAndDeletingAgainIs404() {
        aliases.create(new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop"), "admin");

        aliases.delete("order-svc-prom");

        assertThat(aliases.resolve("order-svc-prom", null).aliased()).isFalse();
        assertThatThrownBy(() -> aliases.delete("order-svc-prom"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("ALIAS_NOT_FOUND"));
    }

    @Test void listIsOrderedAndCanBeFilteredByDomain() {
        aliases.create(new ServiceAlias("b-alias", "zabbix", "orders", "shop"), "admin");
        aliases.create(new ServiceAlias("a-alias", "itsm", "ledger", "finance"), "admin");
        aliases.create(new ServiceAlias("c-alias", "prometheus", "cart", "shop"), "admin");

        assertThat(aliases.list(null)).extracting(ServiceAlias::alias).containsExactly("a-alias", "b-alias", "c-alias");
        assertThat(aliases.list("shop")).extracting(ServiceAlias::alias).containsExactly("b-alias", "c-alias");
    }

    @Test void registeringTheIdenticalMappingAgainIsIdempotent() {
        var row = new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop");
        aliases.create(row, "admin");
        aliases.create(row, "admin");

        assertThat(aliases.resolve("order-svc-prom", null).service()).isEqualTo("orders");
    }

    /** Simulates losing a concurrent create: find saw nothing, then the unique key rejected the insert. */
    static class RacingAliasStore extends MemoryAliasStore {
        final ServiceAlias winner;
        boolean raced;
        RacingAliasStore(ServiceAlias winner) { this.winner = winner; }
        @Override public Optional<ServiceAlias> find(String alias) { return raced ? super.find(alias) : Optional.empty(); }
        @Override public void insert(ServiceAlias row, String actor) {
            raced = true;
            rows.put(winner.alias(), winner);
            throw new org.springframework.dao.DuplicateKeyException("duplicate key value violates unique constraint");
        }
    }

    @Test void losingAConcurrentInsertWithADifferentMappingIsAlias409NotA500() {
        var service = new ServiceAliasService(new RacingAliasStore(new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop")));

        assertThatThrownBy(() -> service.create(new ServiceAlias("order-svc-prom", "prometheus", "billing", "shop"), "admin"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("ALIAS_CONFLICT");
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                });
    }

    @Test void losingAConcurrentInsertWithTheIdenticalMappingIsStillIdempotent() {
        var row = new ServiceAlias("order-svc-prom", "prometheus", "orders", "shop");
        var service = new ServiceAliasService(new RacingAliasStore(row));

        service.create(row, "admin");
    }
}
