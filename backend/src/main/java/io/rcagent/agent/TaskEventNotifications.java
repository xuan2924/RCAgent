package io.rcagent.agent;

import io.rcagent.task.TaskCancelled;
import io.rcagent.task.TaskExecution;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * One shared subscription, best-effort notifications; no Redis dependency in the write transaction.
 * Cancellation uses the same channel as a fast path: the node running the task interrupts its
 * executor immediately, while PostgreSQL remains the durable ownership authority.
 */
@Component
public class TaskEventNotifications {
    static final String CHANNEL = "rcagent:task-events";
    private static final String CANCEL = "cancel:";
    private static final Logger log = LoggerFactory.getLogger(TaskEventNotifications.class);
    private final AgentEventStreams streams;
    private final TaskExecution executions;
    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer listener;
    /** Outbound publishing has its own executor so Redis back-pressure cannot delay inbound cancels. */
    private final ThreadPoolExecutor outbound =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(64),
                    runnable -> {
                        var thread = new Thread(runnable, "agent-event-outbound");
                        thread.setDaemon(true);
                        return thread;
                    },
                    new ThreadPoolExecutor.AbortPolicy());

    private final ThreadPoolExecutor inbound =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(64),
                    runnable -> {
                        var thread = new Thread(runnable, "agent-event-inbound");
                        thread.setDaemon(true);
                        return thread;
                    },
                    new ThreadPoolExecutor.AbortPolicy());

    private final ThreadPoolExecutor subscription =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(1),
                    runnable -> {
                        var thread = new Thread(runnable, "agent-event-subscription");
                        thread.setDaemon(true);
                        return thread;
                    },
                    new ThreadPoolExecutor.AbortPolicy());

    private final String nodeId;

    @Autowired
    public TaskEventNotifications(
            ObjectProvider<RedisConnectionFactory> factories,
            AgentEventStreams streams,
            TaskExecution executions) {
        this(factories, streams, UUID.randomUUID().toString(), executions);
    }

    public TaskEventNotifications(
            ObjectProvider<RedisConnectionFactory> factories, AgentEventStreams streams) {
        this(factories, streams, UUID.randomUUID().toString(), null);
    }

    TaskEventNotifications(
            ObjectProvider<RedisConnectionFactory> factories,
            AgentEventStreams streams,
            String nodeId) {
        this(factories, streams, nodeId, null);
    }

    TaskEventNotifications(
            ObjectProvider<RedisConnectionFactory> factories,
            AgentEventStreams streams,
            String nodeId,
            TaskExecution executions) {
        this.streams = streams;
        this.executions = executions;
        this.nodeId = nodeId;
        var factory = factories.getIfAvailable();
        if (factory == null) {
            redis = null;
            listener = null;
            return;
        }
        redis = new StringRedisTemplate(factory);
        listener = new RedisMessageListenerContainer();
        listener.setConnectionFactory(factory);
        listener.setTaskExecutor(this::dispatch);
        listener.setSubscriptionExecutor(subscription);
        listener.addMessageListener(
                (message, pattern) ->
                        receive(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(CHANNEL));
        listener.afterPropertiesSet();
    }

    /**
     * Payload is {@code nodeId:taskId} for event wake-ups and {@code nodeId:cancel:taskId} for
     * cancellation. Our own broadcast was already applied locally after commit.
     */
    void receive(String payload) {
        int separator = payload.indexOf(':');
        if (separator <= 0) {
            log.warn("Ignoring invalid task event notification");
            return;
        }
        if (payload.substring(0, separator).equals(nodeId)) return;
        String body = payload.substring(separator + 1);
        try {
            if (body.startsWith(CANCEL)) {
                UUID task = UUID.fromString(body.substring(CANCEL.length()));
                interrupt(task);
                streams.wake(task);
            } else {
                streams.wake(UUID.fromString(body));
            }
        } catch (IllegalArgumentException invalid) {
            log.warn("Ignoring invalid task event notification");
        }
    }

    @PostConstruct
    public void start() {
        if (listener == null) return;
        try {
            listener.start();
        } catch (RuntimeException unavailable) {
            log.warn("Task event Redis subscription unavailable; PostgreSQL cursor polling remains active");
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void committed(TaskEventCreated event) {
        streams.wake(event.taskId());
        broadcast(event.taskId().toString());
    }

    /** Cancel fast path: local interrupt first, then broadcast to the node that may own the run. */
    @TransactionalEventListener(
            phase = TransactionPhase.AFTER_COMMIT,
            fallbackExecution = true)
    public void cancelled(TaskCancelled event) {
        interrupt(event.taskId());
        streams.wake(event.taskId());
        broadcast(CANCEL + event.taskId());
    }

    private void interrupt(UUID task) {
        if (executions != null) executions.interruptTask(task);
    }

    private void broadcast(String body) {
        if (redis == null) return;
        try {
            outbound.execute(
                    () -> {
                        try {
                            redis.convertAndSend(CHANNEL, nodeId + ":" + body);
                        } catch (Exception unavailable) {
                            if (unavailable instanceof InterruptedException) {
                                Thread.currentThread().interrupt();
                            } else {
                                log.warn(
                                        "Task event Redis notification unavailable; PostgreSQL cursor"
                                                + " polling remains active");
                            }
                        }
                    });
        } catch (RejectedExecutionException busy) {
            log.warn(
                    "Task event notification queue unavailable; PostgreSQL cursor polling remains"
                            + " active");
        }
    }

    /** Inbound listener dispatch is independent of the outbound publisher. */
    void dispatch(String payload) {
        try {
            inbound.execute(() -> receive(payload));
        } catch (RejectedExecutionException busy) {
            log.warn("Task event inbound queue unavailable; the cursor poll remains active");
        }
    }

    private void dispatch(Runnable work) {
        try {
            inbound.execute(work);
        } catch (RejectedExecutionException busy) {
            log.warn("Task event inbound queue unavailable; the cursor poll remains active");
        }
    }

    @PreDestroy
    public void stop() throws Exception {
        outbound.shutdownNow();
        inbound.shutdownNow();
        try {
            if (listener != null) listener.destroy();
        } finally {
            subscription.shutdownNow();
        }
    }
}
