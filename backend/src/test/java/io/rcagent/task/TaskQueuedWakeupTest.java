package io.rcagent.task;

import static org.mockito.Mockito.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnectionFactory;

class TaskQueuedWakeupTest {
    static SchedulingProperties settings(WakeupMode mode) {
        return new SchedulingProperties(600, 4, 1, 0, 8, 56, 5, 10, mode, true);
    }

    static org.springframework.beans.factory.ObjectProvider<TaskWorker> workers(TaskWorker worker) {
        var beans = new StaticListableBeanFactory();
        beans.addBean("worker", worker);
        return beans.getBeanProvider(TaskWorker.class);
    }

    static org.springframework.beans.factory.ObjectProvider<RedisConnectionFactory> redis(
            RedisConnectionFactory factory) {
        var beans = new StaticListableBeanFactory();
        beans.addBean("redis", factory);
        return beans.getBeanProvider(RedisConnectionFactory.class);
    }

    @Test
    void offlineRedisStillWakesTheLocalWorkerWithoutFailingTheCommit() throws Exception {
        var worker = mock(TaskWorker.class);
        var factory = mock(RedisConnectionFactory.class);
        when(factory.getConnection()).thenThrow(new RedisConnectionFailureException("offline"));
        var wakeup = new TaskQueuedWakeup(settings(WakeupMode.REDIS_PUBSUB), workers(worker), redis(factory));
        try {
            wakeup.queued(new TaskQueued(UUID.randomUUID()));

            verify(worker).wake();
            verify(factory, timeout(2000)).getConnection(); // broadcast attempted, failure swallowed
        } finally {
            wakeup.stop();
        }
    }

    @Test
    void incomingBroadcastWakesTheLocalWorker() throws Exception {
        var worker = mock(TaskWorker.class);
        var factory = mock(RedisConnectionFactory.class);
        var wakeup = new TaskQueuedWakeup(settings(WakeupMode.REDIS_PUBSUB), workers(worker), redis(factory));
        try {
            wakeup.receive("queued");

            verify(worker).wake();
            verifyNoInteractions(factory);
        } finally {
            wakeup.stop();
        }
    }

    @Test
    void pollingModeNeverSubscribesToRedis() throws Exception {
        var worker = mock(TaskWorker.class);
        var factory = mock(RedisConnectionFactory.class);
        var wakeup = new TaskQueuedWakeup(settings(WakeupMode.POLLING), workers(worker), redis(factory));
        try {
            wakeup.queued(new TaskQueued(UUID.randomUUID()));

            verify(worker).wake();
            verifyNoInteractions(factory);
        } finally {
            wakeup.stop();
        }
    }
}
