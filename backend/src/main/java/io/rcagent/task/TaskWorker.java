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
 * Claims queued tasks in batches (FOR UPDATE SKIP LOCKED), runs every task on its own virtual
 * thread, and renews leases from a separate thread so a blocked executor can never starve the
 * heartbeat. Wake-up is configurable: Redis Pub/Sub (default), a dedicated unpooled LISTEN
 * connection, or polling. No wake-up path can prevent startup; the fallback poll always remains.
 */
public class TaskWorker implements SmartLifecycle {
    static final String CHANNEL = "task_queued";
    /** Upper bound on one blocking LISTEN wait; stop() needs the loop to observe running=false. */
    private static final int WAIT_SLICE_MILLIS = 500;
    private static final Logger LOG = LoggerFactory.getLogger(TaskWorker.class);

    private final MyBatisExecutionStore store;
    private final TaskExecution execution;
    private final LeaseMaintenance maintenance;
    private final DataSource listenDataSource;
    private final WakeupMode wakeupMode;
    private final Duration fallbackPoll;
    private final Duration heartbeatInterval;
    private final Semaphore slots;
    private final ExecutorService runs = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeat =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon(true).name("task-heartbeat").factory());
    /** At most one pending wake-up; repeated notifications collapse into one drain. */
    private final Semaphore wakeup = new Semaphore(0);
    private volatile boolean running;
    private volatile Thread poller;
    private volatile Thread listener;

    public TaskWorker(
            SchedulingProperties config,
            MyBatisExecutionStore store,
            TaskExecution execution,
            LeaseMaintenance maintenance,
            DataSource listenDataSource,
            Duration fallbackPoll,
            Duration heartbeatInterval) {
        this.slots = new Semaphore(config.workerConcurrency());
        this.store = store;
        this.execution = execution;
        this.maintenance = maintenance;
        this.listenDataSource = listenDataSource;
        this.wakeupMode = config.wakeupMode();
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
        if (wakeupMode == WakeupMode.PG_LISTEN) {
            // The listener opens its own unpooled connection lazily; a failure only logs and polls.
            listener = Thread.ofVirtual().name("task-pg-listener").start(this::listen);
        }
        heartbeat.scheduleWithFixedDelay(
                this::renewLeases, heartbeatInterval.toMillis(), heartbeatInterval.toMillis(), TimeUnit.MILLISECONDS);
        poller = Thread.ofVirtual().name("task-poller").start(this::poll);
    }

    @Override
    public void stop() {
        running = false;
        heartbeat.shutdownNow();
        wake(); // Unblock the poller before interrupting it.
        joinQuietly(poller);
        joinQuietly(listener);
        runs.shutdownNow();
        try {
            if (!runs.awaitTermination(5, TimeUnit.SECONDS))
                LOG.warn("Task executions exceeded shutdown grace; leases will expire");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Wake this node's drain loop. Cross-node wake-ups arrive through Redis or LISTEN. */
    public void wake() {
        if (!running) return;
        wakeup.drainPermits();
        wakeup.release();
    }

    private void poll() {
        while (running) {
            try {
                drain();
            } catch (RuntimeException e) {
                LOG.warn("Task claim failed ({})", e.getClass().getSimpleName());
            }
            if (!running) return;
            try {
                wakeup.tryAcquire(fallbackPoll.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void listen() {
        while (running) {
            try (Connection connection = openListener()) {
                wake(); // Catch up on notifications missed while the connection was being opened.
                while (running) {
                    var notifications =
                            connection.unwrap(PGConnection.class).getNotifications(WAIT_SLICE_MILLIS);
                    if (notifications != null && notifications.length > 0) wake();
                }
            } catch (SQLException | RuntimeException e) {
                if (!running) return;
                LOG.warn(
                        "PG_LISTEN unavailable ({}); polling every {}s remains active",
                        e.getClass().getSimpleName(),
                        fallbackPoll.toSeconds());
                if (!sleep(1000)) return;
            }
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
        if (listenDataSource == null)
            throw new SQLException("No unpooled listener DataSource configured");
        Connection connection = listenDataSource.getConnection();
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

    private static boolean sleep(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void joinQuietly(Thread thread) {
        if (thread == null) return;
        thread.interrupt();
        try {
            thread.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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
