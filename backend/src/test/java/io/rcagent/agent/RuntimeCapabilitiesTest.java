package io.rcagent.agent;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Public construction contract: no runtime may silently select an authorization policy. */
class RuntimeCapabilitiesTest {
    @Test
    void checkpointRecoveryAndBatchStorageRequireExplicitImplementations() throws Exception {
        assertThat(
                        AgentJournal.class
                                .getMethod(
                                        "evidence",
                                        java.util.UUID.class,
                                        java.util.UUID.class,
                                        DiagnosticTools.Result.class,
                                        boolean.class)
                                .isDefault())
                .isFalse();
        assertThat(
                        AgentJournal.class
                                .getMethod("resume", java.util.UUID.class, java.util.UUID.class)
                                .isDefault())
                .isFalse();
        assertThat(
                        io.rcagent.telemetry.MetricStore.class
                                .getMethod("queryBatch", java.util.List.class)
                                .isDefault())
                .isFalse();
    }

    @Test
    void everyRuntimeAndDelegationConstructorRequiresExplicitAuthorization() {
        for (Class<?> type : new Class<?>[] {DiagnosticRuntime.class, RoleDelegations.class})
            assertThat(type.getConstructors())
                    .allSatisfy(
                            constructor ->
                                    assertThat(constructor.getParameterTypes())
                                            .contains(ToolAuthorization.class));
    }
}
