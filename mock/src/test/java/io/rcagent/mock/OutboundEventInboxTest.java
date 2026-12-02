package io.rcagent.mock;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

class OutboundEventInboxTest {
    private final OutboundEventInbox inbox = new OutboundEventInbox();

    @Test
    void theSameEventIdIsAcknowledgedOnceAndReportedAsAReplay() {
        UUID eventId = UUID.randomUUID();
        var command =
                new OutboundEventInbox.EventCommand(
                        eventId, "REPORT_PUBLISHED", "DIAGNOSIS_TASK", "task", Map.of("taskId", "task"));

        var first = inbox.accept(command);
        var replay = inbox.accept(command);

        assertThat(first.eventId()).isEqualTo(eventId);
        assertThat(first.status()).isEqualTo("ACCEPTED");
        assertThat(first.replayed()).isFalse();
        assertThat(replay.replayed()).isTrue();
    }
}
