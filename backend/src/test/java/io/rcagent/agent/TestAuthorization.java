package io.rcagent.agent;

import io.rcagent.agent.tools.ToolAuthorization;
/** Explicit deterministic authorization substitute; never available on the production classpath. */
final class TestAuthorization {
    static final ToolAuthorization ALLOW = (task, run, call, active) -> active.run();

    private TestAuthorization() {}
}
