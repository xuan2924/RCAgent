package io.rcagent.telemetry;

import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class SpanIngestionTest {
    private final jakarta.validation.ValidatorFactory validators=jakarta.validation.Validation.buildDefaultValidatorFactory();
    @AfterEach void close() { validators.close(); }
    @Test void preservesNanosecondsAndRejectsInvalidIdsOrReversedTime() {
        var accepted=new ArrayList<TraceSpan>();
        var ingestion=new SpanIngestion(accepted::addAll,validators.getValidator());
        Instant start=Instant.parse("2026-01-01T00:00:00.123456789Z");
        ingestion.accept(List.of(span("0000000000000001",start,start.plusNanos(1))));
        assertThat(accepted.getFirst().start()).isEqualTo(start);
        assertThat(accepted.getFirst().end()).isEqualTo(start.plusNanos(1));
        assertThatThrownBy(() -> ingestion.accept(List.of(span("0000000000000000",start,start))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThatThrownBy(() -> ingestion.accept(List.of(span("0000000000000001",start,start.minusNanos(1)))))
                .isInstanceOf(io.rcagent.common.BusinessException.class);
        assertThat(accepted).hasSize(1);
    }
    private TraceSpan span(String id,Instant start,Instant end) {
        return new TraceSpan("00000000000000000000000000000001",id,null,"orders","one","checkout",SpanKind.SERVER,start,end,SpanStatus.OK,"",Map.of());
    }
}
