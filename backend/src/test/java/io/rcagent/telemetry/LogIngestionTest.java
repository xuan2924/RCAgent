package io.rcagent.telemetry;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class LogIngestionTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @org.junit.jupiter.api.AfterEach void close() { validators.close(); }
    @Test void preservesCorrelationAndRequiresBrokerConfirmationBeforeAcceptance() {
        var received = new ArrayList<LogEntry>();
        var ingest = new LogIngestion(entries -> received.addAll(entries), validators.getValidator());
        var entry = new LogEntry(UUID.randomUUID(), Instant.parse("2026-01-01T00:00:00Z"), "orders", "orders-1", "ERROR", "connection acquisition timeout", "0123456789abcdef0123456789abcdef", "0123456789abcdef");
        assertThat(ingest.accept(List.of(entry)).accepted()).isEqualTo(1);
        assertThat(received).containsExactly(entry);
    }
    @Test void rejectsTimestampsOutsideTheStorageRangeBeforePublication() {
        var published=new ArrayList<LogEntry>();
        var ingest=new LogIngestion(published::addAll,validators.getValidator());
        var entry=new LogEntry(UUID.randomUUID(),Instant.MAX,"orders","one","INFO","ok",null,null);
        assertThatThrownBy(() -> ingest.accept(List.of(entry))).isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThat(published).isEmpty();
    }
    @Test void invalidBatchAndBrokerFailureAreNotReportedAsAccepted() {
        var ingest = new LogIngestion(entries -> { throw new IllegalStateException("offline"); }, validators.getValidator());
        assertThatThrownBy(() -> ingest.accept(List.of())).isInstanceOf(io.rcagent.common.BusinessException.class);
        var entry=new LogEntry(UUID.randomUUID(),Instant.now(),"orders","one","INFO","ok",null,null);
        assertThatThrownBy(() -> ingest.accept(List.of(entry))).isInstanceOf(IllegalStateException.class);
    }
}
