package io.rcagent.task;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.*;

@Component
public class KafkaTaskWorker {
    private static final Logger LOG = LoggerFactory.getLogger(KafkaTaskWorker.class);
    private final TaskExecution execution;
    private final ThreadPoolExecutor pool;
    private final SchedulingProperties config;

    public KafkaTaskWorker(
            TaskExecution execution, ThreadPoolExecutor pool, SchedulingProperties config) {
        this.execution = execution;
        this.pool = pool;
        this.config = config;
    }

    @KafkaListener(
            topics = "${rcagent.scheduling.topic}",
            groupId = "rcagent-diagnosis-v1",
            concurrency = "2")
    public void receive(String notification) throws Exception {
        UUID id;
        try {
            if (notification == null || notification.length() != 36)
                throw new IllegalArgumentException("Invalid ID");
            id = UUID.fromString(notification);
        } catch (IllegalArgumentException invalid) {
            LOG.warn("Rejected malformed diagnostic notification; no task executed");
            return;
        }
        Future<?> job = pool.submit(() -> execution.execute(id));
        try {
            job.get(config.timeoutSeconds() + 15L, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            job.cancel(true);
            Thread.currentThread().interrupt();
            throw e;
        } catch (TimeoutException e) {
            job.cancel(true);
            throw e;
        }
        // The listener container commits only after successful return. Store failures propagate.
    }
}
