package io.rcagent.alert;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.rcagent.task.*;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.*;
import java.util.*;

/** Verifies adapter ordering/batch contracts, not PostgreSQL transaction execution. */
class MyBatisAlertStoreTest {
    private final AlertMapper mapper = mock(AlertMapper.class);
    private final MyBatisTaskStore tasks = mock(MyBatisTaskStore.class);
    private final MyBatisAlertStore store = new MyBatisAlertStore(mapper, tasks);
    private final Instant now = Instant.parse("2026-01-01T00:01:00Z");

    private AlertNormalizer.Batch batch() {
        return new AlertNormalizer(new ObjectMapper(), "primary")
                .normalize(
                        new AlertWebhook(
                                "4",
                                "group",
                                "firing",
                                "rcagent",
                                Map.of(),
                                0L,
                                List.of(
                                        new AlertWebhook.Alert(
                                                "firing",
                                                Map.of("service_name", "orders"),
                                                Map.of(),
                                                now.minusSeconds(60),
                                                null,
                                                "ignored"))));
    }

    @Test
    void guardPrecedesSnapshotWithoutLockingPriorTasks() {
        var batch = batch();
        var notice = batch.notices().getFirst();
        UUID taskId = UUID.randomUUID();
        when(mapper.archives(any()))
                .thenReturn(
                        List.of(
                                new AlertRows.Archive(
                                        notice.alertId(),
                                        "primary",
                                        "orders",
                                        null,
                                        notice.labels(),
                                        "FIRING",
                                        now.minusSeconds(60),
                                        null,
                                        taskId,
                                        now,
                                        now)));
        when(mapper.groups(any()))
                .thenReturn(
                        List.of(
                                new AlertRows.Group(
                                        notice.scope().id(),
                                        "primary",
                                        "orders",
                                        "{}",
                                        taskId,
                                        now)));
        when(mapper.knownEvents(any())).thenReturn(Set.of());

        var snapshot = store.lockSnapshot(batch);
        assertThat(snapshot.alerts().getFirst().taskId()).isEqualTo(taskId);
        var order = inOrder(mapper, tasks);
        order.verify(mapper).lockTimeout();
        order.verify(mapper).reserveGroups(any());
        order.verify(mapper).groups(any());
        order.verify(mapper).archives(any());
        order.verify(mapper).knownEvents(any());
        verifyNoInteractions(tasks);
    }

    @Test
    void newTasksUseTheExistingStoreBeforeForeignKeysAndAWriteMismatchEscapes() {
        var plan =
                new AlertPlanner(
                                new AlertTaskPolicy(),
                                Duration.ofMinutes(15),
                                UUID::randomUUID)
                        .plan(
                                batch(),
                                new AlertPlan.Snapshot(List.of(), List.of(), Set.of()),
                                now);
        when(mapper.upsertGroups(any())).thenReturn(0);
        assertThatThrownBy(() -> store.createTasks(plan))
                .isInstanceOf(DataIntegrityViolationException.class);
        var order = inOrder(tasks, mapper);
        order.verify(tasks).insertMany(plan.tasks());
        order.verify(mapper).upsertGroups(plan.groups());
        verify(mapper, never()).upsertAlerts(any());
        verify(mapper, never()).appendContexts(any());
    }

    private void echoRowCounts() {
        when(mapper.upsertGroups(any())).thenAnswer(i -> ((List<?>) i.getArgument(0)).size());
        when(mapper.upsertAlerts(any())).thenAnswer(i -> ((List<?>) i.getArgument(0)).size());
        when(mapper.upsertEvents(any())).thenAnswer(i -> ((List<?>) i.getArgument(0)).size());
        when(mapper.appendContexts(any())).thenAnswer(i -> ((List<?>) i.getArgument(0)).size());
    }

    private AlertPlan unorderedPlan() {
        UUID t1 = new UUID(0, 1), t2 = new UUID(0, 2);
        var groups = List.of(
                new AlertRows.Group("g-b", "primary", "orders", "{}", null, null),
                new AlertRows.Group("g-a", "primary", "orders", "{}", null, null));
        var alerts = List.of(
                new AlertRows.Archive("a-b", "primary", "orders", null, "{}", "FIRING", now, null, null, now, now),
                new AlertRows.Archive("a-a", "primary", "orders", null, "{}", "FIRING", now, null, null, now, now));
        var events = List.of(
                new AlertRows.Event("e-b", "a-b", "g-b", "FIRING", now, null, "{}", "k", "r", now, now, 1, 0, null),
                new AlertRows.Event("e-a", "a-a", "g-a", "FIRING", now, null, "{}", "k", "r", now, now, 1, 0, null));
        var contexts = List.of(
                new AlertRows.Context(t2, "e-a", "NEW", now),
                new AlertRows.Context(t1, "e-b", "NEW", now),
                new AlertRows.Context(t1, "e-a", "NEW", now));
        return new AlertPlan(alerts, groups, events, contexts, List.of(), null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void archiveHandsMapperRowsInAscendingIdOrder() {
        echoRowCounts();
        store.archive(unorderedPlan());
        var g = org.mockito.ArgumentCaptor.forClass(List.class);
        var a = org.mockito.ArgumentCaptor.forClass(List.class);
        var e = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(mapper).upsertGroups(g.capture());
        verify(mapper).upsertAlerts(a.capture());
        verify(mapper).upsertEvents(e.capture());
        assertThat(g.getValue()).extracting("id").containsExactly("g-a", "g-b");
        assertThat(a.getValue()).extracting("id").containsExactly("a-a", "a-b");
        assertThat(e.getValue()).extracting("id").containsExactly("e-a", "e-b");
    }

    @Test
    @SuppressWarnings("unchecked")
    void createTasksHandsMapperGroupsAlertsAndContextsInAscendingKeyOrder() {
        echoRowCounts();
        store.createTasks(unorderedPlan());
        var g = org.mockito.ArgumentCaptor.forClass(List.class);
        var a = org.mockito.ArgumentCaptor.forClass(List.class);
        var c = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(mapper).upsertGroups(g.capture());
        verify(mapper).upsertAlerts(a.capture());
        verify(mapper).appendContexts(c.capture());
        assertThat(g.getValue()).extracting("id").containsExactly("g-a", "g-b");
        assertThat(a.getValue()).extracting("id").containsExactly("a-a", "a-b");
        assertThat(c.getValue()).extracting("taskId", "eventId")
                .containsExactly(tuple(new UUID(0, 1), "e-a"), tuple(new UUID(0, 1), "e-b"), tuple(new UUID(0, 2), "e-a"));
    }

    private TaskInputSnapshot taskInput(UUID id) {
        var view = new TaskView(id, "symptom", "orders", now.minusSeconds(60), now, "PENDING", "alert", now, null);
        return new TaskInputSnapshot(view, "{}", "digest-" + id);
    }

    @Test
    @SuppressWarnings("unchecked")
    void createTasksHandsTaskStoreTasksInAscendingIdOrder() {
        echoRowCounts();
        var plan = new AlertPlan(
                List.of(), List.of(), List.of(), List.of(),
                List.of(taskInput(new UUID(0, 2)), taskInput(new UUID(0, 1))),
                null);
        store.createTasks(plan);
        var captor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(tasks).insertMany(captor.capture());
        assertThat(captor.getValue()).extracting("task.id")
                .containsExactly(new UUID(0, 1), new UUID(0, 2));
    }
}
