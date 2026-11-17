package io.rcagent.workspace;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.*;
import com.github.dockerjava.core.*;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;

import io.rcagent.common.*;
import io.rcagent.common.BusinessException;

import org.slf4j.*;
import org.springframework.http.HttpStatus;

import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** The sole Docker execution boundary for offline workspace sessions and operations. */
public final class WorkspaceSandbox implements AutoCloseable {
    public record Result(
            Integer exitCode,
            String stdout,
            String stderr,
            boolean truncated,
            String termination,
            boolean cleaned) {}

    private static final Logger log = LoggerFactory.getLogger(WorkspaceSandbox.class);
    private final Supplier<DockerClient> clients;
    private final WorkspaceStore resources;
    private final String image;
    private final ObjectMapper json;
    private final Semaphore permits = new Semaphore(2);
    private final WorkspaceDockerCalls calls = new WorkspaceDockerCalls();

    public void close() {
        calls.close();
    }

    public WorkspaceSandbox(
            Supplier<DockerClient> clients,
            WorkspaceStore resources,
            String image,
            ObjectMapper json) {
        this.clients = Objects.requireNonNull(clients);
        this.resources = Objects.requireNonNull(resources);
        if (image == null || image.isBlank())
            throw new IllegalArgumentException("Workspace image required");
        this.image = image;
        this.json = json;
    }

