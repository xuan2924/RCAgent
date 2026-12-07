package io.rcagent.agent;

import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.*;
import org.springframework.transaction.*;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.*;

import java.util.UUID;

class TaskEventNotificationsTest {
    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean
        AgentEventStreams streams() {
            return mock(AgentEventStreams.class);
        }

        @Bean
        io.rcagent.task.TaskExecution taskExecution() {
            return mock(io.rcagent.task.TaskExecution.class);
        }

        @Bean
        TaskEventNotifications notifications(
                org.springframework.beans.factory.ObjectProvider<
                                org.springframework.data.redis.connection.RedisConnectionFactory>
                        redis,
                AgentEventStreams streams,
                io.rcagent.task.TaskExecution execution) {
            return new TaskEventNotifications(redis, streams, execution);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new AbstractPlatformTransactionManager() {
                protected Object doGetTransaction() {
                    return new Object();
                }

                protected void doBegin(Object transaction, TransactionDefinition definition) {}

                protected void doCommit(DefaultTransactionStatus status) {}

                protected void doRollback(DefaultTransactionStatus status) {}
            };
        }
    }

    @Test
    void redisPublishFailureCannotFailCommittedWriteOrLocalWakeup() throws Exception {
        var factory = mock(org.springframework.data.redis.connection.RedisConnectionFactory.class);
        when(factory.getConnection())
                .thenThrow(
                        new org.springframework.data.redis.RedisConnectionFailureException(
                                "offline"));
        var beans = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        beans.addBean("redis", factory);
        var streams = mock(AgentEventStreams.class);
        var notifications =
                new TaskEventNotifications(
                        beans.getBeanProvider(
                                org.springframework.data.redis.connection.RedisConnectionFactory
                                        .class),
                        streams);
        try {
            UUID task = UUID.randomUUID();
            notifications.committed(new TaskEventCreated(task));
            verify(streams).wake(task);
            verify(factory, timeout(2000)).getConnection();
        } finally {
            notifications.stop();
        }
    }

    @Test
    void blockedOutboundPublishingDoesNotDelayInboundCancellation() throws Exception {
        var execution = mock(io.rcagent.task.TaskExecution.class);
        var streams = mock(AgentEventStreams.class);
        var factory = mock(org.springframework.data.redis.connection.RedisConnectionFactory.class);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(factory.getConnection())
                .thenAnswer(
                        invocation -> {
                            entered.countDown();
                            release.await(10, java.util.concurrent.TimeUnit.SECONDS);
                            throw new org.springframework.data.redis.RedisConnectionFailureException("blocked");
                        });
        var beans = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        beans.addBean("redis", factory);
        var notifications =
                new TaskEventNotifications(
                        beans.getBeanProvider(
                                org.springframework.data.redis.connection.RedisConnectionFactory.class),
                        streams,
                        "node-a",
                        execution);
        try {
            notifications.committed(new TaskEventCreated(UUID.randomUUID()));
            org.assertj.core.api.Assertions.assertThat(
                            entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
                    .as("outbound publisher is stuck in Redis")
                    .isTrue();

            UUID task = UUID.randomUUID();
            notifications.dispatch("node-b:cancel:" + task);

            verify(execution, timeout(2000)).interruptTask(task);
            verify(streams).wake(task);
        } finally {
            release.countDown();
            notifications.stop();
        }
    }

    @Test
    void rollbackNeverNotifiesAndCommitWorksWithoutRedis() {
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var streams = context.getBean(AgentEventStreams.class);
            var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            UUID task = UUID.randomUUID();
            tx.executeWithoutResult(
                    status -> {
                        context.publishEvent(new TaskEventCreated(task));
                        verifyNoInteractions(streams);
                        status.setRollbackOnly();
                    });
            verifyNoInteractions(streams);
            tx.executeWithoutResult(
                    status -> {
                        context.publishEvent(new TaskEventCreated(task));
                        verifyNoInteractions(streams);
                    });
            verify(streams).wake(task);
        }
    }
}
