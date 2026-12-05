package io.rcagent.agent;

import io.rcagent.knowledge.KnowledgeEntry;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.security.Principal;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name = "knowledge-controller")
public class ReportKnowledgeController {
    private final ReportKnowledgeService service;
    public ReportKnowledgeController(ReportKnowledgeService service) { this.service = service; }

    @PostMapping("/api/knowledge/reports/{task}")
    public KnowledgeEntry report(@PathVariable UUID task, @RequestBody ReportKnowledgeService.ReportImport input, Principal actor) {
        return service.importReport(task, input, actor.getName());
    }
}
