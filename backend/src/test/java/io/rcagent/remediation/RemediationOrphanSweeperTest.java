package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;

/** Each sweep branch is bounded, independently retried and never blocks the other. */
class RemediationOrphanSweeperTest {
    final RemediationRequestStore store = mock(RemediationRequestStore.class);
    final RemediationSweepProperties properties =
            new RemediationSweepProperties(30000, 60, 100);
    final RemediationOrphanSweeper sweeper = new RemediationOrphanSweeper(store, properties);

    @Test
    void advancesExpiredApprovalsAndStaleConsumedRequests() {
        when(store.expireOverdue(100)).thenReturn(2);
        when(store.reconcileStaleConsumed(60, 100)).thenReturn(1);

        assertThat(sweeper.sweep()).isEqualTo(3);

        verify(store).expireOverdue(100);
        verify(store).reconcileStaleConsumed(60, 100);
    }

    @Test
    void oneFailingBranchDoesNotSkipTheOther() {
        when(store.expireOverdue(100)).thenThrow(new IllegalStateException("database"));
        when(store.reconcileStaleConsumed(60, 100)).thenReturn(1);

        assertThat(sweeper.sweep()).isOne();

        verify(store).reconcileStaleConsumed(60, 100);
    }
}
