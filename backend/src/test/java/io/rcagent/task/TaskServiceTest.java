package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class TaskServiceTest {
    private final TaskStore store = new MemoryStore();
    private final TaskService service =
            new TaskService(store, org.mockito.Mockito.mock(ExecutionStore.class));
    private final Instant start = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void administratorCreatesAndReadsAnUnexecutedTask() {
        var result =
                service.create(
                        new TaskRequest("订单请求超时", "order-service", start, start.plusSeconds(600)),
                        "admin");
        assertThat(result.status()).isEqualTo("QUEUED");
        assertThat(result.createdBy()).isEqualTo("admin");
        assertThat(service.get(result.id())).isEqualTo(result);
        assertThat(service.list(null, 20)).containsExactly(result);
    }

    @Test
    void rejectsReversedAndOversizedWindows() {
        assertThatThrownBy(
                        () ->
                                service.create(
                                        new TaskRequest("timeout", "orders", start, start),
                                        "admin"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("时间");
        assertThatThrownBy(
                        () ->
                                service.create(
                                        new TaskRequest(
                                                "timeout",
                                                "orders",
                                                start,
                                                start.plusSeconds(86401)),
                                        "admin"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void emptyListIsNotAFailureAndMissingTaskIsNotAnEmptyTask() {
        assertThat(service.list(null, 20)).isEmpty();
        assertThatThrownBy(() -> service.get(UUID.randomUUID()))
                .isInstanceOf(BusinessException.class);
    }

    static class MemoryStore implements TaskStore {
        final Map<UUID, TaskView> rows = new LinkedHashMap<>();

        public void insert(TaskView task) {
            rows.put(task.id(), task);
        }

        public void insertMany(List<TaskView> tasks) {
            tasks.forEach(this::insert);
        }

        public List<TaskView> lockMany(Set<UUID> ids) {
            return ids.stream().map(rows::get).filter(Objects::nonNull).toList();
        }

        public Optional<TaskView> find(UUID id) {
            return Optional.ofNullable(rows.get(id));
        }

        public List<TaskView> list(UUID before, int limit) {
            return rows.values().stream()
                    .filter(
                            t ->
                                    before == null
                                            || t.createdAt().isBefore(rows.get(before).createdAt()))
                    .limit(limit)
                    .toList();
        }
    }
}
