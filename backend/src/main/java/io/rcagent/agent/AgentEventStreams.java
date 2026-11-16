package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Bounded replay subscriptions. Disconnects never change task state. */
@Component
public class AgentEventStreams {
    private final AgentMapper mapper;
    private final Semaphore admission = new Semaphore(16);
    private final ScheduledThreadPoolExecutor polling = new ScheduledThreadPoolExecutor(2, runnable -> {
        var thread = new Thread(runnable, "agent-event-stream"); thread.setDaemon(true); return thread;
    });
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();
    public AgentEventStreams(AgentMapper mapper) {
        this.mapper = mapper;
        polling.setRemoveOnCancelPolicy(true);
        polling.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }
    public SseEmitter open(UUID task, long cursor) {
        if (!admission.tryAcquire()) throw new BusinessException("EVENT_STREAM_BUSY", "事件连接数已达上限", HttpStatus.TOO_MANY_REQUESTS);
        var subscription = new Subscription(task, cursor);
        subscriptions.add(subscription);
        subscription.emitter.onCompletion(subscription::close);
        subscription.emitter.onTimeout(() -> { subscription.close(); subscription.emitter.complete(); });
        subscription.emitter.onError(ignored -> subscription.close());
        try { subscription.start(); }
        catch (RejectedExecutionException e) { subscription.close(); throw new BusinessException("EVENT_STREAM_UNAVAILABLE", "事件流正在停止", HttpStatus.SERVICE_UNAVAILABLE); }
        return subscription.emitter;
    }
    private final class Subscription {
        final SseEmitter emitter = new SseEmitter(60000L);
        final UUID task;
        long cursor;
        final AtomicBoolean closed = new AtomicBoolean();
        final AtomicReference<ScheduledFuture<?>> future = new AtomicReference<>();
        Subscription(UUID task, long cursor) { this.task = task; this.cursor = cursor; }
        void start() {
            if (closed.get()) return;
            var scheduled = polling.scheduleWithFixedDelay(this::poll, 0, 1, TimeUnit.SECONDS);
            future.set(scheduled);
            if (closed.get()) scheduled.cancel(false);
        }
        void poll() {
            if (closed.get()) return;
            try {
                var events = mapper.events(task, cursor);
                for (var event : events) {
                    if (closed.get()) return;
                    emitter.send(SseEmitter.event().id(Long.toString(event.id())).name("run-event").data(AgentController.event(event)));
                    cursor = event.id();
                }
                if (events.isEmpty()) emitter.send(SseEmitter.event().comment("heartbeat"));
            } catch (IOException | RuntimeException e) {
                close(); emitter.complete(); // Never send raw infrastructure exceptions to clients.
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
        for (var subscription : subscriptions) { subscription.close(); subscription.emitter.complete(); }
        polling.shutdownNow();
    }
}
