package io.rcagent.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

/** Real disposable Redis shared by two nodes: a broadcast wakes the other node, and the sender ignores its own echo. */
class TaskEventNotificationsRedisIT {
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7.4.2-alpine").withExposedPorts(6379);

    @BeforeAll static void start() { redis.start(); }
    @AfterAll static void stop() { redis.stop(); }

    static LettuceConnectionFactory factory() {
        var factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(redis.getHost(), redis.getMappedPort(6379)));
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }

    static TaskEventNotifications node(
            RedisConnectionFactory factory,
            AgentEventStreams streams,
            String nodeId,
            io.rcagent.task.TaskExecution execution) {
        var beans = new StaticListableBeanFactory();
        beans.addBean("redis", factory);
        var notifications = new TaskEventNotifications(beans.getBeanProvider(RedisConnectionFactory.class), streams, nodeId, execution);
        notifications.start();
        return notifications;
    }

    @Test
    void broadcastWakesOtherNodeAndSenderIgnoresItsOwnEcho() throws Exception {
        var factoryA = factory();
        var factoryB = factory();
        var probeFactory = factory();
        var streamsA = mock(AgentEventStreams.class);
        var streamsB = mock(AgentEventStreams.class);
        var a = node(factoryA, streamsA, "node-a", mock(io.rcagent.task.TaskExecution.class));
        var b = node(factoryB, streamsB, "node-b", mock(io.rcagent.task.TaskExecution.class));
        try {
            // Both listeners subscribe asynchronously; wait until Redis reports two receivers.
            var probe = new StringRedisTemplate(probeFactory);
            long deadline = System.nanoTime() + 10_000_000_000L;
            Long receivers;
            while ((receivers = probe.convertAndSend(TaskEventNotifications.CHANNEL, "probe")) == null || receivers < 2) {
                assertThat(System.nanoTime()).as("both nodes subscribed").isLessThan(deadline);
                Thread.sleep(50);
            }

            UUID fromA = UUID.randomUUID();
            a.committed(new TaskEventCreated(fromA));
            verify(streamsB, timeout(5000)).wake(fromA);

            // A's broadcast reached Redis before B's, and A handles its subscription messages in order
            // on one thread, so once A sees fromB, any echo of fromA has already been handled.
            UUID fromB = UUID.randomUUID();
            b.committed(new TaskEventCreated(fromB));
            verify(streamsA, timeout(5000)).wake(fromB);

            verify(streamsA, times(1)).wake(fromA); // local after-commit wake only, echo ignored
            verify(streamsB, times(1)).wake(fromB);
            verify(streamsB, times(1)).wake(fromA);
            verify(streamsA, times(1)).wake(fromB);
        } finally {
            a.stop();
            b.stop();
            factoryA.destroy();
            factoryB.destroy();
            probeFactory.destroy();
        }
    }

    @Test
    void cancelBroadcastImmediatelyInterruptsRunningExecutorOnAnotherNode() throws Exception {
        var factoryA = factory();
        var factoryB = factory();
        var probeFactory = factory();
        var streamsA = mock(AgentEventStreams.class);
        var streamsB = mock(AgentEventStreams.class);
        var started = new java.util.concurrent.CountDownLatch(1);
        var interrupted = new java.util.concurrent.CountDownLatch(1);
        var executionB =
                new io.rcagent.task.TaskExecution(
                        mock(io.rcagent.task.ExecutionStore.class),
                        (task, run) -> {
                            started.countDown();
                            try {
                                Thread.sleep(30_000);
                            } catch (InterruptedException e) {
                                interrupted.countDown();
                                Thread.currentThread().interrupt();
                            }
                        });
        var a = node(factoryA, streamsA, "node-a", mock(io.rcagent.task.TaskExecution.class));
        var b = node(factoryB, streamsB, "node-b", executionB);
        try {
            var probe = new StringRedisTemplate(probeFactory);
            long deadline = System.nanoTime() + 10_000_000_000L;
            Long receivers;
            while ((receivers = probe.convertAndSend(TaskEventNotifications.CHANNEL, "probe")) == null || receivers < 2) {
                assertThat(System.nanoTime()).as("both nodes subscribed").isLessThan(deadline);
                Thread.sleep(50);
            }
            UUID task = UUID.randomUUID(), run = UUID.randomUUID();
            Thread worker = Thread.ofVirtual().start(() -> executionB.executeClaimed(task, run));
            assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

            a.cancelled(new io.rcagent.task.TaskCancelled(task));

            assertThat(interrupted.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    .as("remote cancel interrupts the executing thread, not the next DB poll")
                    .isTrue();
            worker.join(5000);
            assertThat(worker.isAlive()).isFalse();
            verify(streamsB, timeout(5000)).wake(task);
        } finally {
            a.stop();
            b.stop();
            factoryA.destroy();
            factoryB.destroy();
            probeFactory.destroy();
        }
    }
}
