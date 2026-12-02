package io.rcagent.alias;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/domains")
public class DomainController {
    public record CreateRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9._-]{0,63}") String id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Size(max = 200) String name) {
        public CreateRequest {
            id = id == null ? null : id.strip();
            name = name == null ? null : name.strip();
        }
    }

    public record UpdateRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank @Size(max = 200) String name) {
        public UpdateRequest {
            name = name == null ? null : name.strip();
        }
    }

    private final DomainService domains;

    public DomainController(DomainService domains) {
        this.domains = domains;
    }

    @GetMapping
    public List<Domain> list() {
        return domains.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public void create(@Valid @RequestBody CreateRequest request) {
        domains.create(new Domain(request.id(), request.name()));
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@PathVariable String id, @Valid @RequestBody UpdateRequest request) {
        domains.update(new Domain(id, request.name()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id) {
        domains.delete(id);
    }
}
