package io.rcagent.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

/** The wake-up event is published inside the write so listeners can wait for AFTER_COMMIT. */
class TaskQueueEventTest {
    static final Instant START = Instant.EPOCH;

    static TaskView task(String service) {
        return new TaskView(UUID.randomUUID(), "symptom", service, START, START.plusSeconds(60),
                "QUEUED", "admin", START, null);
    }

    @Test
    void manualInsertPublishesOneWakeupForTheWrittenTask() {
        var mapper = mock(TaskMapper.class);
        var published = new ArrayList<Object>();
        var store = new MyBatisTaskStore(mapper, SchedulingProperties.defaults(), published::add);
        var task = task("orders");

        store.insertManual(task, "req", "digest");

        assertThat(published).containsExactly(new TaskQueued(task.id()));
        verify(mapper).insertManual(any(), eq("req"), eq("digest"), anyInt());
    }

    @Test
    void alertBatchPublishesOneWakeupForTheWholeBatch() {
        var mapper = mock(TaskMapper.class);
        var published = new ArrayList<Object>();
        var store = new MyBatisTaskStore(mapper, SchedulingProperties.defaults(), published::add);
        var first = TaskInputSnapshot.capture(task("orders"), List.of());
        var second = TaskInputSnapshot.capture(task("gateway"), List.of());
        when(mapper.insertMany(anyList(), anyInt())).thenReturn(2);

        store.insertMany(List.of(first, second));

        assertThat(published).containsExactly(new TaskQueued(first.task().id()));
    }

    @Test
    void replayingAnExistingReceiptPublishesNothing() {
        var mapper = mock(TaskMapper.class);
        var published = new ArrayList<Object>();
        var store = new MyBatisTaskStore(mapper, SchedulingProperties.defaults(), published::add);
        var existing = task("orders");
        when(mapper.findManual("admin", "req")).thenReturn(Optional.of(new TaskReceipt(existing.id(), "digest")));
        when(mapper.find(existing.id())).thenReturn(Optional.of(existing));

        assertThat(store.insertManual(existing, "req", "digest").id()).isEqualTo(existing.id());

        assertThat(published).isEmpty();
        verify(mapper, never()).insertManual(any(), any(), any(), anyInt());
    }
}
