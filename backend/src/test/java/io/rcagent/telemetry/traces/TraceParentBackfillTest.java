package io.rcagent.telemetry.traces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** A parent Span outside the query window is re-queried once, never beyond +-5 minutes of the requested window. */
class TraceParentBackfillTest {
    private static final String TRACE = "00000000000000000000000000000001";
    private static final Instant START = Instant.parse("2026-01-01T00:10:00Z");
    private static final Instant END = Instant.parse("2026-01-01T00:20:00Z");
    private static final Duration MARGIN = Duration.ofMinutes(5);
    private final jakarta.validation.ValidatorFactory validators = jakarta.validation.Validation.buildDefaultValidatorFactory();
    private final SpanStore store = mock(SpanStore.class);

    @AfterEach void close() { validators.close(); }

    @Test void parentJustBeforeTheWindowIsBackfilledWithinFiveMinutes() {
        var parent = span(1, null, START.minus(Duration.ofMinutes(3)), START.plusSeconds(30));
        var child = span(2, id(1), START.plusSeconds(1), START.plusSeconds(20));
        when(store.trace(any())).thenAnswer(call -> {
            TraceWindow window = call.getArgument(0);
            var rows = new ArrayList<TraceSpan>();
            for (var s : List.of(parent, child))
                if (!s.start().isBefore(window.start()) && s.start().isBefore(window.end())) rows.add(s);
            return rows;
        });
        var result = queries().trace(window());
        assertThat(result.nodes()).extracting(n -> n.span().spanId()).containsExactly(id(1), id(2));
        assertThat(result.missingParentIds()).isEmpty();
        assertThat(result.warnings()).doesNotContain("MISSING_PARENT");
        assertThat(result.nodes().get(1).depth()).isEqualTo(1);
        var captured = ArgumentCaptor.forClass(TraceWindow.class);
        verify(store, times(2)).trace(captured.capture());
        assertThat(captured.getAllValues().get(1).start()).isEqualTo(START.minus(MARGIN));
        assertThat(captured.getAllValues().get(1).end()).isEqualTo(END.plus(MARGIN));
    }

    @Test void parentBeyondFiveMinutesStaysMissingAndNoFurtherQueryIsMade() {
        var parent = span(1, null, START.minus(Duration.ofMinutes(6)), START.plusSeconds(30));
        var child = span(2, id(1), START.plusSeconds(1), START.plusSeconds(20));
        when(store.trace(any())).thenAnswer(call -> {
            TraceWindow window = call.getArgument(0);
            var rows = new ArrayList<TraceSpan>();
            for (var s : List.of(parent, child))
                if (!s.start().isBefore(window.start()) && s.start().isBefore(window.end())) rows.add(s);
            return rows;
        });
        var result = queries().trace(window());
        assertThat(result.missingParentIds()).containsExactly(id(1));
        assertThat(result.warnings()).contains("MISSING_PARENT");
        assertThat(result.completeness()).isEqualTo("INCOMPLETE");
        var captured = ArgumentCaptor.forClass(TraceWindow.class);
        verify(store, times(2)).trace(captured.capture());
        for (var w : captured.getAllValues()) {
            assertThat(w.start()).isAfterOrEqualTo(START.minus(MARGIN));
            assertThat(w.end()).isBeforeOrEqualTo(END.plus(MARGIN));
        }
    }

    @Test void completeTraceDoesNotTriggerASecondQuery() {
        var root = span(1, null, START.plusSeconds(1), START.plusSeconds(30));
        var child = span(2, id(1), START.plusSeconds(2), START.plusSeconds(20));
        when(store.trace(any())).thenReturn(List.of(root, child));
        queries().trace(window());
        verify(store, times(1)).trace(any());
    }

    @Test void backfilledParentOutsideTheExpandedWindowFromTheStoreIsNotTrusted() {
        var child = span(2, id(1), START.plusSeconds(1), START.plusSeconds(20));
        var stray = span(1, null, START.minus(Duration.ofMinutes(9)), START.plusSeconds(30));
        when(store.trace(any())).thenReturn(List.of(child)).thenReturn(List.of(child, stray));
        var result = queries().trace(window());
        assertThat(result.nodes()).extracting(n -> n.span().spanId()).doesNotContain(id(1));
        assertThat(result.missingParentIds()).containsExactly(id(1));
    }

    private TraceQueries queries() { return new TraceQueries(store, validators.getValidator()); }
    private static TraceWindow window() { return new TraceWindow(TRACE, START, END); }
    private static String id(int value) { return String.format("%016x", value); }
    private static TraceSpan span(int id, String parent, Instant start, Instant end) {
        return new TraceSpan(TRACE, id(id), parent, "orders", "one", "checkout", SpanKind.SERVER, start, end, SpanStatus.OK, "", Map.of());
    }
}
