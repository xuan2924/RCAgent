package io.rcagent.knowledge;

import java.security.Principal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {
    private final KnowledgeService service;
    public KnowledgeController(KnowledgeService service) { this.service = service; }
    @GetMapping public KnowledgeService.Page list(@RequestParam(defaultValue="") String query, @RequestParam(defaultValue="0") int offset) { return service.list(query, offset); }
    @PostMapping public KnowledgeEntry create(@RequestBody KnowledgeService.Write input, Principal actor) { return service.create(input, actor.getName()); }
    @PutMapping("/{id}") public KnowledgeEntry update(@PathVariable UUID id, @RequestBody KnowledgeService.Write input, Principal actor) { return service.update(id, input, actor.getName()); }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, @RequestBody KnowledgeService.Confirmation input, Principal actor) { service.delete(id, input, actor.getName()); }
    @PostMapping("/reports/{task}") public KnowledgeEntry report(@PathVariable UUID task, @RequestBody KnowledgeService.ReportImport input, Principal actor) { return service.fromReport(task, input, actor.getName()); }
}
