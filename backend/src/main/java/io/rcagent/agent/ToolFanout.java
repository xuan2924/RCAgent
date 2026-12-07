package io.rcagent.agent;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Bounded same-round fan-out on virtual threads. The caller keeps all mutable run state: workers
 * only execute one tool call and return its result, so results are paired by call id. JEP 444
 * virtual threads are not pooled; concurrency is bounded by a semaphore instead of a thread pool.
 */
final class ToolFanout implements AutoCloseable {
    private final ExecutorService executor;
    private final Semaphore permits;

    ToolFanout(int concurrency) {
        if (concurrency < 1) throw new IllegalArgumentException("concurrency must be positive");
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.permits = new Semaphore(concurrency);
    }

    <T> Future<T> submit(Callable<T> call) {
        try {
            return executor.submit(
                    () -> {
                        try {
                            permits.acquire();
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new BusinessException(
                                    "AGENT_INTERRUPTED", "诊断运行已被中断", HttpStatus.CONFLICT);
                        }
                        try {
                            return call.call();
                        } finally {
                            permits.release();
                        }
                    });
        } catch (RejectedExecutionException busy) {
            throw new BusinessException(
                    "AGENT_TOOL_BUDGET", "并发工具队列已满", HttpStatus.TOO_MANY_REQUESTS);
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
