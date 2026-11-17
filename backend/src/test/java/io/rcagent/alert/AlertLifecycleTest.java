package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.time.Instant;

class AlertLifecycleTest {
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z");

    private AlertLifecycle.Occurrence firing(Instant time) {
        return new AlertLifecycle.Occurrence(AlertLifecycle.Status.FIRING, time, null);
    }

    private AlertLifecycle.Occurrence resolved(Instant time, Instant end) {
        return new AlertLifecycle.Occurrence(AlertLifecycle.Status.RESOLVED, time, end);
    }

    @Test
    void lateFiringCannotUndoResolutionOfTheSameOccurrence() {
        var current = resolved(start, start.plusSeconds(60));
        var decision = AlertLifecycle.advance(current, firing(start));
        assertThat(decision.current()).isEqualTo(current);
        assertThat(decision.disposition()).isEqualTo(AlertLifecycle.Disposition.RESOLVED_DOMINATES);
        assertThat(decision.eligibleFiring()).isFalse();
    }

    @Test
    void anOlderOccurrenceCannotReplaceANewerOneRegardlessOfArrivalOrder() {
        var current = firing(start.plusSeconds(120));
        var decision = AlertLifecycle.advance(current, resolved(start, start.plusSeconds(60)));
        assertThat(decision.current()).isEqualTo(current);
        assertThat(decision.disposition()).isEqualTo(AlertLifecycle.Disposition.OLDER_OCCURRENCE);
        assertThat(decision.eligibleFiring()).isFalse();
        var reopened = AlertLifecycle.advance(resolved(start, start.plusSeconds(60)), current);
        assertThat(reopened.current()).isEqualTo(current);
        assertThat(reopened.eligibleFiring()).isTrue();
    }

    @Test
    void resolutionTimeCannotMoveBackwardsAndDoesNotRepresentTaskCompletion() {
        var current = resolved(start, start.plusSeconds(90));
        var older = AlertLifecycle.advance(current, resolved(start, start.plusSeconds(60)));
        assertThat(older.current()).isEqualTo(current);
        assertThat(older.disposition()).isEqualTo(AlertLifecycle.Disposition.OLDER_RESOLUTION);
        var first = AlertLifecycle.advance(null, current);
        assertThat(first.current()).isEqualTo(current);
        assertThat(first.eligibleFiring()).isFalse();
    }

    @Test
    void invalidOccurrenceTimesAreRejectedRatherThanInvented() {
        assertThatThrownBy(() -> resolved(start, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolved(start, start.minusSeconds(1)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                new AlertLifecycle.Occurrence(
                                        AlertLifecycle.Status.FIRING, start, start.plusSeconds(60)))
                .isInstanceOf(BusinessException.class);
    }
}
