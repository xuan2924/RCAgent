package io.rcagent.alias;

import java.util.List;
import java.util.Optional;

/** Persistence port for business domains. */
public interface DomainStore {
    Optional<Domain> find(String id);

    void insert(Domain row);

    /** Returns the number of rows changed (0 when the domain does not exist). */
    int update(Domain row);

    /** Returns the number of rows removed (0 when the domain does not exist). */
    int delete(String id);

    boolean hasAliases(String id);

    /** Domains ordered by id. */
    List<Domain> list();
}
