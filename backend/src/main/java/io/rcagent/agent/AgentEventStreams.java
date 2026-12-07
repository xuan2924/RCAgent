package io.rcagent.agent;

import io.rcagent.agent.store.AgentEventMapper;
import io.rcagent.common.BusinessException;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Per-task fan-out: one virtual pull thread and one (xid, id) cursor per task, regardless of how
 * many browsers watch it. Every subscriber owns a bounded outbound queue and its own sender
 * virtual thread, so a slow or dead connection is dropped without stalling the shared pull loop.
 * Disconnects never change task state.
 */
@Component
public class AgentEventStreams {
    private static final Logger log = LoggerFactory.getLogger(AgentEventStreams.class);
    private static final long EMITTER_TIMEOUT_MILLIS = 60_000;
    private static final long FALLBACK_POLL_MILLIS = 10_000;
    private static final int PAGE_SIZE = 100;
    private static final int PAGES_PER_WAKE = 4;
    private static final int SUBSCRIBER_QUEUE = 256;

    private final AgentEventMapper mapper;
    private final int maxObserversPerTask;
    private final int maxObserversTotal;
    private final Supplier<SseEmitter> emitters;
    private final Map<UUID, TaskBroadcaster> broadcasters = new ConcurrentHashMap<>();
    private final Object admission = new Object();
    private final AtomicInteger observers = new AtomicInteger();
    private volatile boolean stopping;

    @Autowired
    public AgentEventStreams(AgentEventMapper mapper, AgentStreamProperties properties) {
        this(mapper, properties.maxObserversPerTask(), properties.maxObserversTotal(),
                () -> new SseEmitter(EMITTER_TIMEOUT_MILLIS));
    }

    /** Convenience constructor with the production defaults. */
    public AgentEventStreams(AgentEventMapper mapper) {
        this(mapper, 256, 1024, () -> new SseEmitter(EMITTER_TIMEOUT_MILLIS));
    }

    AgentEventStreams(AgentEventMapper mapper, int maxObserversPerTask, int maxObserversTotal,
            Supplier<SseEmitter> emitters) {
        this.mapper = mapper;
        this.maxObserversPerTask = maxObserversPerTask;
        this.maxObserversTotal = maxObserversTotal;
        this.emitters = emitters;
    }

    public SseEmitter open(UUID task, long cursor) {
        if (stopping) throw unavailable();
        TaskBroadcaster broadcaster = broadcasters.computeIfAbsent(task, TaskBroadcaster::new);
        // A resumed client only costs one xid lookup per distinct cursor, cached per task.
        long xid = cursor == 0 ? 0 : broadcaster.resumeXid(cursor);
        var subscriber = new Subscriber(task, cursor, xid, emitters.get());
        synchronized (admission) {
            if (stopping) throw unavailable();
            if (observers.get() >= maxObserversTotal) throw busy();
            if (broadcaster.isClosed()) {
                broadcaster = new TaskBroadcaster(task);
                broadcasters.put(task, broadcaster);
            }
            if (!broadcaster.attach(subscriber)) {
                if (broadcaster.isClosed()) {
                    broadcaster = new TaskBroadcaster(task);
                    broadcasters.put(task, broadcaster);
                    if (!broadcaster.attach(subscriber)) throw busy();
                } else {
                    throw busy();
                }
            }
            observers.incrementAndGet();
            subscriber.bind(broadcaster);
        }
        try {
            subscriber.start();
            broadcaster.ensureStarted();
        } catch (RuntimeException unavailable) {
            subscriber.close();
            throw unavailable;
        }
        return subscriber.emitter;
    }

    /** O(1): only the task's own pull loop is signalled, never every subscription. */
    public void wake(UUID task) {
        var broadcaster = broadcasters.get(task);
        if (broadcaster != null) broadcaster.wake();
    }

    @PreDestroy
    public void stop() {
        stopping = true;
        for (var broadcaster : List.copyOf(broadcasters.values())) broadcaster.closeAll();
        broadcasters.clear();
    }

    private static BusinessException busy() {
        return new BusinessException("EVENT_STREAM_BUSY", "事件连接数已达上限", HttpStatus.TOO_MANY_REQUESTS);
    }

    private static BusinessException unavailable() {
        return new BusinessException("EVENT_STREAM_UNAVAILABLE", "事件流正在停止", HttpStatus.SERVICE_UNAVAILABLE);
    }

    private final class TaskBroadcaster {
        private final UUID task;
        private final Map<Subscriber, Boolean> subscribers = new ConcurrentHashMap<>();
        private final Map<Long, Long> resumeXids = new ConcurrentHashMap<>();
        private final Semaphore signal = new Semaphore(0);
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicBoolean started = new AtomicBoolean();
        private volatile Thread puller;
        // Guarded by this; generation discards a page fetched before a late subscriber rewound us.
        private long queryXid;
        private long queryId;
        private long generation;

        TaskBroadcaster(UUID task) {
            this.task = task;
        }

        boolean isClosed() {
            return closed.get();
        }

        boolean attach(Subscriber subscriber) {
            if (closed.get()) return false;
            synchronized (this) {
                if (closed.get()) return false;
                if (subscribers.size() >= maxObserversPerTask) return false;
                if (subscribers.isEmpty() || behind(subscriber)) {
                    queryXid = subscriber.initialXid;
                    queryId = subscriber.initialCursor;
                    generation++;
                }
                subscribers.put(subscriber, Boolean.TRUE);
                signal.release();
                return true;
            }
        }

