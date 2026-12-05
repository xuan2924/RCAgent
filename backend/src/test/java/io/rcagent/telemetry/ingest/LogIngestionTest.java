package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.logs.LogEntry;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class LogIngestionTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @org.junit.jupiter.api.AfterEach void close() { validators.close(); }
    @Test void acceptsCorrelatedLogsWithinTheStorageRange() {
        var ingest = new LogIngestion(validators.getValidator());
        var entry = new LogEntry(UUID.randomUUID(), Instant.parse("2026-01-01T00:00:00Z"), "orders", "orders-1", "ERROR", "connection acquisition timeout", "0123456789abcdef0123456789abcdef", "0123456789abcdef");
        assertThatCode(() -> ingest.validate(List.of(entry))).doesNotThrowAnyException();
    }
    @Test void rejectsTimestampsOutsideTheStorageRange() {
        var ingest=new LogIngestion(validators.getValidator());
        var entry=new LogEntry(UUID.randomUUID(),Instant.MAX,"orders","one","INFO","ok",null,null);
        assertThatThrownBy(() -> ingest.validate(List.of(entry))).isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    @Test void rejectsEmptyBatches() {
        var ingest = new LogIngestion(validators.getValidator());
        assertThatThrownBy(() -> ingest.validate(List.of())).isInstanceOf(io.rcagent.common.BusinessException.class);
    }
}
