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
require_perf_jar() {
  [[ -f "$root/backend/target/rcagent-0.1.0.jar" ]] ||
    { echo 'Build backend/target/rcagent-0.1.0.jar first: mvn -B -f backend/pom.xml -Dmaven.test.skip=true package' >&2; exit 2; }
}
compose=(env -u DATABASE_PASSWORD -u CLICKHOUSE_PASSWORD -u REDIS_PASSWORD -u ADMIN_USERNAME -u ADMIN_PASSWORD_HASH
  -u VIEWER_USERNAME -u VIEWER_PASSWORD_HASH -u OPERATOR_USERNAME -u OPERATOR_PASSWORD_HASH
  -u APPROVER_USERNAME -u APPROVER_PASSWORD_HASH -u ACTION_DISPATCH_TOKEN -u OUTBOUND_DELIVERY_TOKEN
  -u RCAGENT_ACTION_DISPATCH_URL -u RCAGENT_OUTBOUND_WEBHOOK_URL
  -u RCAGENT_MODEL_BACKUP_API_KEY -u RCAGENT_MODEL_BACKUP_BASE_URL -u RCAGENT_MODEL_BACKUP_MODEL
  -u INGESTION_TOKEN -u INGESTION_PREVIOUS_TOKEN -u ALERT_WEBHOOK_TOKEN -u ALERT_WEBHOOK_PREVIOUS_TOKEN
  -u MOCK_CONTROL_TOKEN -u RCAGENT_EMBEDDING_API_KEY -u RCAGENT_EMBEDDING_BASE_URL -u RCAGENT_MODEL_BASE_URL -u RCAGENT_MODEL_API_KEY
  -u COMPOSE_PROFILES -u COMPOSE_FILE docker compose --project-directory "$root" -f "$root/compose.yml" -f "$root/compose.low-resource.yml")
export HTTP_PORT="$port" COOKIE_SECURE=false
# Never inherit live model configuration or enable the stub from the private env file alone.
export PERF_JFR_OPTION=''
if [[ ${PERF_STUB:-no} == yes ]]; then
  [[ ${PERF_AUTHORIZED:-no} == yes ]] || exit 2
  compose+=(-f "$root/checks/performance/compose.profile.yml")
  [[ ${PERF_JFR:-no} != yes ]] || export PERF_JFR_OPTION='-XX:StartFlightRecording=name=matrix,settings=profile,maxsize=64m,disk=true'
fi
compose+=(--env-file "$secret_file" --project-name "$project")
case "$action" in
  check) "${compose[@]}" config --quiet ;;
  up)
    [[ "${PERF_AUTHORIZED:-}" == yes ]] || { echo 'Explicit PERF_AUTHORIZED=yes required to start dedicated services' >&2; exit 2; }
    [[ ${PERF_STUB:-no} != yes ]] || require_perf_jar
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
    if [[ ${PERF_STUB:-no} == yes ]]; then
      # Only a public certificate is shared with the app. Do not disable HTTPS validation.
      : "${PERF_STUB_TOKEN:?export the dedicated synthetic token for keytool}"
      (umask 077; mkdir "$marker.tls"; cd "$marker.tls"
       keytool -genkeypair -alias localstub -keyalg RSA -validity 1 -dname CN=perf-model -ext SAN=dns:perf-model -keystore server.p12 -storepass:env PERF_STUB_TOKEN >/dev/null
       keytool -exportcert -alias localstub -keystore server.p12 -storepass:env PERF_STUB_TOKEN -file public.cer >/dev/null
       keytool -importcert -noprompt -alias localstub -keystore trust.p12 -storetype JKS -storepass:env PERF_STUB_TOKEN -file public.cer >/dev/null
       chmod 644 trust.p12)
      "${compose[@]}" up -d --no-build postgres kafka clickhouse backend
    else
      "${compose[@]}" up -d --build postgres kafka clickhouse backend frontend
    fi
    echo "Dedicated project $project requested at http://127.0.0.1:$port; verify readiness before load"
    ;;
  refresh)
    [[ ${PERF_STUB:-no} == yes && ${PERF_AUTHORIZED:-no} == yes && -f "$marker" && $(head -1 "$marker") == "$project" ]] || exit 2
    require_perf_jar
    "${compose[@]}" up -d --no-build --no-deps backend
    ;;
  down)
    [[ "${PERF_AUTHORIZED:-}" == yes && -f "$marker" ]] || { echo 'Authorization and this run marker required for cleanup' >&2; exit 2; }
    IFS= read -r recorded < "$marker"
    [[ "$recorded" == "$project" ]] || { echo 'Run marker mismatch' >&2; exit 2; }
    # Compose-local build images only; shared versioned upstream images are preserved.
    "${compose[@]}" down --volumes --rmi local --remove-orphans
    if [[ -d "$marker.tls" ]]; then rm -f -- "$marker.tls/"{server.p12,trust.p12,public.cer}; rmdir -- "$marker.tls"; fi
    rm -- "$marker"
    echo "Cleaned only $project containers, volumes and project-local build images"
    ;;
  *) echo 'Usage: environment.sh check|up|refresh|down' >&2; exit 2 ;;
esac
