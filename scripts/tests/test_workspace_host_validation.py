"""RG-R07-01 host validation: real workspace vs registry snapshot.

Compares `git worktree list --porcelain` + per-worktree `git status --porcelain`
against WORKTREE_REGISTRY_R06.json. Reports exact mismatches (missing row,
stale HEAD, wrong dirty flag) instead of asserting a developer-machine count.
"""
import io
import json
import os
import re
import subprocess
import unittest

SPECTRA_SHOT_ROOT = os.environ.get(
    "SPEKTRA_SHOT_ROOT", "D:/666/SpectraShot")
REPO = os.path.join(SPECTRA_SHOT_ROOT, "repo", "spektrashot-android")
REGISTRY = os.path.join(SPECTRA_SHOT_ROOT, "artifacts", "reviews",
                        "R06_workspace", "WORKTREE_REGISTRY_R06.json")


def git(*args, cwd):
    return subprocess.check_output(["git"] + list(args), cwd=cwd, text=True)


# Artifacts the gate itself writes on every run. They are committed (they are
# evidence), so a gate run necessarily leaves them modified in the tree. Counting
# them as "uncommitted work" makes the dirty check circular: the run that
# certifies a clean workspace is the run that dirties it, so the check could only
# pass before the gate did its job. That is not what the check is for -- it
# exists to catch a handoff claiming "0 uncommitted files" while a human's edits
# sit unsaved.
GATE_GENERATED = {
    "INTERNAL_QA_MANIFEST.json",
    "RELEASE_MANIFEST.json",
}


def _dirty_paths(path):
    """Tracked modifications, excluding artifacts this gate regenerates."""
    out = subprocess.run(
        ["git", "status", "--porcelain"], cwd=path,
        capture_output=True, text=True).stdout
    paths = []
    for line in out.split(chr(10)):
        if not line.strip():
            continue
        # porcelain v1: "XY <path>", with a rename shown as "old -> new"
        name = line[3:].strip()
        if " -> " in name:
            name = name.split(" -> ", 1)[1]
        name = name.strip('"').replace("\\", "/")
        if os.path.basename(name) in GATE_GENERATED:
            continue
        paths.append(name)
    return paths


def live_worktrees():
    rows = []
    out = git("worktree", "list", "--porcelain", cwd=REPO)
    for block in [b for b in out.strip().split(chr(10)+chr(10)) if b.strip()]:
        fields = {}
        for line in block.split(chr(10)):
            key, _, value = line.partition(" ")
            fields[key] = value
        path = fields["worktree"].replace("\\", "/")
        rows.append({
            "path": path,
            "head": fields["HEAD"],
            "dirty_files": len(_dirty_paths(path)),
        })
    return rows


class WorkspaceHostValidationTest(unittest.TestCase):
    @unittest.skipIf(not os.path.exists(REGISTRY),
                     "registry snapshot not present")
    def test_registry_describes_only_worktrees_that_exist(self):
        """The set of worktrees is structural truth; it must match exactly.

        This part can be asserted exactly: a worktree that appears or vanishes
        is a real change to the workspace layout, and a snapshot that disagrees
        is simply wrong.
        """
        registry = json.loads(io.open(REGISTRY, encoding="utf-8").read())
        rows = registry.get("worktrees", [])
        live = {r["path"]: r for r in live_worktrees()}
        by_path = {r["path"]: r for r in rows}
        self.assertFalse(set(live) - set(by_path),
                         "live worktrees absent from registry: %s"
                         % sorted(set(live) - set(by_path)))
        self.assertFalse(set(by_path) - set(live),
                         "registry rows not on disk: %s"
                         % sorted(set(by_path) - set(live)))

    @unittest.skipIf(not os.path.exists(REGISTRY),
                     "registry snapshot not present")
    def test_registry_heads_are_ancestors_of_live_heads(self):
        """A snapshot cannot predict commits made after it was taken.

        Asserting exact HEAD equality makes this test unsatisfiable for the very
        worktree that writes the snapshot: committing the file moves that HEAD,
        so the check fails on the commit that records the state. The same
        circularity is why `NEXT_AGENT_HANDOFF_V21FC.json` names its build SHA
        in an external receipt instead of inside itself.

        What *is* checkable is direction: the recorded HEAD must still be an
        ancestor of the live HEAD. Forward movement is expected and fine;
        history rewritten out from under the snapshot is not.
        """
        registry = json.loads(io.open(REGISTRY, encoding="utf-8").read())
        live = {r["path"]: r for r in live_worktrees()}
        rewritten = []
        for row in registry.get("worktrees", []):
            path = row["path"]
            recorded = row.get("head", "")
            if path not in live or not recorded or len(recorded) != 40:
                continue
            if recorded == live[path]["head"]:
                continue
            ancestor = subprocess.run(
                ["git", "merge-base", "--is-ancestor", recorded, live[path]["head"]],
                cwd=path, capture_output=True)
            if ancestor.returncode != 0:
                rewritten.append("%s: recorded %s is not an ancestor of live %s"
                                 % (path, recorded[:9], live[path]["head"][:9]))
        self.assertFalse(rewritten,
                         "registry HEADs no longer reachable from live worktrees: %s"
                         % rewritten)

    @unittest.skipIf(not os.path.exists(REGISTRY),
                     "registry snapshot not present")
    def test_registry_never_claims_clean_while_work_is_uncommitted(self):
        """The dangerous direction of drift is claiming a clean tree that is not.

        A handoff that says "0 uncommitted files" while files sit uncommitted
        tells the next agent its work is safe when it is not. The reverse --
        snapshot recorded dirt that has since been committed -- is normal and
        must not fail, or every cleanup breaks the suite.
        """
        registry = json.loads(io.open(REGISTRY, encoding="utf-8").read())
        live = {r["path"]: r for r in live_worktrees()}
        false_clean = []
        for row in registry.get("worktrees", []):
            path = row["path"]
            if path not in live:
                continue
            if row.get("dirtyFileCount", 0) == 0 and live[path]["dirty_files"] > 0:
                false_clean.append("%s: registry says clean, live has %d"
                                   % (path, live[path]["dirty_files"]))
        self.assertFalse(false_clean,
                         "registry claims a clean tree with uncommitted work: %s"
                         % false_clean)


if __name__ == "__main__":
    unittest.main()
