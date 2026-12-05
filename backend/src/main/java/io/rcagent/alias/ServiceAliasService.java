package io.rcagent.alias;

import io.rcagent.common.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class ServiceAliasService {
    /** Original input plus its resolution; domain is null when the input was not an alias. */
    @Schema(name = "ServiceAliasResolution")
    public record Resolution(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String input,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String service,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String domain,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean aliased) {}

    private final AliasStore store;

    public ServiceAliasService(AliasStore store) {
        this.store = store;
    }

    /** Registers an alias. The same mapping again is a no-op; a different mapping for the alias is a conflict. */
    public void create(ServiceAlias row, String actor) {
        var existing = store.find(row.alias());
        if (existing.isPresent()) {
            if (existing.get().equals(row)) return;
            throw new BusinessException("ALIAS_CONFLICT", "别名已映射到其他规范服务或业务域", HttpStatus.CONFLICT);
        }
        try {
            store.insert(row, actor);
        } catch (org.springframework.dao.DuplicateKeyException lostRace) {
            // A concurrent create committed first; judge against the committed row instead of surfacing a 500.
            if (store.find(row.alias()).filter(row::equals).isPresent()) return;
            throw new BusinessException("ALIAS_CONFLICT", "别名已映射到其他规范服务或业务域", HttpStatus.CONFLICT);
        }
    }

    /** Replaces the mapping of an existing alias; an unknown alias is a 404, never an implicit create. */
    public void update(ServiceAlias row, String actor) {
        if (store.update(row, actor) == 0) throw notFound();
    }

    public void delete(String alias) {
        if (store.delete(alias) == 0) throw notFound();
    }

    public java.util.List<ServiceAlias> list(String domainId) {
        return store.list(domainId);
    }

    private static BusinessException notFound() {
        return new BusinessException("ALIAS_NOT_FOUND", "别名不存在", HttpStatus.NOT_FOUND);
    }

    public Resolution resolve(String input, String requestedDomain) {
        return store.find(input)
                .map(row -> {
                    if (requestedDomain != null && !requestedDomain.equals(row.domainId())) {
                        throw new BusinessException("CROSS_DOMAIN_DENIED", "别名不属于所请求的业务域", HttpStatus.FORBIDDEN);
                    }
                    return new Resolution(input, row.canonicalService(), row.domainId(), true);
                })
                .orElseGet(() -> new Resolution(input, input, null, false));
    }
}
