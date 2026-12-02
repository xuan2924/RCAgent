package io.rcagent.knowledge;

import io.swagger.v3.oas.annotations.media.Schema;
import java.security.Principal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/knowledge/embedding")
public class EmbeddingController {
    @Schema(name = "EmbeddingConfirmation")
    public record Confirmation(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean confirmed) {}
    @Schema(name = "EmbeddingIndexRequest")
    public record IndexRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean confirmed,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @jakarta.validation.constraints.NotNull java.util.UUID requestId) {}
    private final EmbeddingConfigurationService configuration;
    private final EmbeddingIndexService indexing;
    public EmbeddingController(EmbeddingConfigurationService configuration, EmbeddingIndexService indexing) {
        this.configuration=configuration;
        this.indexing=indexing;
    }
    @GetMapping public EmbeddingConfigurationService.Status status() { return configuration.status(); }
    @PutMapping public EmbeddingConfigurationService.Status configure(@RequestBody EmbeddingConfigurationService.Update input, Principal actor) {
        return configuration.configure(input,actor.getName());
    }
    @GetMapping("/requests/{requestId}")
    public EmbeddingIndexService.IndexResult request(@PathVariable java.util.UUID requestId) {
        return indexing.request(requestId);
    }
    @PostMapping("/index-next") public EmbeddingIndexService.IndexResult index(@jakarta.validation.Valid @RequestBody IndexRequest input, Principal actor) {
        return indexing.indexNext(input.version(),input.confirmed(),actor.getName(),input.requestId());
    }
    @PostMapping("/retry-failed") @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void retry(@RequestBody Confirmation input, Principal actor) {
        configuration.retryFailed(input.version(),input.confirmed(),actor.getName());
    }
}
