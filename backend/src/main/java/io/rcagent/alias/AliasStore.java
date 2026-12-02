package io.rcagent.alias;

import java.util.List;
import java.util.Optional;

/** Persistence port for service aliases. */
public interface AliasStore {
    Optional<ServiceAlias> find(String alias);

    void insert(ServiceAlias row, String actor);

    /** Returns the number of rows changed (0 when the alias does not exist). */
    int update(ServiceAlias row, String actor);

    /** Returns the number of rows removed (0 when the alias does not exist). */
    int delete(String alias);

    /** Aliases ordered by alias name; a null domain lists every domain. */
    List<ServiceAlias> list(String domainId);
}
