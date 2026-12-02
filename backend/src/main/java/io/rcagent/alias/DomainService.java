package io.rcagent.alias;

import io.rcagent.common.BusinessException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class DomainService {
    private final DomainStore store;

    public DomainService(DomainStore store) {
        this.store = store;
    }

    public void create(Domain row) {
        if (store.find(row.id()).isPresent()) {
            throw new BusinessException("DOMAIN_CONFLICT", "业务域标识已存在", HttpStatus.CONFLICT);
        }
        store.insert(row);
    }

    public void update(Domain row) {
        if (store.update(row) == 0) throw notFound();
    }

    public void delete(String id) {
        if (store.find(id).isEmpty()) throw notFound();
        if (store.hasAliases(id)) {
            throw new BusinessException("DOMAIN_IN_USE", "业务域仍被服务别名引用，无法删除", HttpStatus.CONFLICT);
        }
        if (store.delete(id) == 0) throw notFound();
    }

    public List<Domain> list() {
        return store.list();
    }

    private static BusinessException notFound() {
        return new BusinessException("DOMAIN_NOT_FOUND", "业务域不存在", HttpStatus.NOT_FOUND);
    }
}
