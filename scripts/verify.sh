#!/usr/bin/env bash
# Full local gate for the checkout in the current directory. The first failing step stops the run; the
# summary lists every step that started with its real result and marks the rest as not run.
# Docker containers and volumes are recorded before and after so leftovers are visible. This script
# never removes Docker resources.
set -uo pipefail

here="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
root="$(git rev-parse --show-toplevel 2>/dev/null)" || { echo 'verify: not inside a git work tree' >&2; exit 2; }
cd "$root"
base="${GUARD_BASE:-implement/rcagent-core-rebuild}"
logs="$(mktemp -d)"
trap 'rm -rf "$logs"' EXIT
export FORCE_COLOR=0 NO_COLOR=1

docker_state() {
  local out
  out="$( { docker ps -a --no-trunc --format 'container {{.ID}} {{.Names}} {{.Image}}' &&
    docker volume ls --format 'volume {{.Name}}'; } 2>/dev/null)" || { echo 'UNAVAILABLE'; return; }
  [[ -z $out ]] || printf '%s\n' "$out" | tr -d '\r' | sort
}

labels=(guard)
commands=("$here/guard.sh")
labels+=('backend test');               commands+=('mvn -B -f backend/pom.xml test')
labels+=('backend integration-tests');  commands+=('mvn -B -f backend/pom.xml verify -Pintegration-tests')
# A fresh checkout (for example a temporary ticket worktree) has no dependencies yet.
if [[ ! -d frontend/node_modules ]]; then labels+=('frontend install'); commands+=('npm --prefix frontend ci'); fi
for script in typecheck check:styles test check:api-types build; do
  labels+=("frontend $script"); commands+=("npm --prefix frontend run $script")
done

counts() {
  local label=$1 log=$2
  case $label in
    guard) grep -Eo '[0-9]+ hit\(s\)' "$log" | tail -n 1 ;;
    'backend test')
      tr -d '\r' <"$log" | grep -E 'Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$' |
        tail -n 1 | sed -E 's/^\[[A-Z]+\] //' ;;
    'backend integration-tests')
      tr -d '\r' <"$log" | awk '/maven-failsafe-plugin/ { f = 1 }
        f && /Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$/ { s = $0 }
        END { sub(/^\[[A-Z]+\] /, "", s); print s }' ;;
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
  echo "==== [$((i + 1))/${#labels[@]}] ${labels[$i]}: ${commands[$i]}"
  # shellcheck disable=SC2086  # commands are fixed strings above; word splitting is intended
  ${commands[$i]} 2>&1 | tee "$log"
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
