package io.rcagent.telemetry.ingest;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Distributed watermark retention: stale partitions stop blocking coverage after the freshness window. */
@Validated
@ConfigurationProperties("rcagent.ingestion.watermark")
public record IngestionWatermarkProperties(
        @DefaultValue("1h") @NotNull Duration ttl,
        @DefaultValue("2m") @NotNull Duration freshness) {}