        private boolean behind(Subscriber subscriber) {
            return subscriber.initialXid < queryXid
                    || (subscriber.initialXid == queryXid && subscriber.initialCursor < queryId);
        }

        long resumeXid(long cursor) {
            return resumeXids.computeIfAbsent(cursor, id -> mapper.xidOf(task, id).orElse(0L));
        }

        void ensureStarted() {
            if (!started.compareAndSet(false, true)) return;
            // The first pull already observes this subscriber's position; its attach signal is stale.
            signal.drainPermits();
            try {
                puller = Thread.ofVirtual().name("agent-event-pull-" + task).start(this::loop);
            } catch (RuntimeException unavailable) {
                started.set(false);
                throw unavailable;
            }
        }

        void wake() {
            if (closed.get()) return;
            signal.drainPermits();
            signal.release();
        }

        void detach(Subscriber subscriber) {
            if (subscribers.remove(subscriber) != null) {
                observers.decrementAndGet();
                if (subscribers.isEmpty()) closeIfEmpty();
            }
        }

        private void closeIfEmpty() {
            synchronized (this) {
                if (!subscribers.isEmpty() || !closed.compareAndSet(false, true)) return;
            }
            broadcasters.remove(task, this);
            signal.release();
            var thread = puller;
            if (thread != null) thread.interrupt();
        }

        void closeAll() {
            synchronized (this) {
                if (!closed.compareAndSet(false, true)) return;
            }
            broadcasters.remove(task, this);
            signal.release();
            var thread = puller;
            if (thread != null) thread.interrupt();
            for (var subscriber : List.copyOf(subscribers.keySet())) subscriber.close();
        }

        private void loop() {
            while (!closed.get() && !stopping) {
                try {
                    pull();
                } catch (Exception failed) {
                    if (failed instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    // A transient database fault must not disconnect the war room; retry on wake/poll.
                    log.warn("Agent event pull failed for task {} ({})", task, failed.getClass().getSimpleName());
                }
                if (closed.get()) return;
                try {
                    signal.tryAcquire(FALLBACK_POLL_MILLIS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }

        private void pull() {
            for (int page = 0; page < PAGES_PER_WAKE && !closed.get(); page++) {
                var events = pullPage();
                if (events == null || events.isEmpty()) return;
                for (var event : events) {
                    for (var subscriber : subscribers.keySet()) {
                        if (!subscriber.offer(event)) {
                            subscriber.close(); // Slow consumer: drop it, never block the others.
                        }
                    }
                }
                if (events.size() < PAGE_SIZE) return;
            }
            signal.release(); // More pages may remain; continue without waiting for the fallback.
        }

        private List<AgentEventMapper.Event> pullPage() {
            long fromXid, fromId, expected;
            synchronized (this) {
                fromXid = queryXid;
                fromId = queryId;
                expected = generation;
            }
            var events = mapper.events(task, fromXid, fromId);
            synchronized (this) {
                if (closed.get() || expected != generation) return null;
                if (!events.isEmpty()) {
                    var last = events.getLast();
                    queryXid = last.xid();
                    queryId = last.id();
                }
            }
            return events;
        }
    }

    private final class Subscriber {
        private final UUID task;
        private final long initialCursor;
        private final long initialXid;
        private final SseEmitter emitter;
        private final ArrayBlockingQueue<AgentEventMapper.Event> outbound = new ArrayBlockingQueue<>(SUBSCRIBER_QUEUE);
        private final AtomicBoolean closed = new AtomicBoolean();
        /** Highest id already queued for this viewer; only the shared pull thread touches it. */
        private long offered;
        private volatile TaskBroadcaster broadcaster;
        private volatile Thread sender;

        Subscriber(UUID task, long cursor, long xid, SseEmitter emitter) {
            this.task = task;
            this.initialCursor = cursor;
            this.initialXid = xid;
            this.offered = cursor;
            this.emitter = emitter;
        }

        void bind(TaskBroadcaster broadcaster) {
            this.broadcaster = broadcaster;
        }

        void start() {
            emitter.onCompletion(this::close);
            emitter.onTimeout(() -> {
                close();
                emitter.complete();
            });
            emitter.onError(ignored -> close());
            sender = Thread.ofVirtual().name("agent-event-send-" + task).start(this::sendLoop);
        }

        boolean offer(AgentEventMapper.Event event) {
            if (closed.get() || event.id() <= offered) return true;
            if (!outbound.offer(event)) return false;
            offered = event.id();
            return true;
        }

        private void sendLoop() {
            try {
                while (!closed.get()) {
                    var event = outbound.take();
                    if (closed.get()) return;
                    emitter.send(SseEmitter.event()
                            .id(Long.toString(event.id()))
                            .name("run-event")
                            .data(AgentWorkspaceQueries.Event.of(event)));
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException failed) {
                close();
            }
        }

        void close() {
            if (!closed.compareAndSet(false, true)) return;
            var owner = broadcaster;
            if (owner != null) owner.detach(this);
            var thread = sender;
            if (thread != null) thread.interrupt();
            completeQuietly();
        }

        private void completeQuietly() {
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // The connection may already be gone; there is nothing else to clean up.
            }
        }
    }
}
