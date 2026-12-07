package io.rcagent.alias;

import java.util.Collection;
import java.util.List;

/** Persistence port for service aliases. */
public interface AliasStore {
    /** Every mapping whose alias is in {@code aliases}, ordered by alias, source system and domain. */
    List<ServiceAlias> findAll(Collection<String> aliases);

    void insert(ServiceAlias row, String actor);

    /** Returns the number of rows changed (0 when the composite key does not exist). */
    int update(ServiceAlias row, String actor);

    /** Returns the number of rows removed (0 when no row matches); null filters are ignored. */
    int delete(String alias, String sourceSystem, String domainId);

    /** Aliases ordered by alias; null filters list every value. */
    List<ServiceAlias> list(String domainId, String sourceSystem);
}
