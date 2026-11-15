package io.rcagent.telemetry;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/ingest/metrics")
public class MetricIngestController {
    private final MetricIngestion ingestion;
    public MetricIngestController(MetricIngestion ingestion) { this.ingestion=ingestion; }
    @PostMapping @ResponseStatus(HttpStatus.ACCEPTED)
    public IngestionReceipt accept(@RequestBody List<MetricSample> samples) { return ingestion.accept(samples); }
}
