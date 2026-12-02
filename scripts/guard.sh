#!/usr/bin/env bash
# Repository guard. The rules live only here; hooks, verify.sh and merge-ticket.sh all call this script.
#
# Modes (GUARD_BASE defaults to implement/rcagent-core-rebuild):
#   guard.sh               lines added since merge-base(GUARD_BASE, HEAD), uncommitted tracked changes included
#   guard.sh --rev <ref>   lines added on <ref> since merge-base(GUARD_BASE, <ref>), read from git objects only
#   guard.sh --staged      lines added in the index relative to HEAD
#   guard.sh --all         every line of every tracked text file in the working tree; strict audit, no exemptions
#
# Rules (secret hits never print the matched text):
#   secret       private key headers and common cloud/LLM/token key shapes in every tracked file; plus
#                password/secret/token names assigned a quoted or env-style literal with both letters and
#                digits
#   thread-pool  Executors.new*ThreadPool( in backend/src/main and mock/src/main; tests may use them freely
#   value        Spring @Value( in Service classes (*Service.java or annotated @Service) under src/main
#   prune        a docker ... prune command in scripts and docs; a line that also says 切勿/严禁/禁止 is a
#                warning against the command, not a use of it
#   line-link    link targets with #L<number>, because line numbers rot as soon as the file changes
#   md-link      relative link targets in .md files must exist; URLs, absolute, templated and escaping
#                targets are skipped
#   md-path      backticked repository paths in .md files must exist; only single tokens starting with a
#                top-level source directory count, and anything with wildcards, placeholders, colons or
#                build output is skipped, so the rule under-reports rather than flagging prose
#   migration    backticked V<number>__*.sql references in .md files must exist under
#                backend/src/main/resources/db/migration
#
# Requires GNU awk (gawk) for three-argument match(); checked at startup.
#
# Exit status: 0 no hits, 1 hits, 2 usage or git error.
set -euo pipefail
awk --version 2>/dev/null | grep -q 'GNU Awk' || { echo 'guard: GNU awk (gawk) is required' >&2; exit 2; }

usage() { echo 'usage: guard.sh [--all | --staged | --rev <ref>]' >&2; exit 2; }
mode=incremental
rev=
case $# in
  0) ;;
  1) case $1 in --all) mode=all ;; --staged) mode=staged ;; *) usage ;; esac ;;
  2) [[ $1 == --rev && -n $2 ]] || usage; rev=$2 ;;
  *) usage ;;
esac

root="$(git rev-parse --show-toplevel 2>/dev/null)" || { echo 'guard: not inside a git work tree' >&2; exit 2; }
cd "$root"
base="${GUARD_BASE:-implement/rcagent-core-rebuild}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

g() { git -c core.quotePath=false "$@"; }
# git grep exits 1 when nothing matches; only higher codes are errors.
grep_ok() { "$@" || (( $? == 1 )); }
service_pattern='^[[:space:]]*@Service([^A-Za-z]|$)'
diff_opts=(-U0 --no-color --no-ext-diff --src-prefix=a/ --dst-prefix=b/ --diff-filter=ACMR -M)

