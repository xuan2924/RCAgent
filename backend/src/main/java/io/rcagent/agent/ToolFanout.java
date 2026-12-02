package io.rcagent.agent;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.concurrent.*;

/**
 * Bounded same-round fan-out on virtual threads. The caller keeps all mutable run state:
 * workers only execute one tool call and return its result, so results are paired by call id.
 */
final class ToolFanout implements AutoCloseable {
    private final ThreadPoolExecutor pool;

    ToolFanout(int concurrency) {
        if (concurrency < 1) throw new IllegalArgumentException("concurrency must be positive");
        this.pool =
                new ThreadPoolExecutor(
                        concurrency,
                        concurrency,
                        0,
                        TimeUnit.SECONDS,
                        new LinkedBlockingQueue<>(64),
                        Thread.ofVirtual().name("agent-tool-", 0).factory(),
                        new ThreadPoolExecutor.AbortPolicy());
    }

    <T> Future<T> submit(Callable<T> call) {
        try {
            return pool.submit(call);
        } catch (RejectedExecutionException busy) {
            throw new BusinessException(
                    "AGENT_TOOL_BUDGET", "并发工具队列已满", HttpStatus.TOO_MANY_REQUESTS);
        }
    }

    @Override
    public void close() {
        pool.shutdownNow();
        try {
            pool.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
