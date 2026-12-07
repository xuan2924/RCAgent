package io.rcagent.alias;

import io.rcagent.common.BusinessException;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class DomainService {
    private final DomainStore store;

    public DomainService(DomainStore store) {
        this.store = store;
    }

    /** The primary key decides races: no check-then-insert window can turn a duplicate into a 500. */
    public void create(Domain row) {
        try {
            store.insert(row);
        } catch (DataIntegrityViolationException duplicate) {
            throw new BusinessException("DOMAIN_CONFLICT", "业务域标识已存在", HttpStatus.CONFLICT);
        }
    }

    public void update(Domain row) {
        if (store.update(row) == 0) throw notFound();
    }

    /** The alias foreign key protects in-use domains; the constraint, not a pre-check, decides the race. */
    public void delete(String id) {
        try {
            if (store.delete(id) == 0) throw notFound();
        } catch (DataIntegrityViolationException inUse) {
            throw new BusinessException("DOMAIN_IN_USE", "业务域仍被服务别名引用，无法删除", HttpStatus.CONFLICT);
        }
    }

    public List<Domain> list() {
        return store.list();
    }

    private static BusinessException notFound() {
        return new BusinessException("DOMAIN_NOT_FOUND", "业务域不存在", HttpStatus.NOT_FOUND);
    }
}
