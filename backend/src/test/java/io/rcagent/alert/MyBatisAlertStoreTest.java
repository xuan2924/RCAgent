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
    private final TaskStore tasks = mock(TaskStore.class);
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
    void guardPrecedesSnapshotAndFreshTaskLocks() {
        var batch = batch();
        var notice = batch.notices().getFirst();
        UUID taskId = UUID.randomUUID();
        var task =
                new TaskView(
                        taskId,
                        "old task",
                        "orders",
                        now.minusSeconds(60),
                        now,
                        "COMPLETED",
                        "system:alertmanager:primary",
                        now,
                        null);
        when(mapper.lockGuard()).thenReturn(true);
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
        when(tasks.lockMany(Set.of(taskId))).thenReturn(List.of(task));
        var snapshot = store.lockSnapshot(batch);
        assertThat(snapshot.tasks()).containsExactly(task);
        var order = inOrder(mapper, tasks);
        order.verify(mapper).lockTimeout();
        order.verify(mapper).lockGuard();
        order.verify(mapper).archives(any());
        order.verify(mapper).groups(any());
        order.verify(mapper).knownEvents(any());
        order.verify(tasks).lockMany(Set.of(taskId));
    }

    @Test
    void missingGuardCannotSilentlyDisableConcurrencyProtection() {
        assertThatThrownBy(() -> store.lockSnapshot(batch()))
                .isInstanceOf(DataIntegrityViolationException.class);
        verify(mapper, never()).archives(any());
        verifyNoInteractions(tasks);
    }

    @Test
    void newTasksUseTheExistingStoreBeforeForeignKeysAndAWriteMismatchEscapes() {
        var plan =
                new AlertPlanner(
                                new AlertTaskPolicy(Duration.ofMinutes(5)),
                                Duration.ofMinutes(15),
                                UUID::randomUUID)
                        .plan(
                                batch(),
                                new AlertPlan.Snapshot(List.of(), List.of(), Set.of(), List.of()),
                                now);
        when(mapper.upsertGroups(any())).thenReturn(0);
        assertThatThrownBy(() -> store.persist(plan))
                .isInstanceOf(DataIntegrityViolationException.class);
        var order = inOrder(tasks, mapper);
        order.verify(tasks).insertMany(plan.tasks());
        order.verify(mapper).upsertGroups(plan.groups());
        verify(mapper, never()).upsertAlerts(any());
        verify(mapper, never()).appendContexts(any());
    }
}
