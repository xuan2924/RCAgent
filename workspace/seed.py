#!/usr/bin/env python3
"""Trusted one-shot volume seeding and bounded mount holder; never runs uploaded code."""
import base64
import json
import os
import sys
import time

# -I intentionally excludes cwd; this fixed image-owned helper directory is trusted.
sys.path.insert(0, "/opt/rcagent")
from files import WorkspaceFault, directory_fd, path_parts


def seed(records, roots=None):
    roots = roots or {"materials": "/materials", "artifacts": "/artifacts"}
    if len(records) > 64:
        raise WorkspaceFault("WORKSPACE_FILE_COUNT_LIMIT")
    total = 0
    seen = set()
    for record in records:
        if not isinstance(record, dict) or set(record) != {"path", "base64"}:
            raise WorkspaceFault("WORKSPACE_SEED_INVALID")
        parts = path_parts(record["path"])
        if record["path"] in seen:
            raise WorkspaceFault("WORKSPACE_SEED_DUPLICATE")
        seen.add(record["path"])
        data = base64.b64decode(record["base64"], validate=True)
        total += len(data)
        if len(data) > 65536 or total > 262144:
            raise WorkspaceFault("WORKSPACE_MATERIAL_LIMIT")
        parent = directory_fd(parts[:-1], roots, create=True)
        try:
            handle = os.open(parts[-1], os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600, dir_fd=parent)
            with os.fdopen(handle, "wb") as output:
                output.write(data)
        finally:
            os.close(parent)


def main():
    try:
        if sum(len(value.encode("utf-8")) for value in sys.argv[1:]) > 524288:
            raise WorkspaceFault("WORKSPACE_MATERIAL_LIMIT")
        seed([json.loads(value) for value in sys.argv[1:]])
        print("RCAGENT_WORKSPACE_READY", flush=True)
        # The launcher also supplies a fixed timeout. Stopping this holder may discard tmpfs content.
        time.sleep(620)
        return 0
    except (OSError, ValueError, TypeError, WorkspaceFault):
        print("WORKSPACE_SEED_FAILED", flush=True)
        return 2


if __name__ == "__main__":
    sys.exit(main())