cat >"$work/diff.awk" <<'AWK'
/^diff --git / { header = 1; file = ""; next }
header && /^\+\+\+ / { file = substr($0, 5); sub(/\t$/, "", file); if (file == "/dev/null") file = ""; else sub(/^b\//, "", file); next }
/^@@ / { header = 0; match($0, /\+[0-9]+/); line = substr($0, RSTART + 1, RLENGTH - 1) + 0; next }
!header && /^\+/ { if (file != "") { text = substr($0, 2); sub(/\r$/, "", text); print file "\t" line "\t" text } line++ }
AWK

cat >"$work/all.awk" <<'AWK'
{ path = $0; n = 0; while ((getline text < path) > 0) { n++; sub(/\r$/, "", text); print path "\t" n "\t" text } close(path) }
AWK

cat >"$work/rules.awk" <<'AWK'
BEGIN {
  FS = "\t"
  while ((getline p < tracked_file) > 0) { sub(/\r$/, "", p); tracked[p] = 1; d = p; while (sub(/\/[^\/]*$/, "", d)) dirs[d] = 1 }
  while ((getline p < services_file) > 0) { sub(/\r$/, "", p); services[p] = 1 }
}
function report(rule, detail) { print rule "\t" path ":" line "\t" detail }
function excerpt(s) { gsub(/^[[:space:]]+|[[:space:]]+$/, "", s); return length(s) > 160 ? substr(s, 1, 157) "..." : s }
function literal(v) { return v ~ /[0-9]/ && v ~ /[A-Za-z]/ }
function exists(p) { return p == "" || (p in tracked) || (p in dirs) }
# Returns "\001" for a path that climbs above the repository root.
function norm(p,   parts, n, i, k, out, s) {
  n = split(p, parts, "/"); k = 0
  for (i = 1; i <= n; i++) {
    if (parts[i] == "" || parts[i] == ".") continue
    if (parts[i] == "..") { if (k == 0) return "\001"; k--; continue }
    out[++k] = parts[i]
  }
  s = ""; for (i = 1; i <= k; i++) s = s (i > 1 ? "/" : "") out[i]
  return s
}
{
  path = $1; line = $2 + 0; text = substr($0, length($1) + length($2) + 3)
  lower = tolower(text)

  leak = text ~ /-----BEGIN ([A-Z0-9]+ )*PRIVATE KEY-----/ ||
    text ~ /(^|[^A-Za-z0-9])(AKIA|ASIA)[0-9A-Z]{16}([^A-Za-z0-9]|$)/ ||
    text ~ /(^|[^A-Za-z0-9_-])sk-[A-Za-z0-9_-]{20,}/ ||
    text ~ /(^|[^A-Za-z0-9_])gh[pousr]_[A-Za-z0-9]{36}/ ||
    text ~ /xox[abposr]-[A-Za-z0-9-]{10,}/ ||
    text ~ /AIza[0-9A-Za-z_-]{35}/
  if (!leak &&
      match(lower, /(password|passwd|pwd|secret|token|api[_-]?key|access[_-]?key)["']?[[:space:]]*[:=][[:space:]]*["']([^"'[:space:]$<>{}%]{8,})["']/, m))
    leak = literal(m[2])
  if (!leak &&
      match(text, /^[[:space:]]*(export[[:space:]]+)?[A-Z0-9_]*(PASSWORD|SECRET|TOKEN|API_KEY|ACCESS_KEY)[A-Z0-9_]*=([^[:space:]"'$<>{}%#]{8,})[[:space:]]*$/, m))
    leak = literal(m[3])
  if (leak) report("secret", "(value not shown)")

  if (path ~ /^(backend|mock)\/src\/main\/.*\.java$/) {
    if (text ~ /Executors[[:space:]]*\.[[:space:]]*new[A-Za-z]*ThreadPool[[:space:]]*\(/) report("thread-pool", excerpt(text))
    if ((path ~ /Service\.java$/ || (path in services)) && text ~ /@([a-z]+\.)*Value[[:space:]]*\(/) report("value", excerpt(text))
  }

  if ((path ~ /\.(sh|bash|ps1|psm1|bat|cmd|md|markdown|txt)$/ || path ~ /^(scripts|\.githooks)\//) &&
      text ~ /(^|[^A-Za-z0-9_-])docker([[:space:]]+[A-Za-z0-9-]+)*[[:space:]]+prune([^A-Za-z0-9_-]|$)/ &&
      text !~ /切勿|严禁|禁止/)
    report("prune", excerpt(text))

  if (path ~ /\.(md|markdown)$/) {
    if (text ~ /https?:\/\/[^[:space:])>]*#L[0-9]/ && text !~ /\]\([^)]*#L[0-9]/) report("line-link", excerpt(text))
    dir = path; sub(/[^\/]*$/, "", dir)
    s = text
    while (match(s, /\]\(<?([^)<>[:space:]]+)>?([[:space:]]+"[^"]*")?\)/, m)) {
      target = m[1]; s = substr(s, RSTART + RLENGTH)
      if (target ~ /#L[0-9]+/) report("line-link", target)
      if (target ~ /^[A-Za-z][A-Za-z0-9+.-]*:/ || target ~ /^[#\/]/ || target ~ /[%{}$*]/) continue
      p = target; sub(/[#?].*$/, "", p)
      if (p == "") continue
      n = norm(dir p)
      if (n != "\001" && !exists(n)) report("md-link", target)
    }
    s = text
    while (match(s, /`([^`[:space:]]+)`/, m)) {
      c = m[1]; s = substr(s, RSTART + RLENGTH)
      if (c !~ /^(backend|frontend|mock|docs|checks|deploy|examples|scripts|\.githooks)\//) continue
      if (c ~ /[*?<>{}$|:,;()=@\[\]]/ || c ~ /\.\.\.|…/ || c ~ /(^|\/)(target|node_modules|dist|\.runs|results)(\/|$)/) continue
      p = c; sub(/#.*$/, "", p); sub(/\/+$/, "", p)
      n = norm(p)
      if (n != "\001" && !exists(n)) report("md-path", c)
    }
    s = text
    while (match(s, /`(V[0-9]+__[A-Za-z0-9_]+\.sql)`/, m)) {
      c = m[1]; s = substr(s, RSTART + RLENGTH)
      if (!exists("backend/src/main/resources/db/migration/" c)) report("migration", c)
    }
  }
}
AWK

case $mode in
  all)
    scope='all tracked text files in the working tree'
    grep_ok g grep -I -l -e '' >"$work/files"
    awk -f "$work/all.awk" "$work/files" >"$work/records"
    g ls-files >"$work/tracked"
    grep_ok g grep -l -E "$service_pattern" -- '*.java' >"$work/services"
    ;;
  staged)
    scope='lines added in the index relative to HEAD'
    g diff --cached "${diff_opts[@]}" | awk -f "$work/diff.awk" >"$work/records"
    g ls-files >"$work/tracked"
    grep_ok g grep --cached -l -E "$service_pattern" -- '*.java' >"$work/services"
    ;;
  incremental)
    target=${rev:-HEAD}
    g rev-parse -q --verify "$target^{commit}" >/dev/null || { echo "guard: unknown revision $target" >&2; exit 2; }
    mb="$(g merge-base "$base" "$target")" || { echo "guard: no merge-base between $base and $target" >&2; exit 2; }
    if [[ -n $rev ]]; then
      scope="lines added on $rev since merge-base ${mb:0:7} with $base"
      g diff "${diff_opts[@]}" "$mb" "$rev" | awk -f "$work/diff.awk" >"$work/records"
      g ls-tree -r --name-only "$rev" >"$work/tracked"
      grep_ok g grep -l -E "$service_pattern" "$rev" -- '*.java' | cut -c$(( ${#rev} + 2 ))- >"$work/services"
    else
      scope="lines added since merge-base ${mb:0:7} with $base (HEAD plus uncommitted tracked changes)"
      g diff "${diff_opts[@]}" "$mb" | awk -f "$work/diff.awk" >"$work/records"
      g ls-files >"$work/tracked"
      grep_ok g grep -l -E "$service_pattern" -- '*.java' >"$work/services"
    fi
    ;;
esac

awk -v tracked_file="$work/tracked" -v services_file="$work/services" -f "$work/rules.awk" "$work/records" >"$work/hits" \
  || { echo 'guard: rule evaluation failed' >&2; exit 2; }
count="$(wc -l <"$work/hits" | tr -d ' ')"
echo "guard: $scope"
cat "$work/hits"
echo "guard: $count hit(s)"
(( count == 0 )) || exit 1
