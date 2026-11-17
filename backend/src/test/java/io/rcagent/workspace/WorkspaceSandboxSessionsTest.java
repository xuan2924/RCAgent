package io.rcagent.workspace;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

class WorkspaceSandboxSessionsTest {
    final UUID task = UUID.randomUUID(), run = UUID.randomUUID();
    final WorkspaceContainerSpec spec = new WorkspaceContainerSpec(task, run);
    final WorkspaceStore store = mock(WorkspaceStore.class);
    final DockerClient docker = mock(DockerClient.class, RETURNS_DEEP_STUBS);

    WorkspaceSessionMapper.Session session() {
        return new WorkspaceSessionMapper.Session(
                run,
                task,
                "READY",
                "rcagent-holder-" + run,
                "anchor",
                spec.materialsVolume(),
                spec.artifactsVolume(),
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(620));
    }

    @Test
    @SuppressWarnings("unchecked")
    void allocatesNoCopyVolumesAndSeedsAsUnprivilegedUserBeforeReady() {
        when(store.reserve(task, run))
                .thenReturn(
                        new WorkspaceStore.Reserved(
                                session(),
                                true,
                                List.of(
                                        new WorkspaceSessionMapper.Material(
                                                "materials/config",
                                                "ZGF0YQ==",
                                                4,
                                                "admin",
                                                Instant.EPOCH))));
        for (boolean material : List.of(true, false)) {
            String name = material ? spec.materialsVolume() : spec.artifactsVolume();
            var volume = mock(com.github.dockerjava.api.command.InspectVolumeResponse.class);
            when(volume.getName()).thenReturn(name);
            when(volume.getLabels()).thenReturn(spec.labels());
            when(volume.getDriver()).thenReturn("local");
            when(volume.getOptions()).thenReturn(spec.volumeOptions(material));
            when(docker.inspectVolumeCmd(name).exec())
                    .thenThrow(new com.github.dockerjava.api.exception.NotFoundException("absent"))
                    .thenReturn(volume);
        }
        when(docker.inspectImageCmd("image").exec().getId()).thenReturn("sha256:trusted");
        var create = mock(com.github.dockerjava.api.command.CreateContainerCmd.class, RETURNS_SELF);
        when(docker.createContainerCmd("sha256:trusted")).thenReturn(create);
        var response = mock(com.github.dockerjava.api.command.CreateContainerResponse.class);
        when(response.getId()).thenReturn("anchor");
        when(create.exec()).thenReturn(response);
        var attach = mock(com.github.dockerjava.api.command.AttachContainerCmd.class, RETURNS_SELF);
        when(docker.attachContainerCmd("anchor")).thenReturn(attach);
        doAnswer(
                        call -> {
                            com.github.dockerjava.api.async.ResultCallback<
                                            com.github.dockerjava.api.model.Frame>
                                    callback = call.getArgument(0);
                            callback.onNext(
                                    new com.github.dockerjava.api.model.Frame(
                                            com.github.dockerjava.api.model.StreamType.STDOUT,
                                            "RCAGENT_WORKSPACE_READY"
                                                    .getBytes(
                                                            java.nio.charset.StandardCharsets
                                                                    .UTF_8)));
                            callback.onComplete();
                            return callback;
                        })
                .when(attach)
                .exec(any(com.github.dockerjava.api.async.ResultCallback.class));
        try (var sessions =
                new WorkspaceSandbox(() -> docker, store, "image", new ObjectMapper())) {
            sessions.ensure(task, run, () -> {});
        }
        verify(create).withUser("65532:65532");
        verify(create)
                .withHostConfig(
                        argThat(
                                host ->
                                        java.util.Arrays.stream(host.getBinds())
                                                .allMatch(
                                                        bind ->
                                                                Boolean.TRUE.equals(
                                                                        bind.getNoCopy()))));
        verify(store).anchor(run, "anchor");
        verify(store).state(run, "READY");
    }

    @Test
    void readySessionWithWrongOwnerFailsClosedWithoutAllocation() {
        when(store.reserve(task, run))
                .thenReturn(new WorkspaceStore.Reserved(session(), false, List.of()));
        when(docker.inspectContainerCmd("anchor").exec().getConfig().getLabels())
                .thenReturn(Map.of("io.rcagent.owner", "someone-else"));
        try (var sessions =
                new WorkspaceSandbox(() -> docker, store, "image", new ObjectMapper())) {
            assertThatThrownBy(() -> sessions.ensure(task, run, () -> {}))
                    .extracting("code")
                    .isEqualTo("WORKSPACE_SESSION_UNAVAILABLE");
        }
        verify(docker, never()).createVolumeCmd();
        verify(docker, never()).createContainerCmd(anyString());
        verify(store).state(run, "CLEANUP_PENDING");
    }

