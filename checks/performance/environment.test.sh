#!/usr/bin/env bash
set -euo pipefail
# Protocol double only: this test never invokes the real Docker client/daemon.
source_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
sandbox="$(mktemp -d)"
trap 'rm -rf -- "$sandbox"' EXIT
mkdir -p "$sandbox/checks/performance" "$sandbox/bin"
cp "$source_dir/environment.sh" "$sandbox/checks/performance/"
printf '# placeholders only\n' > "$sandbox/.env.perf-unit-check"
cat > "$sandbox/bin/docker" <<'STUB'
#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >> "$STUB_LOG"
if [[ "$1" == "$STUB_FAIL" ]]; then exit 9; fi
if [[ "$1" == compose ]]; then
  [[ -z "${INGESTION_TOKEN+x}" && -z "${ADMIN_PASSWORD_HASH+x}" && -z "${DATABASE_PASSWORD+x}" && -z "${REDIS_PASSWORD+x}" ]] || exit 8
fi
STUB
chmod +x "$sandbox/bin/docker"
export PATH="$sandbox/bin:$PATH" STUB_LOG="$sandbox/invocations" PERF_RUN=unit-check PERF_AUTHORIZED=yes
export INGESTION_TOKEN=inherited-placeholder ADMIN_PASSWORD_HASH=inherited-placeholder DATABASE_PASSWORD=inherited-placeholder REDIS_PASSWORD=inherited-placeholder
for failed in ps volume image; do
  export STUB_FAIL="$failed"
  : > "$STUB_LOG"
  if bash "$sandbox/checks/performance/environment.sh" up; then echo 'Failed listing was accepted' >&2; exit 1; fi
  [[ ! -e "$sandbox/checks/performance/.runs/unit-check" ]]
  if grep -q '^compose ' "$STUB_LOG"; then echo 'Compose invoked despite failed ownership check' >&2; exit 1; fi
done
export STUB_FAIL=never
bash "$sandbox/checks/performance/environment.sh" check
bash "$sandbox/checks/performance/environment.sh" up
[[ -f "$sandbox/checks/performance/.runs/unit-check" ]]
bash "$sandbox/checks/performance/environment.sh" down
[[ ! -e "$sandbox/checks/performance/.runs/unit-check" ]]
grep -q -- '--project-name rcagent-perf-unit-check down --volumes --rmi local' "$STUB_LOG"
printf 'PASS: failed inspection refuses startup; inherited credentials excluded; cleanup scoped (Docker stub only)\n'
