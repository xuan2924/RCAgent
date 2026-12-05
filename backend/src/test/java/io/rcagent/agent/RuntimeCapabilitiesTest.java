package io.rcagent.agent;

import io.rcagent.agent.tools.DiagnosticTools;
import io.rcagent.agent.tools.ToolAuthorization;
import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Public construction contract: no runtime may silently select an authorization policy. */
class RuntimeCapabilitiesTest {
    @Test
    void runWritesAndBatchStorageRequireExplicitImplementations() throws Exception {
        assertThat(
                        AgentJournal.class
                                .getMethod(
                                        "evidence",
                                        java.util.UUID.class,
                                        java.util.UUID.class,
                                        DiagnosticTools.Result.class,
                                        java.util.UUID.class)
                                .isDefault())
                .isFalse();
        assertThat(AgentJournal.class.getMethods())
                .extracting(java.lang.reflect.Method::getName)
                .doesNotContain("resume");
        assertThat(
                        io.rcagent.telemetry.metrics.MetricStore.class
                                .getMethod("queryBatch", java.util.List.class)
                                .isDefault())
                .isFalse();
    }

    @Test
    void diagnosticRuntimeRequiresExplicitAuthorization() {
        assertThat(DiagnosticRuntime.class.getConstructors())
                .allSatisfy(
                        constructor ->
                                assertThat(constructor.getParameterTypes())
                                        .contains(ToolAuthorization.class));
    }
}