    @Test
    void cleanupDoesNotDeleteForeignContainerOrProceedToVolumes() {
        when(docker.inspectContainerCmd("anchor").exec().getConfig().getLabels())
                .thenReturn(Map.of());
        try (var sessions =
                new WorkspaceSandbox(() -> docker, store, "image", new ObjectMapper())) {
            assertThat(sessions.cleanup(session())).isFalse();
        }
        verify(docker, never()).removeContainerCmd(anyString());
        verify(docker, never()).removeVolumeCmd(anyString());
        verify(store, never()).state(run, "CLEANED");
    }

    @Test
    void discoveredHolderIdIsBoundBeforeRemovalSoVolumeFailureCanBeRetried() {
        var pending =
                new WorkspaceSessionMapper.Session(
                        run,
                        task,
                        "CLEANUP_PENDING",
                        "rcagent-holder-" + run,
                        null,
                        spec.materialsVolume(),
                        spec.artifactsVolume(),
                        Instant.EPOCH,
                        Instant.EPOCH);
        var actual =
                mock(
                        com.github.dockerjava.api.command.InspectContainerResponse.class,
                        RETURNS_DEEP_STUBS);
        var labels = new HashMap<>(spec.labels());
        labels.put("io.rcagent.role", "mount-holder");
        when(actual.getConfig().getLabels()).thenReturn(labels);
        when(actual.getId()).thenReturn("late-holder");
        when(actual.getName()).thenReturn("/" + pending.anchorName());
        when(docker.inspectContainerCmd(pending.anchorName()).exec()).thenReturn(actual);
        when(docker.inspectContainerCmd("late-holder").exec())
                .thenThrow(
                        new com.github.dockerjava.api.exception.NotFoundException(
                                "already removed"));
        for (boolean material : List.of(true, false)) {
            String name = material ? spec.materialsVolume() : spec.artifactsVolume();
            var volume = mock(com.github.dockerjava.api.command.InspectVolumeResponse.class);
            when(volume.getName()).thenReturn(name);
            when(volume.getLabels()).thenReturn(spec.labels());
            when(volume.getDriver()).thenReturn("local");
            when(volume.getOptions()).thenReturn(spec.volumeOptions(material));
            when(docker.inspectVolumeCmd(name).exec()).thenReturn(volume);
        }
        var remove = docker.removeVolumeCmd(spec.materialsVolume());
        doThrow(new com.github.dockerjava.api.exception.ConflictException("busy"))
                .doAnswer(call -> null)
                .when(remove)
                .exec();
        var persisted = new java.util.concurrent.atomic.AtomicReference<String>();
        doAnswer(
                        call -> {
                            persisted.set(call.getArgument(1));
                            return null;
                        })
                .when(store)
                .anchor(eq(run), anyString());
        try (var sessions =
                new WorkspaceSandbox(() -> docker, store, "image", new ObjectMapper())) {
            assertThat(sessions.cleanup(pending)).isFalse();
            assertThat(persisted.get()).isEqualTo("late-holder");
            var retry =
                    new WorkspaceSessionMapper.Session(
                            run,
                            task,
                            "CLEANUP_PENDING",
                            pending.anchorName(),
                            persisted.get(),
                            spec.materialsVolume(),
                            spec.artifactsVolume(),
                            Instant.EPOCH,
                            Instant.EPOCH);
            assertThat(sessions.cleanup(retry)).isTrue();
        }
        verify(store).state(run, "CLEANED");
    }

    @Test
    void inactiveTaskCannotEvenReserveASessionOrCreateClient() {
        try (var sessions =
                new WorkspaceSandbox(
                        () -> {
                            throw new AssertionError();
                        },
                        store,
                        "image",
                        new ObjectMapper())) {
            assertThatThrownBy(
                            () ->
                                    sessions.ensure(
                                            task,
                                            run,
                                            () -> {
                                                throw WorkspaceStore.sessionFailure();
                                            }))
                    .extracting("code")
                    .isEqualTo("WORKSPACE_SESSION_UNAVAILABLE");
        }
        verifyNoInteractions(store);
    }
}
