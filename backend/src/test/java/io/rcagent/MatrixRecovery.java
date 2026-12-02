package io.rcagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.rcagent.remediation.*;
import io.rcagent.telemetry.*;
import jakarta.validation.Validation;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Wrong-action and missing-sample recovery windows over real ClickHouse, fed by test-local OTLP frames. */
final class MatrixRecovery {
    static List<String> run(ClickHouseTransport ch, ObjectMapper json) throws Exception {
        try (var validators = Validation.buildDefaultValidatorFactory()) {
            var epoch = UUID.randomUUID();
            var start = Instant.now().minusSeconds(180).truncatedTo(ChronoUnit.SECONDS);
            var decoder = new OtlpDecoder(json);
            var store = new ClickHouseMetrics(ch, json);
            for (var frame : RecoveryFrames.series(epoch, 2, start, 6, true)) store.append(decoder.metrics(frame));
            var observe = new RecoveryObservation(new MetricQueries(store, validators.getValidator()));
            var criteria = new VerificationProperties(60, 20, 5, 5, .05, 1, .8);
            var actual = observe.evaluate(new RecoveryObservation.Scope(epoch, 2, start, start.plusSeconds(60), criteria));
            assertThat(actual.verdict()).as("%s %s", actual.reason(), actual.criteria()).isEqualTo("NOT_RECOVERED");
            var missing = observe.evaluate(new RecoveryObservation.Scope(epoch, 2, start.plusSeconds(60), start.plusSeconds(120), criteria));
            assertThat(missing.verdict()).isEqualTo("INSUFFICIENT_DATA");
            return List.of(actual.verdict(), missing.verdict());
        }
    }
}
