package io.rcagent.agent;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 */
@Component
public class TaskEventNotifications {
    static final String CHANNEL = "rcagent:task-events";
    private static final Logger log = LoggerFactory.getLogger(TaskEventNotifications.class);
    private final AgentEventStreams streams;
    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer listener;
    private final ThreadPoolExecutor sending =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(64),
                    runnable -> {
                        var thread = new Thread(runnable, "agent-event-notifications");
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

    @org.springframework.beans.factory.annotation.Autowired
    public TaskEventNotifications(
            ObjectProvider<RedisConnectionFactory> factories, AgentEventStreams streams) {
        this(factories, streams, UUID.randomUUID().toString());
    }

    TaskEventNotifications(
            ObjectProvider<RedisConnectionFactory> factories,
            AgentEventStreams streams,
            String nodeId) {
        this.streams = streams;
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
        listener.setTaskExecutor(this::submit);
        listener.setSubscriptionExecutor(subscription);
        listener.addMessageListener(
                (message, pattern) ->
                        receive(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(CHANNEL));
        listener.afterPropertiesSet();
    }

    /** Payload is {@code nodeId:taskId}. Our own broadcast was already applied locally after commit. */
    void receive(String payload) {
        int separator = payload.indexOf(':');
        if (separator <= 0) {
            log.warn("Ignoring invalid task event notification");
            return;
        }
        if (payload.substring(0, separator).equals(nodeId)) return;
        try {
            streams.wake(UUID.fromString(payload.substring(separator + 1)));
        } catch (IllegalArgumentException invalid) {
            log.warn("Ignoring invalid task event notification");
        }
    }

    @PostConstruct
    public void start() {
        if (listener != null) submit(() -> listener.start());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void committed(TaskEventCreated event) {
        streams.wake(event.taskId());
        if (redis != null) submit(() -> redis.convertAndSend(CHANNEL, nodeId + ":" + event.taskId()));
    }

    private void submit(Runnable work) {
        try {
            sending.execute(
                    () -> {
                        try {
                            work.run();
                        } catch (RuntimeException unavailable) {
                            log.warn(
                                    "Task event Redis notification unavailable; PostgreSQL cursor"
                                            + " polling remains active");
                        }
                    });
        } catch (RejectedExecutionException busy) {
            log.warn(
                    "Task event notification queue unavailable; PostgreSQL cursor polling remains"
                            + " active");
        }
    }

    @PreDestroy
    public void stop() throws Exception {
        sending.shutdownNow();
        try {
            if (listener != null) listener.destroy();
        } finally {
            subscription.shutdownNow();
        }
    }
}
