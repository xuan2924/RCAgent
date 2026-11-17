package io.rcagent.workspace;

import com.github.dockerjava.api.model.*;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.*;

/** Trusted creation policy. This does not connect to Docker or create resources. */
public final class WorkspaceContainerSpec {
    public static final long MEMORY_BYTES = 256L * 1024 * 1024;
    public static final int OUTPUT_BYTES = 8192;
    private final UUID task, run;

    public WorkspaceContainerSpec(UUID task, UUID run) {
        this.task = Objects.requireNonNull(task);
        this.run = Objects.requireNonNull(run);
    }

    public String materialsVolume() {
        return prefix() + "-materials";
    }

    public String artifactsVolume() {
        return prefix() + "-artifacts";
    }

    private String prefix() {
        return "rcagent-workspace-" + task + "-" + run;
    }

    public Map<String, String> labels() {
        return Map.of(
                "io.rcagent.owner",
                "workspace",
                "io.rcagent.task",
                task.toString(),
                "io.rcagent.run",
                run.toString());
    }

    public Map<String, String> volumeOptions(boolean materials) {
        return Map.of(
                "type",
                "tmpfs",
                "device",
                "tmpfs",
                "o",
                "size="
                        + (materials ? "16m" : "64m")
                        + ",uid=65532,gid=65532,mode=0700,nosuid,nodev");
    }

    public void requireOwnership(Map<String, String> actualLabels) {
        if (actualLabels == null
                || !labels().entrySet().stream()
                        .allMatch(
                                entry -> entry.getValue().equals(actualLabels.get(entry.getKey()))))
            throw new BusinessException(
                    "WORKSPACE_OWNER_MISMATCH", "资源归属未获确认，禁止使用或清理", HttpStatus.CONFLICT);
    }

    public void requireVolume(
            com.github.dockerjava.api.command.InspectVolumeResponse volume, boolean materials) {
        requireOwnership(volume.getLabels());
        if (!(materials ? materialsVolume() : artifactsVolume()).equals(volume.getName())
                || !"local".equals(volume.getDriver())
                || !volumeOptions(materials).equals(volume.getOptions()))
            throw new BusinessException(
                    "WORKSPACE_VOLUME_POLICY_MISMATCH", "工作区卷身份、驱动或配额不匹配", HttpStatus.CONFLICT);
    }

    public HostConfig offlineJob() {
        return HostConfig.newHostConfig()
                .withReadonlyRootfs(true)
                .withPrivileged(false)
                .withPublishAllPorts(false)
                .withMemory(MEMORY_BYTES)
                .withMemorySwap(MEMORY_BYTES)
                .withNanoCPUs(500_000_000L)
                .withPidsLimit(64L)
                .withNetworkMode("none")
                .withSecurityOpts(List.of("no-new-privileges"))
                .withCapDrop(Capability.ALL)
                // Only timeout/setpriv retains these. The untrusted child drops the entire bounding
                // set before exec.
                .withCapAdd(
                        Capability.KILL, Capability.SETUID, Capability.SETGID, Capability.SETPCAP)
                .withTmpFs(Map.of("/tmp", "rw,noexec,nosuid,nodev,size=16m,mode=1777"))
                .withLogConfig(new LogConfig(LogConfig.LoggingType.NONE))
                .withBinds(
                        new Bind(
                                materialsVolume(),
                                new Volume("/materials"),
                                AccessMode.ro,
                                SELContext.none,
                                true),
                        new Bind(
                                artifactsVolume(),
                                new Volume("/artifacts"),
                                AccessMode.rw,
                                SELContext.none,
                                true));
    }

    public List<String> command(String helperRequest, int seconds) {
        if (seconds < 1
                || seconds > 30
                || helperRequest == null
                || helperRequest.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                        > 96 * 1024)
            throw new BusinessException(
                    "WORKSPACE_INPUT_LIMIT", "工作区操作超过期限或输入限制", HttpStatus.BAD_REQUEST);
        return List.of(
                "timeout",
                "--signal=KILL",
                seconds + "s",
                "setpriv",
                "--reuid=65532",
                "--regid=65532",
                "--clear-groups",
                "--inh-caps=-all",
                "--ambient-caps=-all",
                "--bounding-set=-all",
                "--no-new-privs",
                "python3",
                "-I",
                "/opt/rcagent/files.py",
                helperRequest);
    }

    public void requireContainer(
            com.github.dockerjava.api.command.InspectContainerResponse actual,
            String id,
            UUID operation) {
        if (!id.equals(actual.getId()) || actual.getConfig() == null)
            throw failure("WORKSPACE_OWNER_MISMATCH");
        requireOwnership(actual.getConfig().getLabels());
        if (!operation
                .toString()
                .equals(actual.getConfig().getLabels().get("io.rcagent.operation")))
            throw failure("WORKSPACE_OWNER_MISMATCH");
        var host = actual.getHostConfig();
        if (host == null
                || !Objects.equals("none", host.getNetworkMode())
                || !Boolean.TRUE.equals(host.getReadonlyRootfs())
                || Boolean.TRUE.equals(host.getPrivileged())
                || !Objects.equals(host.getMemory(), WorkspaceContainerSpec.MEMORY_BYTES)
                || !Objects.equals(host.getMemorySwap(), WorkspaceContainerSpec.MEMORY_BYTES)
                || !Objects.equals(host.getPidsLimit(), 64L)
                || !Objects.equals(host.getNanoCPUs(), 500_000_000L)
                || Boolean.TRUE.equals(host.getPublishAllPorts())
                || !Objects.equals(host.getSecurityOpts(), offlineJob().getSecurityOpts())
                || !Objects.equals(host.getTmpFs(), offlineJob().getTmpFs())
                || host.getCapDrop() == null
                || !Set.of(host.getCapDrop()).equals(Set.of(Capability.ALL))
                || host.getCapAdd() == null
                || !Set.of(host.getCapAdd())
                        .equals(
                                Set.of(
                                        Capability.KILL,
                                        Capability.SETUID,
                                        Capability.SETGID,
                                        Capability.SETPCAP)))
            throw failure("WORKSPACE_CONTAINER_POLICY_MISMATCH");
        var binds = host.getBinds();
        if (binds == null
                || binds.length != 2
                || !new HashSet<>(Arrays.asList(binds))
                        .equals(new HashSet<>(Arrays.asList(offlineJob().getBinds()))))
            throw failure("WORKSPACE_MOUNT_POLICY_MISMATCH");
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "离线容器身份或隔离策略不匹配", HttpStatus.CONFLICT);
    }
}
