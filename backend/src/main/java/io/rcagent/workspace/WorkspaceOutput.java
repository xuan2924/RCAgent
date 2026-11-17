package io.rcagent.workspace;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Shared stdout/stderr byte budget. An executor must terminate the job when overflowed(). */
final class WorkspaceOutput {
    private final int limit;
    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    private boolean overflow;

    WorkspaceOutput(int limit) {
        if (limit < 1 || limit > WorkspaceContainerSpec.OUTPUT_BYTES)
            throw new IllegalArgumentException("Invalid workspace output budget");
        this.limit = limit;
    }

    synchronized void append(boolean error, byte[] payload) {
        Objects.requireNonNull(payload);
        int remaining = limit - stdout.size() - stderr.size();
        int accepted = Math.min(remaining, payload.length);
        (error ? stderr : stdout).write(payload, 0, accepted);
        overflow |= accepted < payload.length;
    }

    synchronized boolean overflowed() {
        return overflow;
    }

    /** Internal raw output only: callers must redact before any persistence or publication. */
    synchronized Snapshot snapshot() {
        return new Snapshot(
                stdout.toString(StandardCharsets.UTF_8),
                stderr.toString(StandardCharsets.UTF_8),
                stdout.size() + stderr.size(),
                overflow);
    }

    // Invalid/incomplete UTF-8 is replaced, not silently discarded. Truncation is always explicit.
    record Snapshot(String stdout, String stderr, int capturedBytes, boolean truncated) {}
}
