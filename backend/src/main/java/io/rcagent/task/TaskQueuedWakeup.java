package io.rcagent.task;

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
import java.util.concurrent.*;

/**
 * Wakes idle workers after an enqueue transaction commits. The local worker wakes synchronously;
 * other nodes receive the Redis broadcast. A missing or broken Redis only logs: the worker's
 * fallback poll is the durable safety net, and PostgreSQL remains the queue authority.
 */
@Component
public class TaskQueuedWakeup {
    static final String CHANNEL = "rcagent:task-queued";
    private static final Logger log = LoggerFactory.getLogger(TaskQueuedWakeup.class);
    private final ObjectProvider<TaskWorker> worker;
    private final StringRedisTemplate redis;
    private final RedisMessageListenerContainer listener;
    private final ThreadPoolExecutor outbound =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(64),
                    Thread.ofPlatform().daemon(true).name("task-queued-publish").factory(),
                    new ThreadPoolExecutor.AbortPolicy());
    private final ExecutorService inbound = Executors.newVirtualThreadPerTaskExecutor();
    private final ThreadPoolExecutor subscription =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(1),
                    Thread.ofPlatform().daemon(true).name("task-queued-subscription").factory(),
                    new ThreadPoolExecutor.AbortPolicy());

    public TaskQueuedWakeup(
            SchedulingProperties config,
            ObjectProvider<TaskWorker> worker,
            ObjectProvider<RedisConnectionFactory> factories) {
        this.worker = worker;
        var factory = factories.getIfAvailable();
        if (config.wakeupMode() != WakeupMode.REDIS_PUBSUB || factory == null) {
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

    @PostConstruct
    public void start() {
        if (listener == null) return;
        try {
            listener.start();
        } catch (RuntimeException unavailable) {
            log.warn("Task-queued Redis subscription unavailable; the fallback poll remains active");
        }
    }

    /** Fires after commit so no worker is woken for a rolled-back enqueue. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void queued(TaskQueued event) {
        wakeLocalWorker();
        publish();
    }

    void receive(String payload) {
        wakeLocalWorker();
    }

    private void wakeLocalWorker() {
        var target = worker.getIfAvailable();
        if (target != null) target.wake();
    }

    private void publish() {
        if (redis == null) return;
        try {
            outbound.execute(
                    () -> {
                        try {
                            redis.convertAndSend(CHANNEL, "queued");
                        } catch (Exception unavailable) {
                            if (unavailable instanceof InterruptedException) {
                                Thread.currentThread().interrupt();
                            } else {
                                log.warn(
                                        "Task-queued Redis broadcast unavailable; the fallback poll remains active");
                            }
                        }
                    });
        } catch (RejectedExecutionException busy) {
            log.warn("Task-queued broadcast queue full; the fallback poll remains active");
        }
    }

    private void dispatch(Runnable work) {
        try {
            inbound.execute(work);
        } catch (RejectedExecutionException stopped) {
            log.warn("Task-queued subscription is stopping; the fallback poll remains active");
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
