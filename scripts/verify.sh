#!/usr/bin/env bash
# Full local gate for the checkout in the current directory. The first failing step stops the run; the
# summary lists every step that started with its real result and marks the rest as not run.
# Docker containers and volumes are recorded before and after so leftovers are visible. This script
# never removes Docker resources.
#
# Prerequisites: GNU awk (guard), JDK 21 + Maven, Node 22.17, Python 3, and a running Docker daemon
# (integration tests use Testcontainers; the deployment check parses Compose).
set -uo pipefail

here="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
root="$(git rev-parse --show-toplevel 2>/dev/null)" || { echo 'verify: not inside a git work tree' >&2; exit 2; }
cd "$root"
base="${GUARD_BASE:-master}"
logs="$(mktemp -d)"
trap 'rm -rf "$logs"' EXIT
export FORCE_COLOR=0 NO_COLOR=1

if [[ -n ${PYTHON:-} ]]; then
  python=$PYTHON
elif command -v python3 >/dev/null 2>&1; then
  python=python3
else
  python=python
fi

docker info >/dev/null 2>&1 || { echo 'verify: a running Docker daemon is required' >&2; exit 2; }

docker_state() {
  local out
  out="$( { docker ps -a --no-trunc --format 'container {{.ID}} {{.Names}} {{.Image}}' &&
    docker volume ls --format 'volume {{.Name}}'; } 2>/dev/null)" || { echo 'UNAVAILABLE'; return; }
  [[ -z $out ]] || printf '%s\n' "$out" | tr -d '\r' | sort
}

run_step() {
  case $1 in
    guard) "$here/guard.sh" ;;
    'deployment static') "$python" checks/deployment/static_test.py ;;
    'backend test') mvn -B -f backend/pom.xml test ;;
    'backend integration-tests') mvn -B -f backend/pom.xml -Pintegration-tests failsafe:integration-test failsafe:verify ;;
    'mock test') mvn -B -f mock/pom.xml test ;;
    'frontend install') npm --prefix frontend ci ;;
    'frontend test') npm --prefix frontend run test ;;
    'frontend check:api-types') npm --prefix frontend run check:api-types ;;
    'frontend build') npm --prefix frontend run build ;;
    *) echo "verify: unknown step $1" >&2; return 2 ;;
  esac
}

labels=(guard 'deployment static')
labels+=('backend test')
labels+=('backend integration-tests')
labels+=('mock test')
# npm ci is deterministic and also repairs a partial or stale node_modules left by an earlier run.
labels+=('frontend install')
labels+=('frontend test')
labels+=('frontend check:api-types')
# `npm run build` already runs typecheck and check:styles.
labels+=('frontend build')

counts() {
  local label=$1 log=$2
  case $label in
    guard) grep -Eo '[0-9]+ hit\(s\)' "$log" | tail -n 1 ;;
    'deployment static') grep -E '^Ran [0-9]+ tests' "$log" | tail -n 1 ;;
    'backend test'|'backend integration-tests'|'mock test')
      tr -d '\r' <"$log" | grep -E 'Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$' |
        tail -n 1 | sed -E 's/^\[[A-Z]+\] //' ;;
    'frontend test')
      tr -d '\r' <"$log" | grep -E '^[[:space:]]*(Test Files|Tests)[[:space:]]+[0-9]' |
        sed -E 's/^[[:space:]]+//; s/[[:space:]]+/ /g' | paste -sd ';' - ;;
  esac
}

before="$(docker_state)"
results=()
details=()
failed=no
for i in "${!labels[@]}"; do
  if [[ $failed == yes ]]; then results+=('NOT RUN'); details+=(''); continue; fi
  log="$logs/$i.log"
  echo "==== [$((i + 1))/${#labels[@]}] ${labels[$i]}"
  run_step "${labels[$i]}" 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  if (( status == 0 )); then results+=('PASS'); else results+=("FAIL (exit $status)"); failed=yes; fi
  details+=("$(counts "${labels[$i]}" "$log")")
done
after="$(docker_state)"

echo
echo '==== verify summary'
echo "HEAD: $(git rev-parse HEAD)"
echo "git log --oneline $base..HEAD:"
git log --oneline "$base..HEAD" 2>&1 | sed 's/^/  /'
for i in "${!labels[@]}"; do
  printf '  %-28s %-14s %s\n' "${labels[$i]}" "${results[$i]}" "${details[$i]}"
done
echo 'docker containers/volumes (+ appeared, - disappeared):'
if [[ $before == UNAVAILABLE || $after == UNAVAILABLE ]]; then
  echo '  docker state unavailable before or after the run'
else
  diff <(printf '%s\n' "$before") <(printf '%s\n' "$after") | sed -n 's/^> /  + /p; s/^< /  - /p'
  [[ $before != "$after" ]] || echo '  no change'
fi
[[ $failed == no ]]
