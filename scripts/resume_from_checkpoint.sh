#!/usr/bin/env bash
# R97-REC-03 / R97-V11-P1-03 — resume from checkpoint.
#
# Verifies the repository is where the checkpoint says it is, then reports
# every objective that is not finished. It never merges, never pushes,
# never resets, never cleans. Read-only apart from printing.
#
# R97-V11-P1-03: the old version printed one "HEAD" and compared it to one
# recorded SHA, which conflated four different commits that are legitimately
# different from each other:
#
#   Current Head       where the worktree is right now
#   Checkpoint Ancestor the SHA the gates were measured at
#   APK Source SHA     the SHA the recorded APK was built from
#   Review Head        the SHA an independent reviewer was asked to look at
#
# They drift apart by design: a checkpoint cannot record its own commit, the
# APK is built before the docs that cite it, and a review request points at a
# tree that later commits only comment on. Comparing all four to one value
# produced a warning on every normal resume, which trains the reader to ignore
# it. This version names each role and checks the RELATIONSHIP between them.
#
# Usage: scripts/resume_from_checkpoint.sh [--json]

set -u

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CHECKPOINT="$REPO_ROOT/.agent-state/CHECKPOINT.json"

if [ ! -f "$CHECKPOINT" ]; then
  echo "FAIL: no checkpoint at $CHECKPOINT" >&2
  exit 1
fi

json_get() {
  # $1 = dotted path, e.g. "pr.number"
  python3 - "$CHECKPOINT" "$1" <<'PY'
import json, sys
path = sys.argv[2].split('.')
node = json.load(open(sys.argv[1], encoding='utf-8'))
for key in path:
    if isinstance(node, list):
        node = node[int(key)]
    else:
        node = node.get(key) if isinstance(node, dict) else None
    if node is None:
        break
print('' if node is None else node)
PY
}

# Paths that do not change a shipped binary. A commit touching only these
# cannot invalidate a measured gate or an APK built from an earlier SHA.
STATE_PATHS='^(\.agent-state/|AUDIT_HANDOFF/|docs/|scripts/|SOURCE_PROVENANCE_MATRIX\.md|\.opencodereview/)'

count_source_changes() {
  # $1 = from, $2 = to
  git diff --name-only "$1..$2" 2>/dev/null | grep -vE "$STATE_PATHS" | wc -l | tr -d ' '
}

WANT_HEAD="$(json_get localHead)"
WANT_BRANCH="$(json_get branch)"
WANT_WORKTREE="$(json_get worktree)"
APK_SOURCE="$(json_get apk.sourceSha)"
REVIEW_HEAD="$(json_get reviewHead)"

cd "$REPO_ROOT" || exit 1
ACTUAL_HEAD="$(git rev-parse HEAD 2>/dev/null)"
ACTUAL_BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null)"
REMOTE_HEAD="$(git ls-remote origin "refs/heads/$ACTUAL_BRANCH" 2>/dev/null | cut -f1)"

STATUS=0

echo "=== checkpoint resume ==="
echo "worktree : $REPO_ROOT"
echo "expected : $WANT_WORKTREE"
echo "branch   : $ACTUAL_BRANCH (expected $WANT_BRANCH)"

echo
echo "=== the four SHAs (they are supposed to differ) ==="
printf '  %-20s %s\n' "current head"    "$ACTUAL_HEAD"
printf '  %-20s %s\n' "checkpoint gates" "${WANT_HEAD:-<unset>}"
printf '  %-20s %s\n' "apk source"      "${APK_SOURCE:-<unset>}"
printf '  %-20s %s\n' "review head"     "${REVIEW_HEAD:-<unset>}"

if [ -n "$REMOTE_HEAD" ]; then
  if [ "$REMOTE_HEAD" = "$ACTUAL_HEAD" ]; then
    printf '  %-20s %s (in sync)\n' "remote branch" "$REMOTE_HEAD"
  else
    printf '  %-20s %s (DIFFERS from local)\n' "remote branch" "$REMOTE_HEAD"
    echo "  -> local commits are not pushed, or the remote moved."
    STATUS=2
  fi
fi

# ---------------------------------------------------------------------------
# Relationship checks. Each SHA is judged against the current head by "how far
# ahead is it, and did any of that touch source" — never by exact equality.
# ---------------------------------------------------------------------------
check_ancestor() {
  # $1 = label, $2 = sha, $3 = what it invalidates if source changed
  local label="$1" sha="$2" what="$3"
  if [ -z "$sha" ]; then
    echo "  [$label] not recorded — nothing to check."
    return 0
  fi
  if [ "$sha" = "$ACTUAL_HEAD" ]; then
    echo "  [$label] is the current head."
    return 0
  fi
  if ! git merge-base --is-ancestor "$sha" "$ACTUAL_HEAD" 2>/dev/null; then
    echo "  [$label] FAIL: $sha is not an ancestor of HEAD."
    echo "           History was rewritten, or this is the wrong worktree."
    STATUS=3
    return 3
  fi
  local ahead src
  ahead="$(git rev-list --count "$sha..$ACTUAL_HEAD")"
  src="$(count_source_changes "$sha" "$ACTUAL_HEAD")"
  if [ "$src" = "0" ]; then
    echo "  [$label] $ahead commit(s) behind head; none touched source."
    echo "           $what still describes this tree."
  else
    echo "  [$label] $ahead commit(s) behind head; $src source file(s) changed."
    echo "           $what describes $sha, NOT this tree — re-measure before citing."
  fi
  return 0
}

echo
echo "=== relationship to current head ==="
check_ancestor "checkpoint gates" "$WANT_HEAD" "The recorded gates"
check_ancestor "apk source"       "$APK_SOURCE" "The recorded APK hash"
check_ancestor "review head"      "$REVIEW_HEAD" "The review request"

DIRTY="$(git status --porcelain=v1 -uall | wc -l | tr -d ' ')"
echo
echo "dirty entries: $DIRTY"

echo
echo "=== gates recorded at checkpoint ==="
for k in jvmTests jvmClasses lint native assembleDebug instrumentation; do
  printf '  %-16s %s\n' "$k" "$(json_get "gates.$k")"
done

echo
echo "=== objectives ==="
python3 - "$CHECKPOINT" <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding='utf-8'))
objectives = d.get('openObjectives', [])
incomplete = [o for o in objectives if o.get('state') != 'DONE']
print(f"  {len(objectives)} recorded, {len(objectives) - len(incomplete)} DONE")
if incomplete:
    print()
for o in incomplete:
    print(f"  [{o.get('state','?'):<18}] {o.get('id','?'):<18} {o.get('title','')}")
    # A hand-written checkpoint drifts: some entries carry 'next', some 'note'.
    # Printing a KeyError instead of the objective is worse than printing
    # whatever detail the entry does have.
    detail = o.get('next') or o.get('note') or o.get('evidence') or ''
    if detail:
        print(f"      next: {detail}")
PY

echo
echo "=== external blockers ==="
python3 - "$CHECKPOINT" <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding='utf-8'))
for b in d.get('externalBlockers', []):
    print(f"  - {b}")
PY

echo
echo "=== next exact action ==="
echo "  $(json_get nextExactAction)"

echo
echo "=== invariants (never do these) ==="
python3 - "$CHECKPOINT" <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding='utf-8'))
for i in d.get('invariants', []):
    print(f"  - {i}")
PY

exit $STATUS
