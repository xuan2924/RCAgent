package io.rcagent.agent;

import io.rcagent.agent.store.AgentEventMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.LongStream;

class AgentEventStreamsTest {
    static AgentEventMapper.Event event(long id, long xid) {
        return new AgentEventMapper.Event(id, UUID.randomUUID(), "TOOL_STARTED", "query", Instant.EPOCH, null, xid);
    }

    /** Counts sends without needing a servlet container. */
    static class RecordingEmitter extends SseEmitter {
        final AtomicInteger sent = new AtomicInteger();
        final CountDownLatch first = new CountDownLatch(1);

        RecordingEmitter() {
            super(60_000L);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            sent.incrementAndGet();
            first.countDown();
        }
    }

    static class BlockingEmitter extends RecordingEmitter {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            super.send(builder);
        }
    }

    @Test
    void fullPagesCatchUpImmediatelyAndWakeDuringFinalQueryIsNotLost() throws Exception {
        var mapper = mock(AgentEventMapper.class);
        UUID task = UUID.randomUUID();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var inFlight = new AtomicInteger();
        var maximum = new AtomicInteger();
        when(mapper.events(eq(task), anyLong(), anyLong()))
                .thenAnswer(
                        invocation -> {
                            maximum.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                            try {
                                long cursor = invocation.getArgument(2);
                                if (cursor < 200)
                                    return LongStream.rangeClosed(cursor + 1, cursor + 100)
                                            .mapToObj(id -> event(id, 0L))
                                            .toList();
                                if (entered.getCount() > 0) {
                                    entered.countDown();
                                    assertThat(release.await(3, TimeUnit.SECONDS)).isTrue();
                                }
                                return List.of();
                            } finally {
                                inFlight.decrementAndGet();
                            }
                        });
        var streams = new AgentEventStreams(mapper);
        try {
            streams.open(task, 0);
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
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
    void fiftyObserversOnOneTaskShareExactlyOneCursorPull() throws Exception {
        var mapper = mock(AgentEventMapper.class);
        UUID task = UUID.randomUUID();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        when(mapper.events(eq(task), eq(0L), eq(0L)))
                .thenAnswer(
                        invocation -> {
                            calls.incrementAndGet();
                            if (entered.getCount() > 0) {
                                entered.countDown();
                                assertThat(release.await(3, TimeUnit.SECONDS)).isTrue();
                            }
                            return List.of();
                        });
        var streams = new AgentEventStreams(mapper);
        try {
            var emitters = new ArrayList<SseEmitter>();
            for (int i = 0; i < 50; i++) emitters.add(streams.open(task, 0));
            assertThat(emitters).hasSize(50);
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(calls).as("one shared cursor, not one query per viewer").hasValue(1);
            release.countDown();
        } finally {
            release.countDown();
            streams.stop();
        }
    }

    @Test
    void aSlowConnectionDoesNotBlockOtherObserversOnTheSameTask() throws Exception {
        var mapper = mock(AgentEventMapper.class);
        UUID task = UUID.randomUUID();
        var slow = new BlockingEmitter();
        var fast = new RecordingEmitter();
        var emitters = List.of(slow, fast).iterator();
        when(mapper.events(eq(task), eq(0L), eq(0L))).thenReturn(List.of(event(1, 0L)));
        var streams = new AgentEventStreams(mapper, 256, 1024, emitters::next);
        try {
            streams.open(task, 0);
            assertThat(slow.entered.await(2, TimeUnit.SECONDS)).isTrue();
            streams.open(task, 0);
            assertThat(fast.first.await(2, TimeUnit.SECONDS))
                    .as("the shared pull loop and the healthy viewer never wait for the blocked send")
                    .isTrue();
            assertThat(slow.sent).hasValue(0);
        } finally {
            slow.release.countDown();
            streams.stop();
        }
    }

    @Test
    void subscriptionsAreBoundedPerTaskAndReplayStartsAtTheRequestedCursor() {
        var mapper = mock(AgentEventMapper.class);
        UUID task = UUID.randomUUID();
        when(mapper.events(any(), anyLong(), anyLong())).thenReturn(List.of());
        var streams = new AgentEventStreams(mapper, 2, 10, () -> new SseEmitter(60_000L));
        try {
            streams.open(task, 42);
            verify(mapper, timeout(2000)).events(task, 0L, 42L);
            streams.open(task, 42);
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

    @Test
    void pollingFallbackWorksWithoutNotificationsAndSlowTasksDoNotBlockOtherSubscriptions()
            throws Exception {
        var mapper = mock(AgentEventMapper.class);
        UUID slow = UUID.randomUUID(), fast = UUID.randomUUID();
        var release = new CountDownLatch(1);
        when(mapper.events(eq(slow), anyLong(), anyLong()))
                .thenAnswer(
                        invocation -> {
                            release.await(15, TimeUnit.SECONDS);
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
}
