package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class AlertQueriesTest {
    private final AlertReadMapper mapper = mock(AlertReadMapper.class);
    private final AlertQueries queries = new AlertQueries(mapper, new ObjectMapper());
    private final String id = "a".repeat(64);
    private final Instant time = Instant.parse("2026-01-01T00:00:00Z");

    private AlertView view() {
        return new AlertView(
                id,
                "primary",
                "orders",
                "PoolWaiting",
                "RESOLVED",
                time,
                time.plusSeconds(60),
                time,
                time.plusSeconds(60),
                UUID.randomUUID(),
                "RUNNING");
    }

    @Test
    void emptyResultsMissingArchivesAndSeparateTaskStateRemainDistinct() {
        when(mapper.list(null, null, null, 21)).thenReturn(List.of());
        assertThat(queries.list(null, null, null, 20).items()).isEmpty();
        assertThatThrownBy(() -> queries.get(id))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        error -> assertThat(error.code()).isEqualTo("ALERT_NOT_FOUND"));
        var alert = view();
        when(mapper.taskStates(Set.of(alert.taskId())))
                .thenReturn(List.of(new AlertReadMapper.TaskState(alert.taskId(), "RUNNING")));
        when(mapper.find(id)).thenReturn(Optional.of(alert));
        when(mapper.labels(id)).thenReturn(Optional.of("{\"service_name\":\"orders\"}"));
        var detail = queries.detail(id);
        assertThat(detail.alert().status()).isEqualTo("RESOLVED");
        assertThat(detail.alert().taskStatus()).isEqualTo("RUNNING");
        assertThat(detail.labels()).containsEntry("service_name", "orders");
    }

    @Test
    void pageLoadsDistinctTaskStatesOnceAndPreservesMissingAssociations() {
        var alert = view();
        var missing = view();
        when(mapper.list(null, null, null, 21)).thenReturn(List.of(alert, alert, missing));
        when(mapper.taskStates(Set.of(alert.taskId(), missing.taskId())))
                .thenReturn(List.of(new AlertReadMapper.TaskState(alert.taskId(), "COMPLETED")));
        var page = queries.list(null, null, null, 20);
        assertThat(page.items())
                .extracting(AlertView::taskStatus)
                .containsExactly("COMPLETED", "COMPLETED", null);
        verify(mapper, times(1)).taskStates(anySet());
    }

    @Test
    void largeEventBodiesUseBoundedPagingAndPreserveTruncationMetadata() {
        when(mapper.find(id)).thenReturn(Optional.of(view()));
        var rows = new ArrayList<AlertRows.Event>();
        for (int i = 1; i <= 11; i++)
            rows.add(
                    new AlertRows.Event(
                            String.format("%064x", i),
                            id,
                            id,
                            "FIRING",
                            time,
                            null,
                            "{\"summary\":\"waiting\"}",
                            "group",
                            "rcagent",
                            time,
                            time,
                            4,
                            2,
                            "QUEUE_FULL"));
        when(mapper.events(id, null, 11)).thenReturn(rows);
        var page = queries.events(id, null, 10);
        assertThat(page.items()).hasSize(10);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(rows.get(9).id());
        assertThat(page.items().getFirst().truncatedAlerts()).isEqualTo(2);
        assertThat(page.items().getFirst().taskOutcome()).isEqualTo("QUEUE_FULL");
        assertThat(page.items().getFirst().annotations()).containsEntry("summary", "waiting");
        assertThatThrownBy(() -> queries.events(id, null, 11))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void invalidCursorsAndMalformedArchiveFieldsAreErrorsNotEmptyEvidence() {
        when(mapper.find(id)).thenReturn(Optional.of(view()));
        assertThatThrownBy(() -> queries.events(id, "b".repeat(64), 10))
                .isInstanceOf(BusinessException.class);
        verify(mapper, never()).events(any(), any(), anyInt());
        for (String raw : List.of("not-json", "null", "{\"label\":null}")) {
            when(mapper.labels(id)).thenReturn(Optional.of(raw));
            assertThatThrownBy(() -> queries.detail(id))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            error -> assertThat(error.code()).isEqualTo("ALERT_ARCHIVE_INVALID"));
        }
    }
}
