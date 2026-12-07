package io.rcagent.alias;

import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class MyBatisAliasStore implements AliasStore {
    private final AliasMapper mapper;

    public MyBatisAliasStore(AliasMapper mapper) {
        this.mapper = mapper;
    }

    @Override public List<ServiceAlias> findAll(Collection<String> aliases) {
        return aliases.isEmpty() ? List.of() : mapper.findAll(aliases);
    }

    @Override public void insert(ServiceAlias row, String actor) { mapper.insert(row, actor); }

    @Override public int update(ServiceAlias row, String actor) { return mapper.update(row, actor); }

    @Override public int delete(String alias, String sourceSystem, String domainId) {
        return mapper.delete(alias, sourceSystem, domainId);
    }

    @Override public List<ServiceAlias> list(String domainId, String sourceSystem) {
        return mapper.list(domainId, sourceSystem);
    }
}
