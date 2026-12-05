package io.rcagent.agent;

import io.rcagent.agent.store.AgentEventMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.*;

class AgentEventStreamsTest {
    @Test
    void fullPagesCatchUpImmediatelyAndWakeDuringFinalQueryIsNotLost() throws Exception {
        var mapper = mock(AgentEventMapper.class);
        UUID task = UUID.randomUUID();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var inFlight = new java.util.concurrent.atomic.AtomicInteger();
        var maximum = new java.util.concurrent.atomic.AtomicInteger();
        when(mapper.events(eq(task), anyLong(), anyLong()))
                .thenAnswer(
                        invocation -> {
                            maximum.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                            try {
                                long cursor = invocation.getArgument(2);
                                if (cursor < 200)
                                    return java.util.stream.LongStream.rangeClosed(
                                                    cursor + 1, cursor + 100)
                                            .mapToObj(
                                                    id ->
                                                            new AgentEventMapper.Event(
                                                                    id,
                                                                    UUID.randomUUID(),
                                                                    "TOOL_STARTED",
                                                                    "query",
                                                                    java.time.Instant.EPOCH,null,0L))
                                            .toList();
                                if (entered.getCount() > 0) {
                                    entered.countDown();
                                    assertThat(
                                                    release.await(
                                                            3,
                                                            java.util.concurrent.TimeUnit.SECONDS))
                                            .isTrue();
                                }
                                return List.of();
                            } finally {
                                inFlight.decrementAndGet();
                            }
                        });
        var streams = new AgentEventStreams(mapper);
        try {
            streams.open(task, 0);
            assertThat(entered.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 100; i++) streams.wake(task);
            release.countDown();
            verify(mapper, timeout(3000).atLeast(2)).events(task, 0L, 200L);
            assertThat(maximum).hasValue(1);
            verify(mapper).events(task, 0L, 100L);
        } finally {
            release.countDown();
            streams.stop();
        }
    }

    @Test
    void pollingFallbackWorksWithoutNotificationsAndSlowTasksDoNotBlockOtherSubscriptions()
            throws Exception {
        var mapper = mock(AgentEventMapper.class);
        UUID slow = UUID.randomUUID(), fast = UUID.randomUUID();
        var release = new java.util.concurrent.CountDownLatch(1);
        when(mapper.events(eq(slow), anyLong(), anyLong()))
                .thenAnswer(
                        invocation -> {
                            release.await(15, java.util.concurrent.TimeUnit.SECONDS);
                            return List.of();
                        });
        when(mapper.events(eq(fast), anyLong(), anyLong())).thenReturn(List.of());
        var streams = new AgentEventStreams(mapper);
        try {
            streams.open(slow, 0);
            streams.open(fast, 0);
            verify(mapper, timeout(2000)).events(fast, 0L, 0L);
            verify(mapper, timeout(12000).atLeast(2)).events(fast, 0L, 0L);
        } finally {
            release.countDown();
            streams.stop();
        }
    }

    @Test
    void subscriptionsAreBoundedAndReplayStartsAtRequestedCursor() {
        var mapper = mock(AgentEventMapper.class);
        UUID task = UUID.randomUUID();
        when(mapper.events(any(), anyLong(), anyLong())).thenReturn(List.of());
        var streams = new AgentEventStreams(mapper);
        try {
            streams.open(task, 42);
            verify(mapper, timeout(2000)).events(task, 0L, 42L);
            for (int i = 1; i < 16; i++) streams.open(task, 42);
            assertThatThrownBy(() -> streams.open(task, 42))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code")
                    .isEqualTo("EVENT_STREAM_BUSY");
        } finally {
            streams.stop();
        }
        assertThatThrownBy(() -> streams.open(task, 42))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo("EVENT_STREAM_UNAVAILABLE");
    }
}
