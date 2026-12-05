package io.rcagent.telemetry.ingest;

import io.rcagent.telemetry.traces.SpanKind;
import io.rcagent.telemetry.traces.SpanStatus;
import io.rcagent.telemetry.traces.TraceSpan;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class SpanIngestionTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    @Test void acceptsNanosecondTimesAndRejectsInvalidIdsOrReversedTime() {
        var ingestion=new SpanIngestion(validators.getValidator());
        Instant start=Instant.parse("2026-01-01T00:00:00.123456789Z");
        assertThatCode(() -> ingestion.validate(List.of(span("0000000000000001",start,start.plusNanos(1))))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ingestion.validate(List.of(span("0000000000000000",start,start))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThatThrownBy(() -> ingestion.validate(List.of(span("0000000000000001",start,start.minusNanos(1)))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
    }
    private TraceSpan span(String id,Instant start,Instant end) {
        return new TraceSpan("00000000000000000000000000000001",id,null,"orders","one","checkout",SpanKind.SERVER,start,end,SpanStatus.OK,"",Map.of());
    }
}
