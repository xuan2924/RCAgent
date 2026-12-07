package io.rcagent.alias;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.rcagent.common.BusinessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;

import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ServiceAliasServiceTest {
    /** In-memory stand-in for the persistence port; real PostgreSQL behavior is covered by the ITs. */
    static class MemoryAliasStore implements AliasStore {
        final Map<String, ServiceAlias> rows = new LinkedHashMap<>();
        @Override public List<ServiceAlias> findAll(Collection<String> aliases) {
            return rows.values().stream().filter(row -> aliases.contains(row.alias()))
                    .sorted(Comparator.comparing(ServiceAlias::alias)
                            .thenComparing(ServiceAlias::sourceSystem)
                            .thenComparing(ServiceAlias::domainId))
                    .toList();
        }
        @Override public void insert(ServiceAlias row, String actor) {
            if (rows.containsKey(row.alias())) throw new DuplicateKeyException("duplicate key");
            rows.put(row.alias(), row);
        }
        @Override public int update(ServiceAlias row, String actor) {
            var existing = rows.get(row.alias());
            if (existing == null || !existing.sourceSystem().equals(row.sourceSystem())
                    || !existing.domainId().equals(row.domainId())) return 0;
            rows.put(row.alias(), row);
            return 1;
        }
        @Override public int delete(String alias, String sourceSystem, String domainId) {
            var existing = rows.get(alias);
            if (existing == null
                    || sourceSystem != null && !sourceSystem.equals(existing.sourceSystem())
                    || domainId != null && !domainId.equals(existing.domainId())) return 0;
            rows.remove(alias);
            return 1;
        }
        @Override public List<ServiceAlias> list(String domainId, String sourceSystem) {
            return rows.values().stream()
                    .filter(row -> domainId == null || row.domainId().equals(domainId))
                    .filter(row -> sourceSystem == null || row.sourceSystem().equals(sourceSystem))
                    .sorted(Comparator.comparing(ServiceAlias::alias)).toList();
        }
    }

    static class CountingAliasStore extends MemoryAliasStore {
        int findAllCalls;
        @Override public List<ServiceAlias> findAll(Collection<String> aliases) {
            findAllCalls++;
            return super.findAll(aliases);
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

    @Test void aliasMappedInTwoDomainsIsExplicitlyAmbiguousWithoutADomain() {
        store.rows.put("a", new ServiceAlias("gateway", "prometheus", "edge", "shop"));
        store.rows.put("b", new ServiceAlias("gateway", "prometheus", "api", "finance"));

        assertThatThrownBy(() -> aliases.resolve("gateway", null))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("AMBIGUOUS_ALIAS");
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(aliases.resolve("gateway", "finance").service()).isEqualTo("api");
    }

    @Test void resolutionUsesTheSourceSystemWhenOneIsGiven() {
        store.rows.put("prom", new ServiceAlias("gateway", "prometheus", "edge", "shop"));
        store.rows.put("zabbix", new ServiceAlias("gateway", "zabbix", "api", "shop"));

        assertThat(aliases.resolve("gateway", null, "zabbix").service()).isEqualTo("api");
        assertThatThrownBy(() -> aliases.resolve("gateway", null, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo("AMBIGUOUS_ALIAS"));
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
        assertThatThrownBy(() -> aliases.delete("order-svc-prom")).isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("ALIAS_NOT_FOUND"));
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

    @Test void oneBatchOfFiftyNamesUsesOneAliasQueryAndSurvivesCacheInvalidation() {
        var counting = new CountingAliasStore();
        var service = new ServiceAliasService(counting);
        for (int i = 0; i < 50; i++) {
            var row = new ServiceAlias("svc-" + i, "prometheus", "canonical-" + i, "shop");
            counting.rows.put(row.alias(), row);
        }
        var names = IntStream.range(0, 50).mapToObj(i -> "svc-" + i).toList();

        assertThat(service.resolveAll(names, null)).hasSize(50);
        assertThat(counting.findAllCalls).as("one batched lookup for the whole alert batch").isEqualTo(1);

        service.resolveAll(names, null);
        assertThat(counting.findAllCalls).as("a warm cache adds no query").isEqualTo(1);

        service.update(new ServiceAlias("svc-0", "prometheus", "changed", "shop"), "admin");
        assertThat(service.resolveAll(names, null).get("svc-0")).isEqualTo("changed");
        assertThat(counting.findAllCalls).as("only the invalidated alias is reloaded").isEqualTo(2);
    }

    /** Simulates losing a concurrent create: findAll saw nothing, then the unique key rejected the insert. */
    static class RacingAliasStore extends MemoryAliasStore {
        final ServiceAlias winner;
        boolean raced;
        RacingAliasStore(ServiceAlias winner) { this.winner = winner; }
        @Override public List<ServiceAlias> findAll(Collection<String> aliases) {
            if (!raced) return List.of();
            return super.findAll(aliases);
        }
        @Override public void insert(ServiceAlias row, String actor) {
            raced = true;
            rows.put(winner.alias(), winner);
            throw new DuplicateKeyException("duplicate key value violates unique constraint");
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