    public Result execute(
            UUID task, UUID run, UUID operation, WorkspaceOperation request, Runnable active) {
        active.run();
        if (!permits.tryAcquire()) throw failure("WORKSPACE_BUSY");
        var spec = new WorkspaceContainerSpec(task, run);
        String name = "rcagent-job-" + operation, id = null;
        var labels = new HashMap<>(spec.labels());
        labels.put("io.rcagent.operation", operation.toString());
        var output = new WorkspaceOutput(WorkspaceContainerSpec.OUTPUT_BYTES);
        boolean cleaned = false, incomplete = false;
        Integer exit = null;
        String termination = "UNCERTAIN";
        DockerClient docker = null;
        try {
            String encoded = json.writeValueAsString(request.helperRequest());
            // Reservation records the exact name before creation, including an uncertain creation
            // response.
            resources.reserve(task, run, operation, name);
            var host = spec.offlineJob();
            var environment =
                    new ArrayList<>(
                            List.of(
                                    "PATH=/usr/local/bin:/usr/bin:/bin",
                                    "HOME=/tmp",
                                    "LANG=C.UTF-8"));
            long setupDeadline = WorkspaceDockerCalls.deadline(10);
            final DockerClient client = calls.call(setupDeadline, clients::get);
            docker = client;
            calls.call(
                    setupDeadline,
                    () -> {
                        requireVolume(client, spec, true);
                        requireVolume(client, spec, false);
                        return null;
                    });
            String imageId =
                    calls.call(setupDeadline, () -> client.inspectImageCmd(image).exec().getId());
            if (imageId == null || !imageId.startsWith("sha256:"))
                throw failure("WORKSPACE_IMAGE_INVALID");
            active.run();
            resources.beginCreate(operation);
            id =
                    calls.call(
                            setupDeadline,
                            () ->
                                    client.createContainerCmd(imageId)
                                            .withName(name)
                                            .withLabels(labels)
                                            .withHostConfig(host)
                                            .withUser("0:0")
                                            .withWorkingDir("/artifacts")
                                            .withTty(false)
                                            .withAttachStdout(true)
                                            .withAttachStderr(true)
                                            .withStdinOpen(false)
                                            .withEntrypoint(
                                                    spec.command(encoded, request.seconds()))
                                            .withCmd(List.of())
                                            .withEnv(environment)
                                            .exec()
                                            .getId());
            if (id == null || id.isBlank()) throw failure("WORKSPACE_CREATE_UNCERTAIN");
            resources.created(operation, id);
            // Creation may auto-create missing named volumes. Recheck exact quotas/options before
            // any untrusted process starts.
            final String container = id;
            calls.call(
                    setupDeadline,
                    () -> {
                        requireVolume(client, spec, true);
                        requireVolume(client, spec, false);
                        return requireContainer(client, container, spec, operation);
                    });
            var stream =
                    new ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onNext(Frame frame) {
                            output.append(
                                    frame.getStreamType() == StreamType.STDERR, frame.getPayload());
                        }
                    };
            try {
                calls.call(
                        setupDeadline,
                        () ->
                                client.attachContainerCmd(container)
                                        .withStdOut(true)
                                        .withStdErr(true)
                                        .withFollowStream(true)
                                        .withLogs(false)
                                        .exec(stream));
                active.run();
                long deadline = WorkspaceDockerCalls.deadline(request.seconds());
                calls.call(
                        deadline,
                        () -> {
                            client.startContainerCmd(container).exec();
                            return null;
                        });
                while (true) {
                    active.run();
                    if (output.overflowed()) {
                        termination = "OUTPUT_LIMIT";
                        break;
                    }
                    if (System.nanoTime() >= deadline) {
                        termination = "TIMEOUT";
                        break;
                    }
                    var state =
                            calls.call(
                                    deadline,
                                    () -> client.inspectContainerCmd(container).exec().getState());
                    if (Boolean.FALSE.equals(state.getRunning())) {
                        Long code = state.getExitCodeLong();
                        exit = code == null ? null : Math.toIntExact(code);
                        termination =
                                Boolean.TRUE.equals(state.getOOMKilled())
                                        ? "MEMORY_LIMIT"
                                        : "EXITED";
                        if (!stream.awaitCompletion(1, TimeUnit.SECONDS)) {
                            incomplete = true;
                            termination = "OUTPUT_INCOMPLETE";
                        }
                        if (output.overflowed()) termination = "OUTPUT_LIMIT";
                        break;
                    }
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    Thread.sleep(50);
                }
            } finally {
                boolean interrupted = Thread.interrupted();
                try {
                    calls.call(
                            WorkspaceDockerCalls.deadline(2),
                            () -> {
                                stream.close();
                                return null;
                            });
                } finally {
                    if (interrupted) Thread.currentThread().interrupt();
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            termination = "INTERRUPTED";
        } catch (JsonProcessingException invalid) {
            termination = "INPUT_INVALID";
        } catch (Exception problem) {
            termination =
                    problem instanceof BusinessException business
                                    && business.code().matches("[A-Z0-9_]{1,64}")
                            ? business.code()
                            : "EXECUTION_UNCERTAIN";
            log.warn("Workspace operation {} stopped ({})", operation, termination);
        } finally {
            // Clearing interruption is limited to bounded cleanup; restore it before returning to
            // the worker.
            boolean interrupted = Thread.interrupted();
            try {
                if (docker != null && id != null) {
                    final DockerClient cleanupClient = docker;
                    final String container = id;
                    calls.call(
                            WorkspaceDockerCalls.deadline(3),
                            () -> {
                                requireContainer(cleanupClient, container, spec, operation);
                                cleanupClient
                                        .removeContainerCmd(container)
                                        .withForce(true)
                                        .withRemoveVolumes(false)
                                        .exec();
                                return null;
                            });
                    cleaned = true;
                }
            } catch (Exception cleanup) {
                log.warn(
                        "Workspace cleanup pending for {} ({})",
                        operation,
                        cleanup.getClass().getSimpleName());
            }
            try {
                if (cleaned) resources.cleaned(operation, id);
                else resources.cleanupPending(operation, id);
            } finally {
                if (docker != null) closeClient(docker);
                permits.release();
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
        var captured = output.snapshot();
        String stdout =
                request.kind() == WorkspaceOperation.Kind.READ
                        ? WorkspaceReadRedaction.sanitize(captured.stdout(), json)
                        : ObservationRedaction.redact(captured.stdout());
        boolean redactionLimit = stdout.length() > 8192;
        if (redactionLimit) stdout = stdout.substring(0, 8192);
        return new Result(
                exit,
                stdout,
                ObservationRedaction.redact(captured.stderr()),
                captured.truncated()
                        || incomplete
                        || redactionLimit
                        || !Set.of("EXITED", "MEMORY_LIMIT").contains(termination),
                termination,
                cleaned);
    }

    /** Retry only an exact durable reservation, never enumerate/delete containers by prefix. */
    public boolean cleanupRegistered(WorkspaceMapper.Row row) {
        if (row.containerName() == null || !row.containerName().equals("rcagent-job-" + row.id()))
            return false;
        long deadline = WorkspaceDockerCalls.deadline(5);
        DockerClient client = null;
        try {
            // This CAS fences beginCreate; a lost race follows normal identity cleanup.
            if (resources.cleanUnstarted(row.id())) return true;
            client = calls.call(deadline, clients::get);
            final DockerClient docker = client;
            String id;
            try {
                var actual =
                        calls.call(
                                deadline,
                                () ->
                                        docker.inspectContainerCmd(
                                                        row.containerId() == null
                                                                ? row.containerName()
                                                                : row.containerId())
                                                .exec());
                id = actual.getId();
                if (!("/" + row.containerName()).equals(actual.getName())) return false;
                calls.call(
                        deadline,
                        () ->
                                requireContainer(
                                        docker,
                                        actual.getId(),
                                        new WorkspaceContainerSpec(row.taskId(), row.runId()),
                                        row.id()));
                if (row.containerId() == null) resources.created(row.id(), actual.getId());
                calls.call(
                        deadline,
                        () -> {
                            docker.removeContainerCmd(actual.getId())
                                    .withForce(true)
                                    .withRemoveVolumes(false)
                                    .exec();
                            return null;
                        });
            } catch (com.github.dockerjava.api.exception.NotFoundException absent) {
                // A timed-out create may still complete later. Absence is not proof of non-creation
                // without a bound ID.
                if (row.containerId() == null) return false;
                id = row.containerId();
            }
            resources.cleaned(row.id(), id);
            return true;
        } catch (RuntimeException failure) {
            log.warn("Registered workspace resource cleanup pending for {}", row.id());
            return false;
        } finally {
            if (client != null) closeClient(client);
        }
    }

    private static InspectContainerResponse requireContainer(
            DockerClient docker, String id, WorkspaceContainerSpec spec, UUID operation) {
        var actual = docker.inspectContainerCmd(id).exec();
        spec.requireContainer(actual, id, operation);
        return actual;
    }

    public void ensure(UUID task, UUID run, Runnable active) {
        active.run();
        var reserved = resources.reserve(task, run);
        var session = reserved.session();
        var spec = new WorkspaceContainerSpec(task, run);
        long deadline = WorkspaceDockerCalls.deadline(15);
        DockerClient client = calls.call(deadline, clients::get);
        try {
            if (!reserved.create()) {
                calls.call(
                        deadline,
                        () -> {
                            checkAnchor(client, session, spec);
                            requireVolume(client, spec, true);
                            requireVolume(client, spec, false);
                            return null;
                        });
                active.run();
                return;
            }
            // Never adopt a preexisting resource merely because its generated name matches.
            calls.call(
                    deadline,
                    () -> {
                        requireAbsentVolume(client, spec.materialsVolume());
                        requireAbsentVolume(client, spec.artifactsVolume());
                        return null;
                    });
            calls.call(
                    deadline,
                    () ->
                            client.createVolumeCmd()
                                    .withName(spec.materialsVolume())
                                    .withDriver("local")
                                    .withLabels(spec.labels())
                                    .withDriverOpts(spec.volumeOptions(true))
                                    .exec());
            calls.call(
                    deadline,
                    () ->
                            client.createVolumeCmd()
                                    .withName(spec.artifactsVolume())
                                    .withDriver("local")
                                    .withLabels(spec.labels())
                                    .withDriverOpts(spec.volumeOptions(false))
                                    .exec());
            calls.call(
                    deadline,
                    () -> {
                        requireVolume(client, spec, true);
                        requireVolume(client, spec, false);
                        return null;
                    });
            var arguments = new ArrayList<String>();
            for (var material : reserved.materials())
                arguments.add(
                        json.writeValueAsString(
                                Map.of(
                                        "path",
                                        material.path(),
                                        "base64",
                                        material.contentBase64())));
            var holder =
                    spec.offlineJob()
                            .withCapAdd(new Capability[0])
                            .withBinds(
                                    new Bind(
                                            spec.materialsVolume(),
                                            new Volume("/materials"),
                                            AccessMode.rw,
                                            SELContext.none,
                                            true),
                                    new Bind(
                                            spec.artifactsVolume(),
                                            new Volume("/artifacts"),
                                            AccessMode.rw,
                                            SELContext.none,
                                            true));
            var labels = new HashMap<>(spec.labels());
            labels.put("io.rcagent.role", "mount-holder");
            String imageId =
                    calls.call(deadline, () -> client.inspectImageCmd(image).exec().getId());
            active.run();
            String id =
                    calls.call(
                            deadline,
                            () ->
                                    client.createContainerCmd(imageId)
                                            .withName(session.anchorName())
                                            .withLabels(labels)
                                            .withUser("65532:65532")
                                            .withHostConfig(holder)
                                            .withTty(false)
                                            .withAttachStdout(true)
                                            .withAttachStderr(true)
                                            .withEntrypoint(
                                                    "timeout",
                                                    "--signal=KILL",
                                                    "625s",
                                                    "python3",
                                                    "-I",
                                                    "/opt/rcagent/seed.py")
                                            .withCmd(arguments)
                                            .withEnv(
                                                    "PATH=/usr/local/bin:/usr/bin:/bin",
                                                    "HOME=/tmp",
                                                    "LANG=C.UTF-8")
                                            .exec()
                                            .getId());
            resources.anchor(run, id);
            var output = new WorkspaceOutput(8192);
            var ready = new CountDownLatch(1);
            var stream =
                    new ResultCallback.Adapter<Frame>() {
                        @Override
                        public void onNext(Frame frame) {
                            output.append(
                                    frame.getStreamType() == StreamType.STDERR, frame.getPayload());
                            if (output.snapshot().stdout().contains("RCAGENT_WORKSPACE_READY"))
                                ready.countDown();
                        }
                    };
            try {
                calls.call(
                        deadline,
                        () ->
                                client.attachContainerCmd(id)
                                        .withStdOut(true)
                                        .withStdErr(true)
                                        .withFollowStream(true)
                                        .exec(stream));
                active.run();
                calls.call(
                        deadline,
                        () -> {
                            client.startContainerCmd(id).exec();
                            return null;
                        });
                boolean initialized = false;
                while (System.nanoTime() < deadline) {
                    active.run();
                    if (ready.await(100, TimeUnit.MILLISECONDS)) {
                        initialized = true;
                        break;
                    }
                    if (output.overflowed()) break;
                }
                if (!initialized) throw WorkspaceStore.sessionFailure();
                calls.call(
                        deadline,
                        () -> {
                            requireVolume(client, spec, true);
                            requireVolume(client, spec, false);
                            return null;
                        });
                active.run();
                resources.state(run, "READY");
            } finally {
                boolean interrupted = Thread.interrupted();
                try {
                    calls.call(
                            WorkspaceDockerCalls.deadline(2),
                            () -> {
                                stream.close();
                                return null;
                            });
                } finally {
                    if (interrupted) Thread.currentThread().interrupt();
                }
            }
        } catch (Exception problem) {
            resources.state(run, "CLEANUP_PENDING");
            if (problem instanceof InterruptedException) Thread.currentThread().interrupt();
            throw WorkspaceStore.sessionFailure();
        } finally {
            closeClient(client);
        }
    }

    public boolean cleanup(WorkspaceSessionMapper.Session session) {
        var spec = new WorkspaceContainerSpec(session.taskId(), session.runId());
        long deadline = WorkspaceDockerCalls.deadline(10);
        DockerClient client = null;
        try {
            resources.state(session.runId(), "CLEANUP_PENDING");
            client = calls.call(deadline, clients::get);
            final DockerClient docker = client;
            calls.call(
                    deadline,
                    () -> {
                        try {
                            var actual =
                                    docker.inspectContainerCmd(
                                                    session.anchorId() == null
                                                            ? session.anchorName()
                                                            : session.anchorId())
                                            .exec();
                            spec.requireOwnership(actual.getConfig().getLabels());
                            if (!"mount-holder"
                                            .equals(
                                                    actual.getConfig()
                                                            .getLabels()
                                                            .get("io.rcagent.role"))
                                    || !actual.getName().equals("/" + session.anchorName()))
                                throw WorkspaceStore.sessionFailure();
                            if (session.anchorId() == null)
                                resources.anchor(session.runId(), actual.getId());
                            docker.removeContainerCmd(actual.getId())
                                    .withForce(true)
                                    .withRemoveVolumes(false)
                                    .exec();
                        } catch (NotFoundException absent) {
                            if (session.anchorId() == null)
                                throw WorkspaceStore
                                        .sessionFailure(); // An uncertain create can still arrive
                            // late.
                        }
                        return null;
                    });
            removeVolume(client, spec, true, deadline);
            removeVolume(client, spec, false, deadline);
            resources.state(session.runId(), "CLEANED");
            return true;
        } catch (Exception problem) {
            log.warn(
                    "Workspace session cleanup pending for {} ({})",
                    session.runId(),
                    problem.getClass().getSimpleName());
            return false;
        } finally {
            if (client != null) closeClient(client);
        }
    }

    private void removeVolume(
            DockerClient client, WorkspaceContainerSpec spec, boolean material, long deadline) {
        calls.call(
                deadline,
                () -> {
                    try {
                        requireVolume(client, spec, material);
                        client.removeVolumeCmd(
                                        material ? spec.materialsVolume() : spec.artifactsVolume())
                                .exec();
                    } catch (NotFoundException absent) {
                        /* Exact registered volume already absent. */
                    }
                    return null;
                });
    }

    private static void requireAbsentVolume(DockerClient client, String name) {
        try {
            client.inspectVolumeCmd(name).exec();
        } catch (NotFoundException absent) {
            return;
        }
        throw WorkspaceStore.sessionFailure();
    }

    private static void requireVolume(
            DockerClient client, WorkspaceContainerSpec spec, boolean material) {
        spec.requireVolume(
                client.inspectVolumeCmd(material ? spec.materialsVolume() : spec.artifactsVolume())
                        .exec(),
                material);
    }

    private static void checkAnchor(
            DockerClient client,
            WorkspaceSessionMapper.Session session,
            WorkspaceContainerSpec spec) {
        if (session.anchorId() == null) throw WorkspaceStore.sessionFailure();
        var anchor = client.inspectContainerCmd(session.anchorId()).exec();
        spec.requireOwnership(anchor.getConfig().getLabels());
        if (!"mount-holder".equals(anchor.getConfig().getLabels().get("io.rcagent.role"))
                || !Boolean.TRUE.equals(anchor.getState().getRunning()))
            throw WorkspaceStore.sessionFailure();
    }

    private void closeClient(DockerClient client) {
        boolean interrupted = Thread.interrupted();
        try {
            calls.call(
                    WorkspaceDockerCalls.deadline(2),
                    () -> {
                        client.close();
                        return null;
                    });
        } catch (RuntimeException failure) {
            log.warn("Workspace client close pending");
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static BusinessException failure(String code) {
        return new BusinessException(code, "隔离工作区操作未完成或资源策略不匹配；不执行宿主机命令", HttpStatus.CONFLICT);
    }

    static final class WorkspaceDockerCalls implements AutoCloseable {
        private final ThreadPoolExecutor pool =
                new ThreadPoolExecutor(
                        0,
                        2,
                        1,
                        TimeUnit.SECONDS,
                        new SynchronousQueue<>(),
                        task -> {
                            var thread = new Thread(task, "workspace-docker-control");
                            thread.setDaemon(true);
                            return thread;
                        },
                        new ThreadPoolExecutor.AbortPolicy());

        <T> T call(long deadline, Callable<T> operation) {
            long remaining = Math.min(TimeUnit.SECONDS.toNanos(2), deadline - System.nanoTime());
            if (remaining <= 0) throw failed("WORKSPACE_CONTROL_TIMEOUT");
            Future<T> pending;
            try {
                pending = pool.submit(operation);
            } catch (RejectedExecutionException busy) {
                throw failed("WORKSPACE_CONTROL_BUSY");
            }
            try {
                return pending.get(remaining, TimeUnit.NANOSECONDS);
            } catch (InterruptedException interrupted) {
                pending.cancel(true);
                Thread.currentThread().interrupt();
                throw failed("WORKSPACE_CONTROL_INTERRUPTED");
            } catch (TimeoutException timeout) {
                pending.cancel(true);
                throw failed("WORKSPACE_CONTROL_TIMEOUT");
            } catch (ExecutionException failed) {
                if (failed.getCause() instanceof RuntimeException runtime) throw runtime;
                throw failed("WORKSPACE_CONTROL_FAILED");
            }
        }

        static long deadline(int seconds) {
            return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        }

        public void close() {
            pool.shutdownNow();
        }

        private static BusinessException failed(String code) {
            return new BusinessException(code, "Docker控制面超时、忙或中断；保留不确定资源待核对", HttpStatus.CONFLICT);
        }
    }

    static final class WorkspaceDockerClientFactory implements Supplier<DockerClient> {
        private final URI host;

        public WorkspaceDockerClientFactory(String daemon) {
            host = URI.create(daemon);
            if (!java.util.Set.of("unix", "npipe").contains(host.getScheme())
                    || host.getQuery() != null
                    || host.getFragment() != null)
                throw new IllegalArgumentException(
                        "Only local trusted Docker daemon sockets are supported");
        }

        public DockerClient get() {
            var configuration =
                    DefaultDockerClientConfig.createDefaultConfigBuilder()
                            .withDockerHost(host.toString())
                            .build();
            var transport =
                    new ApacheDockerHttpClient.Builder()
                            .dockerHost(host)
                            .sslConfig(configuration.getSSLConfig())
                            .maxConnections(4)
                            .connectionTimeout(Duration.ofSeconds(2))
                            .responseTimeout(Duration.ofSeconds(35))
                            .build();
            return DockerClientImpl.getInstance(configuration, transport);
        }
    }
}
