package io.rcagent.task;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class OutboxPublisherTest {
    @Test
    void brokerFailureLeavesNotificationAvailableForRetry() {
        var store = new FakeOutbox();
        var publisher =
                new OutboxPublisher(
                        store,
                        id -> {
                            throw new IllegalStateException("unavailable");
                        });
        publisher.publish();
        assertThat(store.sent).isEmpty();
        assertThat(store.retried).containsExactly(store.entry.id());
    }

    @Test
    void deletionOnlyFollowsBrokerAcknowledgement() {
        var store = new FakeOutbox();
        var delivered = new ArrayList<UUID>();
        var publisher =
                new OutboxPublisher(
                        store,
                        id -> {
                            assertThat(store.sent).isEmpty();
                            delivered.add(id);
                        });
        publisher.publish();
        assertThat(delivered).containsExactly(store.entry.taskId());
        assertThat(store.sent).containsExactly(store.entry.id());
        assertThat(store.retried).isEmpty();
    }

    static class FakeOutbox implements OutboxStore {
        OutboxEntry entry = new OutboxEntry(UUID.randomUUID(), UUID.randomUUID());
        List<UUID> sent = new ArrayList<>(), retried = new ArrayList<>();

        public List<OutboxEntry> claim(UUID token) {
            return List.of(entry);
        }

        public void sent(List<UUID> ids, UUID token) {
            sent.addAll(ids);
        }

        public void retry(List<UUID> ids, UUID token) {
            retried.addAll(ids);
        }
    }
}
