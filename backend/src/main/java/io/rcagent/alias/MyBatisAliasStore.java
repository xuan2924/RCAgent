package io.rcagent.alias;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisAliasStore implements AliasStore {
    private final AliasMapper mapper;

    public MyBatisAliasStore(AliasMapper mapper) {
        this.mapper = mapper;
    }

    @Override public Optional<ServiceAlias> find(String alias) { return mapper.find(alias); }

    @Override public void insert(ServiceAlias row, String actor) { mapper.insert(row, actor); }

    @Override public int update(ServiceAlias row, String actor) { return mapper.update(row, actor); }

    @Override public int delete(String alias) { return mapper.delete(alias); }

    @Override public List<ServiceAlias> list(String domainId) { return mapper.list(domainId); }
}
