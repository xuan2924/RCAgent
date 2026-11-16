package io.rcagent.agent;

import io.rcagent.common.BusinessException;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentEventStreamsTest {
    @Test void subscriptionsAreBoundedAndReplayStartsAtRequestedCursor() {
        var mapper = mock(AgentMapper.class);
        UUID task = UUID.randomUUID();
        when(mapper.events(any(), anyLong())).thenReturn(List.of());
        var streams = new AgentEventStreams(mapper);
        try {
            streams.open(task, 42);
            verify(mapper, timeout(2000)).events(task, 42);
            for (int i = 1; i < 16; i++) streams.open(task, 42);
            assertThatThrownBy(() -> streams.open(task, 42)).isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo("EVENT_STREAM_BUSY");
        } finally { streams.stop(); }
        assertThatThrownBy(() -> streams.open(task, 42)).isInstanceOf(BusinessException.class)
            .extracting("code").isEqualTo("EVENT_STREAM_UNAVAILABLE");
    }
}
