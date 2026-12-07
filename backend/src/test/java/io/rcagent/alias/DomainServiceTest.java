package io.rcagent.alias;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.rcagent.common.BusinessException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class DomainServiceTest {
    /** In-memory stand-in for the persistence port; real PostgreSQL behavior is covered by the IT. */
    static class MemoryDomainStore implements DomainStore {
        final Map<String, Domain> rows = new HashMap<>();
        boolean aliasesReference;
        @Override public Optional<Domain> find(String id) { return Optional.ofNullable(rows.get(id)); }
        @Override public void insert(Domain row) {
            if (rows.containsKey(row.id())) throw new org.springframework.dao.DataIntegrityViolationException("duplicate");
            rows.put(row.id(), row);
        }
        @Override public int update(Domain row) { return rows.replace(row.id(), row) == null ? 0 : 1; }
        @Override public int delete(String id) {
            if (aliasesReference) throw new org.springframework.dao.DataIntegrityViolationException("foreign key");
            return rows.remove(id) == null ? 0 : 1;
        }
        @Override public List<Domain> list() {
            return rows.values().stream().sorted(Comparator.comparing(Domain::id)).toList();
        }
    }

    private final MemoryDomainStore store = new MemoryDomainStore();
    private final DomainService domains = new DomainService(store);

    @Test void createdDomainIsListedAndDuplicateIdIs409() {
        domains.create(new Domain("shop", "Shop"));
        domains.create(new Domain("finance", "Finance"));

        assertThat(domains.list()).extracting(Domain::id).containsExactly("finance", "shop");
        assertThatThrownBy(() -> domains.create(new Domain("shop", "Other")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("DOMAIN_CONFLICT");
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                });
    }

    @Test void updateRenamesAnExistingDomainAndUnknownIs404() {
        domains.create(new Domain("shop", "Shop"));

        domains.update(new Domain("shop", "Online Shop"));

        assertThat(domains.list().get(0).name()).isEqualTo("Online Shop");
        assertThatThrownBy(() -> domains.update(new Domain("missing", "X")))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("DOMAIN_NOT_FOUND"));
    }

    @Test void domainStillReferencedByAliasesCannotBeDeleted() {
        domains.create(new Domain("shop", "Shop"));
        store.aliasesReference = true;

        assertThatThrownBy(() -> domains.delete("shop"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("DOMAIN_IN_USE");
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(domains.list()).hasSize(1);

        store.aliasesReference = false;
        domains.delete("shop");
        assertThat(domains.list()).isEmpty();
        assertThatThrownBy(() -> domains.delete("shop"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo("DOMAIN_NOT_FOUND"));
    }
}
