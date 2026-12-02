package io.rcagent.task;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Claims queued tasks in batches (FOR UPDATE SKIP LOCKED), wakes on LISTEN/NOTIFY instead of waiting for
 * the poll interval, runs every task on its own virtual thread, and renews leases from a separate
 * thread so a blocked executor can never starve the heartbeat. The lease token stays the only execution
 * authority (ADR 0001): this class never decides ownership, the store's conditional updates do.
 */
public class TaskWorker implements SmartLifecycle {
    static final String CHANNEL = "task_queued";
    /** Upper bound on one blocking wait; close() needs the connection lock that the wait holds. */
    private static final int WAIT_SLICE_MILLIS = 500;
    private static final Logger LOG = LoggerFactory.getLogger(TaskWorker.class);

    private final MyBatisExecutionStore store;
    private final TaskExecution execution;
    private final LeaseMaintenance maintenance;
    private final DataSource dataSource;
    private final Duration fallbackPoll;
    private final Duration heartbeatInterval;
    private final Semaphore slots;
    private final ExecutorService runs = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeat =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon(true).name("task-heartbeat").factory());
    private volatile boolean running;
    private volatile Connection listening;
    private Thread listener;

    public TaskWorker(
            SchedulingProperties config,
            MyBatisExecutionStore store,
            TaskExecution execution,
            LeaseMaintenance maintenance,
            DataSource dataSource,
            Duration fallbackPoll,
            Duration heartbeatInterval) {
        this.slots = new Semaphore(config.maxActiveRuns());
        this.store = store;
        this.execution = execution;
        this.maintenance = maintenance;
        this.dataSource = dataSource;
        this.fallbackPoll = fallbackPoll;
        this.heartbeatInterval = heartbeatInterval;
    }

    private volatile boolean autoStartup = true;

    public TaskWorker autoStartup(boolean enabled) {
        this.autoStartup = enabled;
        return this;
    }

    @Override
    public boolean isAutoStartup() {
        return autoStartup;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public void start() {
        running = true;
        try {
            listening = openListener();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot LISTEN " + CHANNEL, e);
        }
        heartbeat.scheduleWithFixedDelay(
                this::renewLeases, heartbeatInterval.toMillis(), heartbeatInterval.toMillis(), TimeUnit.MILLISECONDS);
        listener = Thread.ofPlatform().daemon(true).name("task-listener").start(this::listen);
    }

    @Override
    public void stop() {
        running = false;
        heartbeat.shutdownNow();
        if (listener != null) {
            listener.interrupt();
            try {
                // Closing first would block on the lock held by the listener's wait.
                listener.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        closeQuietly(listening);
        runs.shutdownNow();
        try {
            if (!runs.awaitTermination(5, TimeUnit.SECONDS))
                LOG.warn("Task executions exceeded shutdown grace; leases will expire");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void renewLeases() {
        try {
            maintenance.maintain();
        } catch (RuntimeException e) {
            // A failed renewal must not cancel the schedule; the next tick retries.
            LOG.warn("Lease maintenance failed ({})", e.getClass().getSimpleName());
        }
    }

    private Connection openListener() throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            connection.setAutoCommit(true);
            try (var statement = connection.createStatement()) {
                statement.execute("LISTEN " + CHANNEL);
            }
            return connection;
        } catch (SQLException | RuntimeException e) {
            closeQuietly(connection);
            throw e;
        }
    }

    private void listen() {
        boolean due = true;
        long lastDrain = System.nanoTime();
        while (running) {
            try {
                if (due) {
                    drain();
                    lastDrain = System.nanoTime();
                }
                var notifications = listening.unwrap(PGConnection.class).getNotifications(WAIT_SLICE_MILLIS);
                // Drain on any notification, or when the fallback poll interval has elapsed.
                due = (notifications != null && notifications.length > 0)
                        || System.nanoTime() - lastDrain >= fallbackPoll.toNanos();
            } catch (SQLException | RuntimeException e) {
                if (!running) return;
                LOG.warn("Task listener lost its connection ({}); reconnecting", e.getClass().getSimpleName());
                closeQuietly(listening);
                reconnect();
                due = true;
            }
        }
    }

    private void reconnect() {
        while (running) {
            try {
                Thread.sleep(1000);
                listening = openListener();
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (SQLException | RuntimeException e) {
                LOG.warn("Task listener reconnect failed ({})", e.getClass().getSimpleName());
            }
        }
    }

    /** Claims as many tasks as there are free slots; safe to call concurrently from any thread. */
    void drain() {
        while (running) {
            int free = slots.drainPermits();
            if (free == 0) return;
            List<RunIdentity> claimed;
            try {
                claimed = store.claimBatch(free);
            } catch (RuntimeException e) {
                slots.release(free);
                throw e;
            }
            slots.release(free - claimed.size());
            for (RunIdentity run : claimed) submit(run);
            if (claimed.size() < free) return;
        }
    }

    private void submit(RunIdentity run) {
        try {
            runs.execute(() -> {
                try {
                    execution.executeClaimed(run.taskId(), run.runId());
                } finally {
                    slots.release();
                    try {
                        drain();
                    } catch (RuntimeException e) {
                        LOG.warn("Drain after completion failed ({})", e.getClass().getSimpleName());
                    }
                }
            });
        } catch (RuntimeException rejected) {
            // Claimed but never started: the lease expires and recovery requeues it.
            slots.release();
            LOG.warn("Task {} was claimed but could not be started", run.taskId());
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) return;
        try {
            connection.close();
        } catch (SQLException ignored) {
            // Closing a broken listener connection is best effort.
        }
    }
}
