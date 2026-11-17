#!/usr/bin/env bash
set -euo pipefail
# Never source the secret file, echo compose configuration, or touch the development project.
action="${1:-check}"
run="${PERF_RUN:-}"
[[ "$run" =~ ^[a-z0-9][a-z0-9-]{2,31}$ ]] || { echo 'Set a unique PERF_RUN (3-32 lowercase letters/digits/hyphens)' >&2; exit 2; }
project="rcagent-perf-$run"
port="${PERF_PORT:-18080}"
[[ "$port" =~ ^[0-9]+$ ]] && ((port >= 18080 && port <= 65535)) || { echo 'PERF_PORT must be a dedicated port >=18080' >&2; exit 2; }
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
secret_file="${PERF_ENV_FILE:-$root/.env.perf-$run}"
[[ -f "$secret_file" && "$(basename -- "$secret_file")" == ".env.perf-$run" ]] || { echo 'Use the dedicated .env.perf-<PERF_RUN> file' >&2; exit 2; }
marker="$root/checks/performance/.runs/$run"
compose=(env -u DATABASE_PASSWORD -u CLICKHOUSE_PASSWORD -u REDIS_PASSWORD -u ADMIN_USERNAME -u ADMIN_PASSWORD_HASH
  -u INGESTION_TOKEN -u INGESTION_PREVIOUS_TOKEN -u ALERT_WEBHOOK_TOKEN -u ALERT_WEBHOOK_PREVIOUS_TOKEN
  -u MOCK_CONTROL_TOKEN docker compose --project-directory "$root" -f "$root/compose.yml" --env-file "$secret_file" --project-name "$project")
export HTTP_PORT="$port" COOKIE_SECURE=false RCAGENT_MODEL_API_KEY=
case "$action" in
  check) "${compose[@]}" config --quiet ;;
  up)
    [[ "${PERF_AUTHORIZED:-}" == yes ]] || { echo 'Explicit PERF_AUTHORIZED=yes required to start dedicated services' >&2; exit 2; }
    [[ ! -e "$marker" ]] || { echo 'Run marker already exists; clean the previous run first' >&2; exit 2; }
    if ! containers="$(docker ps -aq --filter "label=com.docker.compose.project=$project")"; then
      echo 'Cannot inspect project containers; refusing startup' >&2; exit 2
    fi
    if ! volumes="$(docker volume ls -q --filter "label=com.docker.compose.project=$project")"; then
      echo 'Cannot inspect project volumes; refusing startup' >&2; exit 2
    fi
    if ! images="$(docker image ls -q --filter "reference=$project-*")"; then
      echo 'Cannot inspect project images; refusing startup' >&2; exit 2
    fi
    [[ -z "$containers" && -z "$volumes" && -z "$images" ]] || { echo 'Project resources already exist; refusing to adopt them' >&2; exit 2; }
    mkdir -p -- "$(dirname -- "$marker")"
    (umask 077; set -o noclobber; printf '%s\n' "$project" "$port" > "$marker")
    # A partial startup retains the marker so the same narrowly scoped cleanup remains available.
    "${compose[@]}" up -d --build postgres kafka clickhouse backend frontend
    echo "Dedicated project $project requested at http://127.0.0.1:$port; verify readiness before load"
    ;;
  down)
    [[ "${PERF_AUTHORIZED:-}" == yes && -f "$marker" ]] || { echo 'Authorization and this run marker required for cleanup' >&2; exit 2; }
    IFS= read -r recorded < "$marker"
    [[ "$recorded" == "$project" ]] || { echo 'Run marker mismatch' >&2; exit 2; }
    # Compose-local build images only; shared versioned upstream images are preserved.
    "${compose[@]}" down --volumes --rmi local
    rm -- "$marker"
    echo "Cleaned only $project containers, volumes and project-local build images"
    ;;
  *) echo 'Usage: environment.sh check|up|down' >&2; exit 2 ;;
esac
