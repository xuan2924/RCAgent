package io.rcagent.agent;

import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import java.util.UUID;

/** A node already woke its local streams after commit, so it must ignore its own Redis broadcast. */
class TaskEventNotificationsNodeTest {
    @Test
    void ownBroadcastIsIgnoredAndOtherNodesWakeLocalStreamsOnce() throws Exception {
        var streams = mock(AgentEventStreams.class);
        var notifications = new TaskEventNotifications(new StaticListableBeanFactory().getBeanProvider(RedisConnectionFactory.class), streams, "node-a");
        try {
            UUID task = UUID.randomUUID();
            notifications.receive("node-a:" + task);
            verifyNoInteractions(streams);
            notifications.receive("node-b:" + task);
            verify(streams, times(1)).wake(task);
            notifications.receive("garbage");
            verify(streams, times(1)).wake(any());
        } finally {
            notifications.stop();
        }
    }

    @Test
    void cancelPayloadInterruptsTheLocalExecutorOnTheOwningNode() throws Exception {
        var streams = mock(AgentEventStreams.class);
        var execution = mock(io.rcagent.task.TaskExecution.class);
        var notifications =
                new TaskEventNotifications(
                        new StaticListableBeanFactory().getBeanProvider(RedisConnectionFactory.class),
                        streams,
                        "node-a",
                        execution);
        try {
            UUID task = UUID.randomUUID();
            notifications.receive("node-a:cancel:" + task);
            verifyNoInteractions(streams, execution);
            notifications.receive("node-b:cancel:" + task);
            verify(execution).interruptTask(task);
            verify(streams).wake(task);
        } finally {
            notifications.stop();
        }
    }
}
