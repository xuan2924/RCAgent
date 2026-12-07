package io.rcagent.alias;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.rcagent.common.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.*;

/**
 * CMDB service-name normalization catalog, not a tenant security boundary. Resolution is cached per node for a short
 * TTL and invalidated on writes; a batch resolves every alert in one query.
 */
@Service
public class ServiceAliasService {
    /** Original input plus its resolution; domain is null when the input was not an alias. */
    @Schema(name = "ServiceAliasResolution")
    public record Resolution(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String input,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String service,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) String domain,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean aliased) {}

    static final Duration CACHE_TTL = Duration.ofSeconds(30);
    private final AliasStore store;
    private final Cache<String, List<ServiceAlias>> cache =
            Caffeine.newBuilder().expireAfterWrite(CACHE_TTL).maximumSize(10_000).build();

    public ServiceAliasService(AliasStore store) {
        this.store = store;
    }

    /** The database unique key decides conflicts; a concurrent identical create is still idempotent. */
    public void create(ServiceAlias row, String actor) {
        try {
            store.insert(row, actor);
        } catch (DuplicateKeyException duplicate) {
            if (store.findAll(List.of(row.alias())).stream().anyMatch(row::equals)) return;
            throw conflict();
        } catch (DataIntegrityViolationException invalidDomain) {
            throw new BusinessException(
                    "ALIAS_DOMAIN_UNKNOWN", "别名引用的业务域不存在", HttpStatus.BAD_REQUEST);
        }
        cache.invalidate(row.alias());
    }

    /** Replaces the canonical target of one composite key; an unknown key is a 404, never an implicit create. */
    public void update(ServiceAlias row, String actor) {
        if (store.update(row, actor) == 0) throw notFound();
        cache.invalidate(row.alias());
    }

    public void delete(String alias) {
        delete(alias, null, null);
    }

    public void delete(String alias, String sourceSystem, String domainId) {
        if (store.delete(alias, blank(sourceSystem), blank(domainId)) == 0) throw notFound();
        cache.invalidate(alias);
    }

    public List<ServiceAlias> list(String domainId) {
        return list(domainId, null);
    }

    public List<ServiceAlias> list(String domainId, String sourceSystem) {
        return store.list(blank(domainId), blank(sourceSystem));
    }

    public Resolution resolve(String input, String requestedDomain) {
        return resolve(input, requestedDomain, null);
    }

    /**
     * Resolves one name inside the requested domain and source system. No match means pass-through; a name that is
     * still ambiguous across domains is reported explicitly instead of silently picking one.
     */
    public Resolution resolve(String input, String requestedDomain, String sourceSystem) {
        return resolveRows(rows(input), input, blank(requestedDomain), blank(sourceSystem));
    }

    /**
     * Batch form used by alert intake: uncached names are read in one query and every input is cached (including
     * misses). Ambiguous names are left unresolved; the raw name passes through rather than dropping the alert.
     */
    public Map<String, String> resolveAll(Collection<String> inputs, String sourceSystem) {
        var names = new ArrayList<String>();
        for (String input : new LinkedHashSet<>(inputs)) if (input != null) names.add(input);
        if (names.isEmpty()) return Map.of();
        var missing = names.stream().filter(name -> cache.getIfPresent(name) == null).toList();
        if (!missing.isEmpty()) {
            var grouped = store.findAll(missing).stream()
                    .collect(java.util.stream.Collectors.groupingBy(ServiceAlias::alias));
            for (String name : missing) cache.put(name, grouped.getOrDefault(name, List.of()));
        }
        var resolved = new LinkedHashMap<String, String>();
        for (String name : names) {
            var scoped = scope(cache.get(name, key -> List.of()), null, blank(sourceSystem));
            if (scoped.size() == 1) resolved.put(name, scoped.getFirst().canonicalService());
        }
        return resolved;
    }

    private List<ServiceAlias> rows(String alias) {
        return cache.get(alias, key -> store.findAll(List.of(key)));
    }

    private Resolution resolveRows(
            List<ServiceAlias> rows, String input, String requestedDomain, String sourceSystem) {
        var scoped = scope(rows, requestedDomain, sourceSystem);
        if (scoped.isEmpty()) return new Resolution(input, input, null, false);
        if (scoped.size() > 1) throw ambiguous();
        var row = scoped.getFirst();
        return new Resolution(input, row.canonicalService(), row.domainId(), true);
    }

    private static List<ServiceAlias> scope(
            List<ServiceAlias> rows, String requestedDomain, String sourceSystem) {
        var scoped = rows.stream()
                .filter(row -> sourceSystem == null || row.sourceSystem().equals(sourceSystem))
                .toList();
        if (requestedDomain != null) {
            var inDomain = scoped.stream().filter(row -> requestedDomain.equals(row.domainId())).toList();
            if (inDomain.isEmpty() && !scoped.isEmpty()) throw crossDomain();
            scoped = inDomain;
        }
        return scoped;
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BusinessException conflict() {
        return new BusinessException("ALIAS_CONFLICT", "别名已映射到其他规范服务或业务域", HttpStatus.CONFLICT);
    }

    private static BusinessException ambiguous() {
        return new BusinessException("AMBIGUOUS_ALIAS", "别名在多个业务域存在，请指定业务域或来源系统", HttpStatus.CONFLICT);
    }

    private static BusinessException crossDomain() {
        return new BusinessException("CROSS_DOMAIN_DENIED", "别名不属于所请求的业务域", HttpStatus.FORBIDDEN);
    }

    private static BusinessException notFound() {
        return new BusinessException("ALIAS_NOT_FOUND", "别名不存在", HttpStatus.NOT_FOUND);
    }
}
