#!/usr/bin/env bash
# Generate a local demo env file from .env.example.
# The same random BCrypt hash is used for all four demo accounts; use this only
# for local demos, never for a deployment.
set -euo pipefail

usage() {
  cat <<'EOF'
usage: scripts/dev-env.sh [--force] [--dry-run]

Generate a local demo .env from .env.example with random secrets and one
BCrypt hash shared by the VIEWER, OPERATOR, APPROVER and ADMIN accounts.

  --force    overwrite the target file if it already exists
  --dry-run  generate and validate values, but write nothing

The target is $ENV_FILE (default: .env) relative to the repository root.
EOF
}

force=0
dry_run=0
for arg in "$@"; do
  case "$arg" in
    --force) force=1 ;;
    --dry-run) dry_run=1 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "dev-env: unknown argument: $arg" >&2; usage >&2; exit 2 ;;
  esac
done

root=$(git rev-parse --show-toplevel 2>/dev/null) || {
  echo 'dev-env: not inside a git work tree' >&2
  exit 2
}
cd "$root"

example_file=.env.example
env_file=${ENV_FILE:-.env}
[ -f "$example_file" ] || { echo "dev-env: $example_file not found" >&2; exit 1; }

if [ -e "$env_file" ] && [ "$force" -eq 0 ] && [ "$dry_run" -eq 0 ]; then
  echo "dev-env: $env_file already exists; pass --force to overwrite" >&2
  exit 1
fi

random_hex() {
  if command -v openssl >/dev/null 2>&1; then
    openssl rand -hex 32
  elif command -v python3 >/dev/null 2>&1; then
    python3 -c 'import secrets; print(secrets.token_hex(32))'
  elif command -v python >/dev/null 2>&1; then
    python -c 'import secrets; print(secrets.token_hex(32))'
  else
    echo 'dev-env: openssl or python is required to generate secrets' >&2
    return 1
  fi
}

has_python_bcrypt() {
  command -v "$1" >/dev/null 2>&1 && "$1" -c 'import bcrypt' >/dev/null 2>&1
}

database_password=$(random_hex)
redis_password=$(random_hex)
clickhouse_password=$(random_hex)
ingestion_token=$(random_hex)
alert_webhook_token=$(random_hex)
mock_control_token=$(random_hex)

demo_password=$(random_hex)
demo_password=${demo_password:0:18}

if has_python_bcrypt python3; then
  bcrypt_hash=$(python3 -c 'import bcrypt, sys; print(bcrypt.hashpw(sys.argv[1].encode(), bcrypt.gensalt(rounds=12)).decode())' "$demo_password")
elif has_python_bcrypt python; then
  bcrypt_hash=$(python -c 'import bcrypt, sys; print(bcrypt.hashpw(sys.argv[1].encode(), bcrypt.gensalt(rounds=12)).decode())' "$demo_password")
elif command -v htpasswd >/dev/null 2>&1; then
  bcrypt_hash=$(htpasswd -bnBC 12 '' "$demo_password" | tr -d '\r\n')
  bcrypt_hash=${bcrypt_hash#:}
elif command -v docker >/dev/null 2>&1; then
  bcrypt_hash=$(docker run --rm httpd:2.4-alpine htpasswd -bnBC 12 '' "$demo_password" | tr -d '\r\n')
  bcrypt_hash=${bcrypt_hash#:}
else
  echo 'dev-env: cannot generate BCrypt; install Python bcrypt, htpasswd, or Docker' >&2
  exit 1
fi

if ! printf '%s' "$bcrypt_hash" | grep -Eq '^[$]2[aby][$][0-9]{2}[$][./A-Za-z0-9]{53}$'; then
  echo 'dev-env: generated BCrypt hash failed format validation' >&2
  exit 1
fi

for key in DATABASE_PASSWORD REDIS_PASSWORD CLICKHOUSE_PASSWORD INGESTION_TOKEN \
  ALERT_WEBHOOK_TOKEN MOCK_CONTROL_TOKEN VIEWER_PASSWORD_HASH OPERATOR_PASSWORD_HASH \
  APPROVER_PASSWORD_HASH ADMIN_PASSWORD_HASH; do
  grep -q "^${key}=" "$example_file" || {
    echo "dev-env: $example_file is missing $key" >&2
    exit 1
  }
done

if [ "$dry_run" -eq 1 ]; then
  echo 'dry run: generated and validated secrets and BCrypt hash; nothing written'
  echo "target: $env_file"
  echo "demo login: admin / $demo_password"
  exit 0
fi

parent=$(dirname "$env_file")
[ -d "$parent" ] || { echo "dev-env: directory $parent does not exist" >&2; exit 1; }

tmp=$(mktemp "${env_file}.tmp.XXXXXX")
trap 'rm -f "$tmp" "$tmp.out"' EXIT

cp "$example_file" "$tmp"
sed \
  -e "s|^DATABASE_PASSWORD=.*|DATABASE_PASSWORD=${database_password}|" \
  -e "s|^REDIS_PASSWORD=.*|REDIS_PASSWORD=${redis_password}|" \
  -e "s|^CLICKHOUSE_PASSWORD=.*|CLICKHOUSE_PASSWORD=${clickhouse_password}|" \
  -e "s|^INGESTION_TOKEN=.*|INGESTION_TOKEN=${ingestion_token}|" \
  -e "s|^ALERT_WEBHOOK_TOKEN=.*|ALERT_WEBHOOK_TOKEN=${alert_webhook_token}|" \
  -e "s|^MOCK_CONTROL_TOKEN=.*|MOCK_CONTROL_TOKEN=${mock_control_token}|" \
  -e "s|^VIEWER_PASSWORD_HASH=.*|VIEWER_PASSWORD_HASH='${bcrypt_hash}'|" \
  -e "s|^OPERATOR_PASSWORD_HASH=.*|OPERATOR_PASSWORD_HASH='${bcrypt_hash}'|" \
  -e "s|^APPROVER_PASSWORD_HASH=.*|APPROVER_PASSWORD_HASH='${bcrypt_hash}'|" \
  -e "s|^ADMIN_PASSWORD_HASH=.*|ADMIN_PASSWORD_HASH='${bcrypt_hash}'|" \
  "$tmp" > "$tmp.out"

if grep -Eq '^[A-Z_]+=replace-with' "$tmp.out"; then
  echo 'dev-env: internal error: a placeholder was left in the generated file' >&2
  exit 1
fi

mv "$tmp.out" "$env_file"
rm -f "$tmp"
trap - EXIT
chmod 600 "$env_file" 2>/dev/null || true

echo "Wrote $env_file"
echo "Demo login: admin / $demo_password"
echo "Next: docker compose --profile mock up -d --build"
echo "Model diagnosis stays disabled until RCAGENT_MODEL_API_KEY is set in $env_file."
