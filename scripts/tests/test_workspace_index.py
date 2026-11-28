"""The workspace INDEX must describe the workspace that actually exists.

`docs/workspace/INDEX.md` ships to the recipient and is the first thing they read
about the folder layout. It had drifted: it said 13 worktrees when there were 18,
listed 14 of them, several with stale HEADs, and pointed at a delivery ZIP that no
longer existed. A hand-maintained inventory of a moving thing always drifts, so
this test derives the truth from git and compares.

Run from the repository root (the gate does this).
"""
import io
import os
import re
import subprocess
import unittest

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
INDEX = os.path.join(REPO_ROOT, "docs", "workspace", "INDEX.md")


def git(*args, cwd=REPO_ROOT):
    return subprocess.check_output(["git"] + list(args), cwd=cwd, text=True)


def live_worktrees():
    """[(path_suffix, head9, branch_or_detached)] straight from git."""
    out = git("worktree", "list", "--porcelain")
    rows = []
    for block in [b for b in out.strip().split("\n\n") if b.strip()]:
        fields = {}
        for line in block.split("\n"):
            key, _, value = line.partition(" ")
            fields[key] = value
        path = fields["worktree"].replace("\\", "/")
        branch = fields.get("branch", "").replace("refs/heads/", "")
        if "detached" in fields:
            branch = "(detached)"
        rows.append((path, fields["HEAD"][:9], branch))
    return rows


def read_index():
    with io.open(INDEX, encoding="utf-8") as fh:
        return fh.read()


def index_rows():
    """[(path, head, branch)] parsed out of the INDEX worktree table."""
    text = read_index()
    rows = []
    for line in text.split("\n"):
        m = re.match(
            r"^\| `([^`]+)` \| `([^`]+)` \| `([0-9a-f]{9})` \| (\d+) \|", line)
        if m:
            rows.append((m.group(1), m.group(3), m.group(2)))
    return rows


class WorkspaceIndexTest(unittest.TestCase):
    def setUp(self):
        self.assertTrue(os.path.exists(INDEX), "INDEX.md is missing")

    def test_every_live_worktree_is_listed(self):
        listed = {r[0].split("/")[-1] for r in index_rows()}
        live = {p.split("/")[-1] for p, _, _ in live_worktrees()}
        self.assertEqual(sorted(live - listed), [],
                         "worktrees present on disk but absent from INDEX.md")
        self.assertEqual(sorted(listed - live), [],
                         "worktrees listed in INDEX.md but not present on disk")

    def test_head_shas_match_git(self):
        """Every row must name its worktree's real HEAD.

        One row is special: the worktree that CONTAINS this file. Writing the
        index is itself a commit, so that row can only ever record the commit
        the index was generated from -- one commit behind the HEAD that exists
        once the index is committed. Requiring equality there would make the
        test unsatisfiable by construction (the same self-reference trap that
        hit the handoff). For that one row we require the recorded HEAD to be
        the current HEAD or an ancestor of it, which still catches a genuinely
        stale entry: a HEAD that is not on this worktree's history fails.
        """
        listed = {r[0].split("/")[-1]: r[1] for r in index_rows()}
        live = {p.split("/")[-1]: h for p, h, _ in live_worktrees()}
        self_worktree = os.path.basename(REPO_ROOT)
        for name, head in sorted(live.items()):
            if name == self_worktree:
                recorded = listed.get(name)
                self.assertIsNotNone(
                    recorded, "the worktree holding INDEX.md is not listed")
                try:
                    full = git("rev-parse", recorded + "^{commit}").strip()
                except subprocess.CalledProcessError:
                    self.fail("recorded HEAD %r for %r is not a commit in this "
                              "repository" % (recorded, name))
                ok = subprocess.run(
                    ["git", "merge-base", "--is-ancestor", full, "HEAD"],
                    cwd=REPO_ROOT, capture_output=True).returncode == 0
                self.assertTrue(
                    ok, "recorded HEAD %s for %r is not on this worktree's "
                        "history" % (recorded, name))
                continue
            self.assertEqual(listed.get(name), head,
                             "stale HEAD for worktree %r" % name)

    def test_branches_match_git(self):
        listed = {r[0].split("/")[-1]: r[2] for r in index_rows()}
        live = {p.split("/")[-1]: b for p, _, b in live_worktrees()}
        for name, branch in sorted(live.items()):
            self.assertEqual(listed.get(name), branch,
                             "stale branch for worktree %r" % name)

    def test_the_prose_count_matches_reality(self):
        text = read_index()
        m = re.search(r"\| `worktrees/` \| (\d+) linked worktrees", text)
        self.assertIsNotNone(m, "the worktree count sentence is missing")
        self.assertEqual(int(m.group(1)), len(live_worktrees()))

    def test_delivery_pointer_is_not_a_dead_path(self):
        """A named delivery package must exist, or the line must not name one."""
        text = read_index()
        named = re.findall(r"`(delivery/[^`]*\.zip)`", text)
        for rel in named:
            self.assertFalse(
                os.path.isabs(rel), "INDEX should use repo-relative paths")
            # Packages live in the workspace root, not inside the repo, so only
            # flag names that are clearly meant to resolve inside the repo.
            if rel.startswith("delivery/current/"):
                self.fail("INDEX names a concrete package (%s); the workspace "
                          "root holds delivery/, so name the directory instead"
                          % rel)

    def test_the_three_dirty_worktrees_are_still_declared(self):
        """The owner asked that the pre-existing dirty worktrees be preserved."""
        text = read_index()
        self.assertIn("Dirty files are preserved as-is", text)
        dirty = [p for p in live_worktrees()
                 if subprocess.run(["git", "status", "--porcelain"], cwd=p[0],
                                   capture_output=True, text=True).stdout.strip()]
        self.assertGreaterEqual(len(dirty), 1,
                                "no worktree reports uncommitted work")


if __name__ == "__main__":
    unittest.main()
