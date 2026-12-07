package io.rcagent.alias;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/service-aliases")
public class ServiceAliasController {
    private final ServiceAliasService aliases;

    public ServiceAliasController(ServiceAliasService aliases) {
        this.aliases = aliases;
    }

    @GetMapping
    public List<ServiceAlias> list(
            @RequestParam(required = false) String domainId,
            @RequestParam(required = false) String sourceSystem) {
        return aliases.list(domainId, sourceSystem);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public void create(@Valid @RequestBody ServiceAliasRequest request, Principal principal) {
        aliases.create(request.toAlias(), principal.getName());
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@Valid @RequestBody ServiceAliasRequest request, Principal principal) {
        aliases.update(request.toAlias(), principal.getName());
    }

    /** Alias is a query parameter because aliases from external systems may contain '/'. */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @RequestParam String alias,
            @RequestParam(required = false) String sourceSystem,
            @RequestParam(required = false) String domainId) {
        aliases.delete(alias, sourceSystem, domainId);
    }
}
