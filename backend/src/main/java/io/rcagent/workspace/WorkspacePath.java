package io.rcagent.workspace;

import io.rcagent.common.BusinessException;

import org.springframework.http.HttpStatus;

import java.util.Arrays;
import java.util.Set;

/** Remote POSIX path, never interpreted as a host java.nio.Path. */
public record WorkspacePath(String value) {
    public WorkspacePath {
        if (value == null || value.isBlank() || value.length() > 240) throw invalid();
        String[] parts = value.split("/", -1);
        if (!Set.of("materials", "artifacts").contains(parts[0])
                || Arrays.stream(parts)
                        .anyMatch(
                                part ->
                                        part.equals(".")
                                                || part.equals("..")
                                                || !part.matches("[A-Za-z0-9_.-]{1,128}")))
            throw invalid();
    }

    public WorkspacePath file() {
        if (!value.contains("/")) throw invalid();
        return this;
    }

    public WorkspacePath writable() {
        if (!value.equals("artifacts") && !value.startsWith("artifacts/"))
            throw new BusinessException(
                    "WORKSPACE_PATH_DENIED", "材料只读；写入和工作目录必须属于本任务产物区", HttpStatus.FORBIDDEN);
        return this;
    }

    private static BusinessException invalid() {
        return new BusinessException(
                "WORKSPACE_PATH_INVALID",
                "工作区只接受materials或artifacts内的受限相对路径",
                HttpStatus.BAD_REQUEST);
    }
}
