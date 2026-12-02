#!/usr/bin/env bash
# Fast-forwards the integration branch to a ticket branch after re-checking the ticket itself, so a
# commit made with --no-verify is still caught. Never pushes, never resolves conflicts, never touches
# master or ticket metadata.
#
# usage: merge-ticket.sh [--skip-verify] <ticket-branch>
#   Run from a clean checkout of the integration branch (GUARD_BASE, default implement/rcagent-core-rebuild).
#   --skip-verify  skip the full verify.sh run when it already passed on this exact ticket commit
set -euo pipefail

usage() { echo 'usage: merge-ticket.sh [--skip-verify] <ticket-branch>' >&2; exit 2; }
fail() { echo "merge-ticket: $*" >&2; exit 1; }
here="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
skip_verify=no
while (( $# )); do
  case $1 in
    --skip-verify) skip_verify=yes; shift ;;
    -*) usage ;;
    *) break ;;
  esac
done
(( $# == 1 )) || usage
ticket=$1
base="${GUARD_BASE:-implement/rcagent-core-rebuild}"

root="$(git rev-parse --show-toplevel 2>/dev/null)" || fail 'not inside a git work tree'
cd "$root"
[[ $ticket != "$base" && $ticket != master ]] || fail "refusing to merge $ticket"
ticket_sha="$(git rev-parse -q --verify "refs/heads/$ticket^{commit}")" || fail "$ticket is not a local branch"
current="$(git symbolic-ref -q --short HEAD)" || fail 'HEAD is detached; check out the integration branch first'
[[ $current == "$base" ]] || fail "check out $base first (current branch: $current)"
[[ -z "$(git status --porcelain --untracked-files=all)" ]] || fail 'working tree is not clean'
base_sha="$(git rev-parse HEAD)"
[[ $base_sha != "$ticket_sha" ]] || fail "$ticket has nothing to merge"
git merge-base --is-ancestor "$base_sha" "$ticket_sha" ||
  fail "$base is not an ancestor of $ticket, so a fast-forward is impossible; rebase the ticket first"

echo "==== guard on $ticket ($ticket_sha)"
"$here/guard.sh" --rev "$ticket_sha" || fail "guard failed on $ticket"

if [[ $skip_verify == yes ]]; then
  echo '==== verify SKIPPED (--skip-verify)'
else
  wt="$(git worktree list --porcelain | awk -v ref="refs/heads/$ticket" '/^worktree / { w = substr($0, 10) } $0 == "branch " ref { print w }')"
  if [[ -n $wt ]]; then
    [[ -z "$(git -C "$wt" status --porcelain --untracked-files=all)" ]] || fail "ticket worktree $wt is not clean"
    [[ "$(git -C "$wt" rev-parse HEAD)" == "$ticket_sha" ]] || fail "ticket worktree $wt is not at $ticket_sha"
  else
    scratch="$(mktemp -d)"
    wt="$scratch/ticket"
    trap 'git -C "$root" worktree remove --force "$wt" >/dev/null 2>&1; rm -rf "$scratch"' EXIT
    git worktree add --detach "$wt" "$ticket_sha" >/dev/null
  fi
  echo "==== verify in $wt"
  (cd "$wt" && "$here/verify.sh") || fail "verify failed on $ticket"
fi

# Both tips must still be the ones that were checked.
[[ "$(git rev-parse "refs/heads/$ticket")" == "$ticket_sha" ]] || fail "$ticket moved during the checks"
[[ "$(git rev-parse HEAD)" == "$base_sha" && -z "$(git status --porcelain --untracked-files=all)" ]] ||
  fail "$base changed during the checks"
git merge --ff-only "$ticket_sha"
echo "merge-ticket: $base fast-forwarded to $(git log --oneline -1)"
