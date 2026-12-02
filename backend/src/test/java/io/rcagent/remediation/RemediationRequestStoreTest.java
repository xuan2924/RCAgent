package io.rcagent.remediation;

import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

import java.util.UUID;

class RemediationRequestStoreTest {
    @Test
    void decisionsAreTranslationFromIntentToPersistedState() {
        var mapper = mock(RemediationRequestMapper.class);
        var store = new RemediationRequestStore(mapper, io.rcagent.outbox.OutboundEventRecorder.noop());
        var task = UUID.randomUUID();
        var id = UUID.randomUUID();
        var fingerprint = "a".repeat(64);

        store.decide(task, id, "APPROVE", "approver", fingerprint);
        verify(mapper).decide(task, id, "APPROVED", "approver", fingerprint);

        store.decide(task, id, "REJECT", "approver", fingerprint);
        verify(mapper).decide(task, id, "REJECTED", "approver", fingerprint);
    }
}
