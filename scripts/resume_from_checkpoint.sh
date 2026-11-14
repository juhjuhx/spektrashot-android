#!/usr/bin/env bash
# R97-REC-03 — resume from checkpoint.
#
# Verifies the repository is where the checkpoint says it is, then reports
# every objective that is not finished. It never merges, never pushes,
# never resets, never cleans. Read-only apart from printing.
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

WANT_HEAD="$(json_get localHead)"
WANT_BRANCH="$(json_get branch)"
WANT_WORKTREE="$(json_get worktree)"

cd "$REPO_ROOT" || exit 1
ACTUAL_HEAD="$(git rev-parse HEAD 2>/dev/null)"
ACTUAL_BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null)"

STATUS=0

echo "=== checkpoint resume ==="
echo "worktree : $REPO_ROOT"
echo "expected : $WANT_WORKTREE"
echo "branch   : $ACTUAL_BRANCH (expected $WANT_BRANCH)"
echo "HEAD     : $ACTUAL_HEAD"

if [ "$ACTUAL_HEAD" = "$WANT_HEAD" ]; then
  echo "OK: HEAD matches checkpoint exactly."
elif git merge-base --is-ancestor "$WANT_HEAD" "$ACTUAL_HEAD" 2>/dev/null; then
  AHEAD="$(git rev-list --count "$WANT_HEAD..$ACTUAL_HEAD")"
  SRC_CHANGED="$(git diff --name-only "$WANT_HEAD..$ACTUAL_HEAD" \
    | grep -vE '^(\.agent-state/|AUDIT_HANDOFF/|docs/|scripts/|SOURCE_PROVENANCE_MATRIX\.md)' \
    | wc -l | tr -d ' ')"
  if [ "$AHEAD" = "1" ] && [ "$SRC_CHANGED" = "0" ]; then
    echo "OK: one commit ahead, and it touched only state/docs."
    echo "    That is the checkpoint's own commit — a checkpoint cannot record"
    echo "    its own SHA. The recorded gates still describe this tree."
  else
    echo "OK: checkpoint is an ancestor of HEAD — $AHEAD commit(s) landed since it was written."
    if [ "$SRC_CHANGED" = "0" ]; then
      echo "    None of them touched source, so the recorded gates still apply."
    else
      echo "    $SRC_CHANGED source file(s) changed. The recorded gates describe"
      echo "    $WANT_HEAD, not this tree — re-run them before citing them."
    fi
  fi
else
  echo "FAIL: HEAD is not the checkpoint and does not descend from it."
  echo "      You are in the wrong worktree, or history was rewritten."
  STATUS=3
fi

if [ "$ACTUAL_BRANCH" != "$WANT_BRANCH" ]; then
  echo "WARN: branch differs from checkpoint."
  STATUS=2
fi

DIRTY="$(git status --porcelain=v1 -uall | wc -l | tr -d ' ')"
echo "dirty entries: $DIRTY"

echo
echo "=== gates recorded at checkpoint ==="
for k in jvmTests lint native assembleDebug instrumentation; do
  printf '  %-16s %s\n' "$k" "$(json_get "gates.$k")"
done

echo
echo "=== objectives ==="
python3 - "$CHECKPOINT" <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding='utf-8'))
for o in d.get('openObjectives', []):
    print(f"  [{o['state']:<18}] {o['id']:<18} {o['title']}")
    print(f"      next: {o['next']}")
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
