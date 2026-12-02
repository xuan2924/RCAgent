package io.rcagent.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RemediationStateTest {
    @Test
    void wireNamesRoundTripAndUnknownValuesStayUnknown() {
        for (var state : RemediationState.values())
            assertThat(RemediationState.fromWire(state.wire())).isEqualTo(state);
        assertThat(RemediationState.fromWire(null)).isNull();
        assertThat(RemediationState.fromWire("FUTURE_STATE")).isNull();
    }

    @Test
    void decisionsAndDispatchResultsHaveOneClassification() {
        assertThat(RemediationState.decided("APPROVE")).isEqualTo(RemediationState.APPROVED);
        assertThat(RemediationState.decided("REJECT")).isEqualTo(RemediationState.REJECTED);
        assertThat(RemediationState.DISPATCHED.dispatchResult()).isTrue();
        assertThat(RemediationState.FAILED.dispatchResult()).isTrue();
        assertThat(RemediationState.UNCERTAIN.dispatchResult()).isTrue();
        assertThat(RemediationState.CONSUMED.dispatchResult()).isFalse();
    }

    @Test
    void terminalStatesAreRejectedExpiredAndEveryDispatchResult() {
        for (var state : RemediationState.values())
            assertThat(state.terminal())
                    .as(state.wire())
                    .isEqualTo(
                            state == RemediationState.REJECTED
                                    || state == RemediationState.EXPIRED
                                    || state.dispatchResult());
    }
}
