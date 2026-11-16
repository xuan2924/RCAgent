#!/usr/bin/env python3
"""Fixed sandbox helper. Invoked by the trusted image entrypoint, never on host paths."""
import base64
import json
import os
import re
import stat
import sys

ROOTS = {"materials": "/materials", "artifacts": "/artifacts"}
MAX_TEXT_BYTES = 64 * 1024
MAX_READ_BYTES = 4096
MAX_ENTRIES = 100
SEGMENT = re.compile(r"[A-Za-z0-9_.-]{1,128}\Z")


class WorkspaceFault(Exception):
    pass


def path_parts(path, writable=False, directory=False):
    if not isinstance(path, str) or not path or len(path) > 240:
        raise WorkspaceFault("WORKSPACE_PATH_INVALID")
    parts = path.split("/")
    if parts[0] not in ROOTS or (writable and parts[0] != "artifacts"):
        raise WorkspaceFault("WORKSPACE_PATH_DENIED")
    if len(parts) < 2 and not directory:
        raise WorkspaceFault("WORKSPACE_PATH_INVALID")
    if any(part in (".", "..") or not SEGMENT.fullmatch(part) for part in parts):
        raise WorkspaceFault("WORKSPACE_PATH_INVALID")
    return parts


def directory_fd(parts, roots, create=False):
    # Fail closed on platforms lacking the Linux directory-relative/no-follow contract.
    if not hasattr(os, "O_NOFOLLOW") or os.open not in os.supports_dir_fd:
        raise WorkspaceFault("WORKSPACE_PLATFORM_UNSUPPORTED")
    flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
    current = os.open(roots[parts[0]], flags)
    try:
        for part in parts[1:]:
            if create:
                try:
                    os.mkdir(part, mode=0o700, dir_fd=current)
                except FileExistsError:
                    pass
            following = os.open(part, flags, dir_fd=current)
            os.close(current)
            current = following
        return current
    except BaseException:
        os.close(current)
        raise


def read_file(path, roots=ROOTS):
    parts = path_parts(path)
    parent = directory_fd(parts[:-1], roots)
    try:
        handle = os.open(parts[-1], os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=parent)
        try:
            details = os.fstat(handle)
            if not stat.S_ISREG(details.st_mode):
                raise WorkspaceFault("WORKSPACE_FILE_TYPE_DENIED")
            data = os.read(handle, MAX_READ_BYTES + 1)
            return {"path": path, "base64": base64.b64encode(data[:MAX_READ_BYTES]).decode("ascii"),
                    "truncated": len(data) > MAX_READ_BYTES or details.st_size > len(data[:MAX_READ_BYTES]), "size": details.st_size}
        finally:
            os.close(handle)
    finally:
        os.close(parent)


def write_file(path, content, roots=ROOTS):
    parts = path_parts(path, writable=True)
    if not isinstance(content, str) or len(content) > 16000 or "\0" in content:
        raise WorkspaceFault("WORKSPACE_INPUT_LIMIT")
    data = content.encode("utf-8")
    if len(data) > MAX_TEXT_BYTES:
        raise WorkspaceFault("WORKSPACE_INPUT_LIMIT")
    parent = directory_fd(parts[:-1], roots, create=True)
    try:
        # Do not truncate until after checking the opened object is a regular file.
        handle = os.open(parts[-1], os.O_WRONLY | os.O_CREAT | os.O_NOFOLLOW | os.O_NONBLOCK, 0o600, dir_fd=parent)
        try:
            if not stat.S_ISREG(os.fstat(handle).st_mode):
                raise WorkspaceFault("WORKSPACE_FILE_TYPE_DENIED")
            os.ftruncate(handle, 0)
            with os.fdopen(handle, "wb", closefd=False) as output:
                output.write(data)
            return {"path": path, "bytesWritten": len(data)}
        finally:
            os.close(handle)
    finally:
        os.close(parent)


def list_files(path, roots=ROOTS):
    parts = path_parts(path, directory=True)
    root = directory_fd(parts, roots)
    rows = []
    truncated = False
    inspected = 0

    def visit(handle, prefix, depth):
        nonlocal truncated, inspected
        with os.scandir(handle) as entries:
            for entry in entries:
                inspected += 1
                if inspected > 1000 or len(rows) >= MAX_ENTRIES:
                    truncated = True
                    return
                relative = prefix + "/" + entry.name
                try:
                    path_parts(relative)
                    details = entry.stat(follow_symlinks=False)
                    if stat.S_ISREG(details.st_mode):
                        rows.append({"path": relative, "size": details.st_size})
                        if len(json.dumps(rows, ensure_ascii=True).encode("utf-8")) > 7000:
                            rows.pop()
                            truncated = True
                            return
                    elif stat.S_ISDIR(details.st_mode) and depth < 8:
                        child = os.open(entry.name, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=handle)
                        try:
                            visit(child, relative, depth + 1)
                        finally:
                            os.close(child)
                    else:
                        truncated = True  # Symlinks/special files/deep paths are never followed.
                except (OSError, WorkspaceFault):
                    truncated = True
    try:
        visit(root, path, 0)
        return {"files": rows, "truncatedOrDenied": truncated}
    finally:
        os.close(root)


def dispatch(request, roots=ROOTS):
    if not isinstance(request, dict):
        raise WorkspaceFault("WORKSPACE_INPUT_INVALID")
    operation = request.get("operation")
    fields = {"READ": {"operation", "path"}, "WRITE": {"operation", "path", "content"},
              "LIST": {"operation", "path"}, "SHELL": {"operation", "cwd", "command"}}
    if not isinstance(operation, str) or operation not in fields or set(request) != fields[operation]:
        raise WorkspaceFault("WORKSPACE_INPUT_INVALID")
    if operation == "READ":
        return read_file(request["path"], roots)
    if operation == "WRITE":
        return write_file(request["path"], request["content"], roots)
    if operation == "LIST":
        return list_files(request["path"], roots)
    command = request["command"]
    if not isinstance(command, str) or not command.strip() or len(command) > 16000 or "\0" in command:
        raise WorkspaceFault("WORKSPACE_INPUT_INVALID")
    cwd = directory_fd(path_parts(request["cwd"], writable=True, directory=True), roots)
    try:
        os.fchdir(cwd)
    finally:
        os.close(cwd)
    os.execv("/bin/sh", ["/bin/sh", "-c", command])


def main():
    try:
        if len(sys.argv) != 2 or len(sys.argv[1].encode("utf-8")) > 96 * 1024:
            raise WorkspaceFault("WORKSPACE_INPUT_LIMIT")
        result = dispatch(json.loads(sys.argv[1]))
        print(json.dumps(result, ensure_ascii=True))
        return 0
    except WorkspaceFault as problem:
        print(json.dumps({"error": str(problem)}))
    except (OSError, ValueError, TypeError, RecursionError):
        print(json.dumps({"error": "WORKSPACE_IO_FAILED"}))
    return 2


if __name__ == "__main__":
    sys.exit(main())
