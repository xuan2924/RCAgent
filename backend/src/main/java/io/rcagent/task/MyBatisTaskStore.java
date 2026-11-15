package io.rcagent.task;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Repository
public class MyBatisTaskStore implements TaskStore {
    private final TaskMapper mapper;
    public MyBatisTaskStore(TaskMapper mapper) { this.mapper = mapper; }
    @Transactional
    public void insert(TaskView task) {
        mapper.insert(task);
        mapper.enqueue(UUID.randomUUID(), task.id());
    }
    public Optional<TaskView> find(UUID id) { return mapper.find(id); }
    public List<TaskView> list(UUID before, int limit) { return mapper.list(before, limit); }
}
