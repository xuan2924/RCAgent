package io.rcagent.workspace;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

class WorkspaceOutputTest {
    @Test
    void stdoutAndStderrShareOneByteBudget() {
        var output = new WorkspaceOutput(5);
        output.append(false, "abc".getBytes(StandardCharsets.UTF_8));
        output.append(true, "def".getBytes(StandardCharsets.UTF_8));
        assertThat(output.snapshot()).isEqualTo(new WorkspaceOutput.Snapshot("abc", "de", 5, true));
        assertThat(output.overflowed()).isTrue();
        output.append(false, new byte[100000]);
        assertThat(output.snapshot()).isEqualTo(new WorkspaceOutput.Snapshot("abc", "de", 5, true));
    }

    @Test
    void exactLimitIsNotTruncationUnlessMoreBytesArrive() {
        var output = new WorkspaceOutput(3);
        output.append(false, new byte[] {65, 66, 67});
        output.append(true, new byte[0]);
        assertThat(output.overflowed()).isFalse();
        output.append(true, new byte[] {68});
        assertThat(output.snapshot().capturedBytes()).isEqualTo(3);
        assertThat(output.overflowed()).isTrue();
    }

    @Test
    void splitUtf8FramesAreDecodedOnlyAfterCapture() {
        var output = new WorkspaceOutput(3);
        byte[] text = "中".getBytes(StandardCharsets.UTF_8);
        output.append(false, new byte[] {text[0]});
        output.append(false, new byte[] {text[1], text[2]});
        assertThat(output.snapshot().stdout()).isEqualTo("中");
        assertThat(output.snapshot().truncated()).isFalse();
    }

    @Test
    void partialUtf8AndMalformedBytesAreExplicitlyReplaced() {
        var output = new WorkspaceOutput(2);
        output.append(false, "中".getBytes(StandardCharsets.UTF_8));
        assertThat(output.snapshot().stdout()).isEqualTo("\uFFFD");
        assertThat(output.snapshot().truncated()).isTrue();
        assertThat(output.snapshot().capturedBytes()).isEqualTo(2);
    }

    @Test
    void callerCannotIncreaseTheHardBudget() {
        assertThatThrownBy(() -> new WorkspaceOutput(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkspaceOutput(8193))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
