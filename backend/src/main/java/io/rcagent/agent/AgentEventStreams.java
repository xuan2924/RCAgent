package io.rcagent.agent;

import io.rcagent.agent.store.AgentEventMapper;
import io.rcagent.common.BusinessException;

import jakarta.annotation.PreDestroy;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded replay subscriptions. Disconnects never change task state. */
@Component
public class AgentEventStreams {
    private final AgentEventMapper mapper;
    private final Semaphore admission = new Semaphore(16);
    private final ScheduledThreadPoolExecutor polling =
            new ScheduledThreadPoolExecutor(
                    2,
                    runnable -> {
                        var thread = new Thread(runnable, "agent-event-stream");
                        thread.setDaemon(true);
                        return thread;
                    });
    private final ThreadPoolExecutor drains =
            new ThreadPoolExecutor(
                    16,
                    16,
                    0,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(16),
                    runnable -> {
                        var thread = new Thread(runnable, "agent-event-drain");
                        thread.setDaemon(true);
                        return thread;
                    },
                    new ThreadPoolExecutor.AbortPolicy());
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();

    public AgentEventStreams(AgentEventMapper mapper) {
        this.mapper = mapper;
        polling.setRemoveOnCancelPolicy(true);
        polling.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    public SseEmitter open(UUID task, long cursor) {
        if (!admission.tryAcquire())
            throw new BusinessException(
                    "EVENT_STREAM_BUSY", "事件连接数已达上限", HttpStatus.TOO_MANY_REQUESTS);
        var subscription = new Subscription(task, cursor);
        subscriptions.add(subscription);
        subscription.emitter.onCompletion(subscription::close);
        subscription.emitter.onTimeout(
                () -> {
                    subscription.close();
                    subscription.emitter.complete();
                });
        subscription.emitter.onError(ignored -> subscription.close());
        try {
            subscription.start();
        } catch (RejectedExecutionException e) {
            subscription.close();
            throw new BusinessException(
                    "EVENT_STREAM_UNAVAILABLE", "事件流正在停止", HttpStatus.SERVICE_UNAVAILABLE);
        }
        return subscription.emitter;
    }

    public void wake(UUID task) {
        for (var subscription : subscriptions) {
            if (subscription.task.equals(task)) subscription.signal();
        }
    }

    private final class Subscription {
        final SseEmitter emitter = new SseEmitter(60000L);
        final UUID task;
        long cursor;
        long xid;
        boolean resolved;
        final AtomicBoolean closed = new AtomicBoolean();
        final AtomicReference<ScheduledFuture<?>> future = new AtomicReference<>();

        Subscription(UUID task, long cursor) {
            this.task = task;
            this.cursor = cursor;
        }

        boolean dirty;
        boolean scheduled;

        void start() {
            var fallback = polling.scheduleWithFixedDelay(this::signal, 10, 10, TimeUnit.SECONDS);
            future.set(fallback);
            signal();
            if (closed.get()) fallback.cancel(false);
        }

        synchronized void signal() {
            if (closed.get()) return;
            dirty = true;
            if (scheduled) return;
            scheduled = true;
            try {
                drains.execute(this::drain);
            } catch (RejectedExecutionException unavailable) {
                scheduled = false;
                close();
                emitter.complete();
            }
        }

        void drain() {
            try {
                for (int page = 0; page < 4 && !closed.get(); page++) {
                    synchronized (this) {
                        dirty = false;
                    }
                    if (!resolved) {
                        // Resume from a client-held event id: recover its xid once, outside any transaction.
                        xid = cursor == 0 ? 0 : mapper.xidOf(task, cursor).orElse(0L);
                        resolved = true;
                    }
                    var events = mapper.events(task, xid, cursor);
                    for (var event : events) {
                        if (closed.get()) return;
                        emitter.send(
                                SseEmitter.event()
                                        .id(Long.toString(event.id()))
                                        .name("run-event")
                                        .data(AgentWorkspaceQueries.Event.of(event)));
                        xid = event.xid();
                        cursor = event.id();
                    }
                    synchronized (this) {
                        dirty |= events.size() == 100;
                        if (!dirty) break;
                    }
                }
            } catch (IOException | RuntimeException e) {
                close();
                emitter.complete(); // Never send raw infrastructure exceptions to clients.
            } finally {
                synchronized (this) {
                    scheduled = false;
                    // The same lock covers wake-up and handoff, including a wake during the final
                    // query.
                    if (dirty && !closed.get()) signal();
                }
            }
        }

        void close() {
            if (!closed.compareAndSet(false, true)) return;
            var scheduled = future.get();
            if (scheduled != null) scheduled.cancel(false);
            subscriptions.remove(this);
            admission.release();
        }
    }

    @PreDestroy
    public void stop() {
        for (var subscription : subscriptions) {
            subscription.close();
            subscription.emitter.complete();
        }
        polling.shutdownNow();
        drains.shutdownNow();
    }
}
