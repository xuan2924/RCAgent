package io.rcagent.telemetry;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/ingest/logs")
public class LogIngestController {
    private final LogIngestion ingestion;
    public LogIngestController(LogIngestion ingestion) { this.ingestion=ingestion; }
    @PostMapping @ResponseStatus(HttpStatus.ACCEPTED)
    public LogIngestion.Accepted accept(@RequestBody List<@Valid LogEntry> entries) { return ingestion.accept(entries); }
}
