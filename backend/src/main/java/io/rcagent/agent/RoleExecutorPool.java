package io.rcagent.agent;

import jakarta.annotation.PreDestroy;

import org.springframework.stereotype.Component;

import java.util.concurrent.*;

/** Separate bounded capacity; child roles never recursively wait for child slots. */
@Component
public class RoleExecutorPool {
    private final ThreadPoolExecutor executor =
            new ThreadPoolExecutor(
                    2,
                    2,
                    0,
                    TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(2),
                    runnable -> {
                        var thread = new Thread(runnable, "diagnostic-role");
                        thread.setDaemon(true);
                        return thread;
                    },
                    new ThreadPoolExecutor.AbortPolicy());

    public <T> Future<T> submit(Callable<T> work) {
        return executor.submit(work);
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
