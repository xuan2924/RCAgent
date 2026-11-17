package io.rcagent.task;

import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.*;

/** Bounded task workers with an explicit, process-exit-safe shutdown policy. */
public final class DiagnosisPool extends ThreadPoolExecutor {
    private final Duration shutdownGrace;
    private final Set<Future<?>> outstanding = ConcurrentHashMap.newKeySet();

    public DiagnosisPool(Duration shutdownGrace) {
        super(
                2,
                2,
                0,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(2),
                Thread.ofPlatform().daemon(true).name("diagnosis-", 0).factory(),
                new AbortPolicy());
        this.shutdownGrace = shutdownGrace;
    }

    @Override
    protected <T> RunnableFuture<T> newTaskFor(Runnable task, T result) {
        return newTaskFor(
                () -> {
                    task.run();
                    return result;
                });
    }

    @Override
    protected <T> RunnableFuture<T> newTaskFor(Callable<T> task) {
        var future =
                new FutureTask<T>(task) {
                    @Override
                    protected void done() {
                        outstanding.remove(this);
                    }
                };
        outstanding.add(future);
        return future;
    }

    @Override
    public void execute(Runnable command) {
        try {
            super.execute(command);
        } catch (RejectedExecutionException rejected) {
            if (command instanceof Future<?> future) future.cancel(false);
            throw rejected;
        }
    }

    public void stop() {
        shutdownNow();
        outstanding.forEach(future -> future.cancel(true));
        try {
            if (!awaitTermination(shutdownGrace.toMillis(), TimeUnit.MILLISECONDS))
                LoggerFactory.getLogger(DiagnosisPool.class)
                        .warn("Diagnostic workers exceeded shutdown grace; leases will expire");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
