package io.rcagent.telemetry;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/ingest/spans")
public class SpanIngestController {
    private final SpanIngestion ingestion;
    public SpanIngestController(SpanIngestion ingestion) { this.ingestion=ingestion; }
    @PostMapping @ResponseStatus(HttpStatus.ACCEPTED)
    public IngestionReceipt ingest(@RequestBody List<TraceSpan> spans) { return ingestion.accept(spans); }
}
