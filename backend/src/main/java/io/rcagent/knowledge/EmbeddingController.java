package io.rcagent.knowledge;

import java.security.Principal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/knowledge/embedding")
public class EmbeddingController {
    public record Confirmation(long version, boolean confirmed) {}
    public record IndexRequest(long version, boolean confirmed, @jakarta.validation.constraints.NotNull java.util.UUID requestId) {}
    private final EmbeddingService service;
    public EmbeddingController(EmbeddingService service) { this.service=service; }
    @GetMapping public EmbeddingService.Status status() { return service.status(); }
    @PutMapping public EmbeddingService.Status configure(@RequestBody EmbeddingService.Update input, Principal actor) {
        return service.configure(input,actor.getName());
    }
    @GetMapping("/requests/{requestId}")
    public EmbeddingService.IndexResult request(@PathVariable java.util.UUID requestId) {
        return service.request(requestId);
    }
    @PostMapping("/index-next") public EmbeddingService.IndexResult index(@jakarta.validation.Valid @RequestBody IndexRequest input, Principal actor) {
        return service.indexNext(input.version(),input.confirmed(),actor.getName(),input.requestId());
    }
    @PostMapping("/retry-failed") @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void retry(@RequestBody Confirmation input, Principal actor) {
        service.retryFailed(input.version(),input.confirmed(),actor.getName());
    }
}
