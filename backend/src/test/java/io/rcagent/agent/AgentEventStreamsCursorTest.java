package io.rcagent.agent;

import io.rcagent.agent.store.AgentEventMapper;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

/** The push loop must advance by the (xid, id) of the last event it sent, never by id alone. */
class AgentEventStreamsCursorTest {
    @Test
    void streamPagesWithXidIdCursorOfTheLastSentEvent() {
        var mapper = mock(AgentEventMapper.class);
        UUID task = UUID.randomUUID();
        var page = java.util.stream.LongStream.rangeClosed(1, 100)
                .mapToObj(id -> new AgentEventMapper.Event(id, UUID.randomUUID(), "TOOL_STARTED", "query", java.time.Instant.EPOCH, null, 500L + id))
                .toList();
        when(mapper.events(task, 0L, 0L)).thenReturn(page);
        when(mapper.events(eq(task), eq(600L), eq(100L))).thenReturn(List.of());
        var streams = new AgentEventStreams(mapper);
        try {
            streams.open(task, 0);
            verify(mapper, timeout(3000)).events(task, 600L, 100L);
        } finally {
            streams.stop();
        }
    }
}
