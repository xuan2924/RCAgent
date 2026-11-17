package io.rcagent.workspace;

import static org.assertj.core.api.Assertions.*;

import com.github.dockerjava.api.model.*;

import io.rcagent.common.BusinessException;

import org.junit.jupiter.api.Test;

import java.util.*;

/** SDK request-contract checks only; no Docker daemon or container is used. */
class WorkspaceBoundaryTest {
    @Test
    void pathsNeverBecomeHostPathsAndMaterialsRemainReadOnly() {
        assertThat(new WorkspacePath("artifacts/analysis.py").file().writable().value())
                .isEqualTo("artifacts/analysis.py");
        assertThat(new WorkspacePath("materials/app.log").file().value())
                .isEqualTo("materials/app.log");
        for (String path :
                List.of(
                        "/etc/passwd",
                        "C:/Windows/x",
                        "artifacts/../materials/x",
                        "artifacts//x",
                        "artifacts/./x",
                        "artifacts\\x",
                        "other-task/x",
                        "artifacts/%2e%2e/x",
                        "artifacts/x\0"))
            assertThatThrownBy(() -> new WorkspacePath(path)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new WorkspacePath("materials/app.log").writable())
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> new WorkspacePath("artifacts").file())
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void operationPayloadCannotTurnReadsIntoWritesOrChangeExecutorCapabilities() {
        var read =
                new WorkspaceOperation(
                        WorkspaceOperation.Kind.READ,
                        new WorkspacePath("materials/app.log"),
                        null,
                        10);
        assertThat(read.readOnly()).isTrue();
        assertThat(read.helperRequest())
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("operation", "READ", "path", "materials/app.log"));
        var shell =
                new WorkspaceOperation(
                        WorkspaceOperation.Kind.SHELL,
                        new WorkspacePath("artifacts"),
                        "python3 analysis.py",
                        5);
        assertThat(shell.readOnly()).isFalse();
        assertThat(shell.helperRequest())
                .containsEntry("cwd", "artifacts")
                .doesNotContainKeys("network", "image", "host", "privileged");
        assertThatThrownBy(
                        () ->
                                new WorkspaceOperation(
                                        WorkspaceOperation.Kind.WRITE,
                                        new WorkspacePath("materials/config"),
                                        "change",
                                        5))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                new WorkspaceOperation(
                                        WorkspaceOperation.Kind.READ,
                                        new WorkspacePath("materials/log"),
                                        "unexpected",
                                        5))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                new WorkspaceOperation(
                                        WorkspaceOperation.Kind.SHELL,
                                        new WorkspacePath("artifacts"),
                                        " ",
                                        5))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void dockerRequestHasFiniteResourcesAndNoNetworkOrHostMounts() {
        var spec = new WorkspaceContainerSpec(UUID.randomUUID(), UUID.randomUUID());
        var host = spec.offlineJob();
        assertThat(host.getNetworkMode()).isEqualTo("none");
        assertThat(host.getReadonlyRootfs()).isTrue();
        assertThat(host.getPrivileged()).isFalse();
        assertThat(host.getMemory()).isEqualTo(256L * 1024 * 1024);
        assertThat(host.getMemorySwap()).isEqualTo(host.getMemory());
        assertThat(host.getNanoCPUs()).isEqualTo(500_000_000L);
        assertThat(host.getPidsLimit()).isEqualTo(64L);
        assertThat(host.getSecurityOpts()).contains("no-new-privileges");
        assertThat(host.getCapDrop()).containsExactly(Capability.ALL);
        assertThat(host.getCapAdd())
                .containsExactlyInAnyOrder(
                        Capability.KILL, Capability.SETUID, Capability.SETGID, Capability.SETPCAP);
        assertThat(host.getBinds()).hasSize(2);
        assertThat(host.getBinds()[0].getPath()).isEqualTo(spec.materialsVolume());
        assertThat(host.getBinds()[0].getAccessMode()).isEqualTo(AccessMode.ro);
        assertThat(host.getBinds()[1].getPath()).isEqualTo(spec.artifactsVolume());
        assertThat(spec.volumeOptions(false).get("o"))
                .contains("size=64m", "uid=65532", "nosuid", "nodev");
        assertThat(host.getLogConfig().getType()).isEqualTo(LogConfig.LoggingType.NONE);
    }

    @Test
    void commandUsesFixedPrivilegeDroppingSupervisorAndBoundedDeadline() {
        var spec = new WorkspaceContainerSpec(UUID.randomUUID(), UUID.randomUUID());
        var command = spec.command("{\"operation\":\"READ\",\"path\":\"materials/app.log\"}", 10);
        assertThat(command).startsWith("timeout", "--signal=KILL", "10s", "setpriv");
        assertThat(command)
                .contains(
                        "--bounding-set=-all",
                        "--no-new-privs",
                        "--reuid=65532",
                        "--clear-groups",
                        "-I",
                        "/opt/rcagent/files.py");
        assertThatThrownBy(() -> spec.command("{}", 31)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> spec.command("x".repeat(100000), 10))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void observedContainerCannotUseBridgeNetworkOrAnotherOperationsIdentity() {
        UUID operation = UUID.randomUUID();
        var spec = new WorkspaceContainerSpec(UUID.randomUUID(), UUID.randomUUID());
        var actual =
                org.mockito.Mockito.mock(
                        com.github.dockerjava.api.command.InspectContainerResponse.class,
                        org.mockito.Mockito.RETURNS_DEEP_STUBS);
        org.mockito.Mockito.when(actual.getId()).thenReturn("id");
        var labels = new HashMap<>(spec.labels());
        labels.put("io.rcagent.operation", operation.toString());
        org.mockito.Mockito.when(actual.getConfig().getLabels()).thenReturn(labels);
        org.mockito.Mockito.when(actual.getHostConfig())
                .thenReturn(spec.offlineJob().withNetworkMode("bridge"));
        assertThatThrownBy(() -> spec.requireContainer(actual, "id", operation))
                .extracting("code")
                .isEqualTo("WORKSPACE_CONTAINER_POLICY_MISMATCH");
        org.mockito.Mockito.when(actual.getHostConfig()).thenReturn(spec.offlineJob());
        assertThatCode(() -> spec.requireContainer(actual, "id", operation))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> spec.requireContainer(actual, "id", UUID.randomUUID()))
                .extracting("code")
                .isEqualTo("WORKSPACE_OWNER_MISMATCH");
    }

    @Test
    void unknownOrOtherRunOwnershipFailsClosed() {
        UUID task = UUID.randomUUID();
        var one = new WorkspaceContainerSpec(task, UUID.randomUUID());
        var other = new WorkspaceContainerSpec(task, UUID.randomUUID());
        assertThat(one.artifactsVolume()).isNotEqualTo(other.artifactsVolume());
        assertThatThrownBy(() -> one.requireOwnership(null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> one.requireOwnership(other.labels()))
                .isInstanceOf(BusinessException.class);
        assertThatCode(() -> one.requireOwnership(one.labels())).doesNotThrowAnyException();
    }
}
