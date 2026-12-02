package io.rcagent.knowledge;

import java.security.Principal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/knowledge/embedding")
public class EmbeddingController {
    private final EmbeddingConfigurationService configuration;
    public EmbeddingController(EmbeddingConfigurationService configuration) {
        this.configuration = configuration;
    }
    @GetMapping public EmbeddingConfigurationService.EmbeddingStatus status() { return configuration.status(); }
    @PutMapping public EmbeddingConfigurationService.EmbeddingStatus configure(@RequestBody EmbeddingConfigurationService.EmbeddingUpdate input, Principal actor) {
        return configuration.configure(input, actor.getName());
    }
}
