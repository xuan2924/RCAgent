package io.rcagent.agent;

/** Explicit deterministic authorization substitute; never available on the production classpath. */
final class TestAuthorization {
    static final ToolAuthorization ALLOW = (task, run, call, active) -> active.run();

    private TestAuthorization() {}
}
