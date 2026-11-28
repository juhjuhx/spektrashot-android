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


def live_worktrees():
    rows = []
    out = git("worktree", "list", "--porcelain", cwd=REPO)
    for block in [b for b in out.strip().split("\n\n") if b.strip()]:
        fields = {}
        for line in block.split("\n"):
            key, _, value = line.partition(" ")
            fields[key] = value
        path = fields["worktree"].replace("\\", "/")
        dirty = subprocess.run(
            ["git", "status", "--porcelain"], cwd=path,
            capture_output=True, text=True).stdout.strip()
        rows.append({
            "path": path,
            "head": fields["HEAD"],
            "dirty_files": len([l for l in dirty.split("\n") if l.strip()]),
        })
    return rows


class WorkspaceHostValidationTest(unittest.TestCase):
    @unittest.skipIf(not os.path.exists(REGISTRY),
                     "registry snapshot not present")
    def test_registry_matches_live_workspace(self):
        registry = json.loads(io.open(REGISTRY, encoding="utf-8").read())
        rows = registry.get("worktrees", [])
        live = {r["path"]: r for r in live_worktrees()}
        by_path = {r["path"]: r for r in rows}
        missing = set(live) - set(by_path)
        extra = set(by_path) - set(live)
        mismatches = []
        for path, row in by_path.items():
            if path not in live:
                continue
            live_row = live[path]
            if row.get("head")[:9] != live_row["head"][:9]:
                mismatches.append(
                    "stale HEAD %s vs live %s" % (path, live_row["head"][:9]))
            if row.get("dirtyFileCount", 0) != live_row["dirty_files"]:
                mismatches.append(
                    "dirty mismatch %s: registry %d vs live %d" %
                    (path, row.get("dirtyFileCount", 0),
                     live_row["dirty_files"]))
        self.assertFalse(missing, "live worktrees absent from registry: %s"
                         % sorted(missing))
        self.assertFalse(extra, "registry rows not on disk: %s"
                         % sorted(extra))
        self.assertFalse(mismatches, "registry/live mismatches: %s"
                         % mismatches)


if __name__ == "__main__":
    unittest.main()
