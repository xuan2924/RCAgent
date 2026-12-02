package io.rcagent.alias;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisDomainStore implements DomainStore {
    private final DomainMapper mapper;

    public MyBatisDomainStore(DomainMapper mapper) {
        this.mapper = mapper;
    }

    @Override public Optional<Domain> find(String id) { return mapper.find(id); }

    @Override public void insert(Domain row) { mapper.insert(row); }

    @Override public int update(Domain row) { return mapper.update(row); }

    @Override public int delete(String id) { return mapper.delete(id); }

    @Override public boolean hasAliases(String id) { return mapper.hasAliases(id); }

    @Override public List<Domain> list() { return mapper.list(); }
}
