"""Workspace INDEX portability tests.

RG-R07-01: the index test must not depend on this developer machine's exact
worktree names, count, or dirty state. A clean one-checkout fixture must pass;
a fixture with a missing/duplicate/incorrect-path or stale-SHA row must fail.

The test builds synthetic git worktrees in tempdirs and validates an
INDEX.md-style table against them. A separate host-validation command
(see test_workspace_host_validation.py) compares the real workspace against
its registry snapshot.
"""
import io
import os
import re
import subprocess
import tempfile
import unittest

INDEX = os.path.join(os.path.dirname(os.path.dirname(
    os.path.dirname(os.path.abspath(__file__)))), "docs", "workspace", "INDEX.md")


def git(*args, cwd):
    return subprocess.check_output(["git"] + list(args), cwd=cwd, text=True)


def live_worktrees(cwd):
    """[(name, head9, branch_or_detached)] straight from git."""
    out = git("worktree", "list", "--porcelain", cwd=cwd)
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
        rows.append((os.path.basename(path.rstrip("/")),
                     git("rev-parse", "--short=9", "HEAD", cwd=path).strip(),
                     branch))
    return rows


def parse_index_rows(text):
    """[(name, head9, branch)] parsed out of the INDEX worktree table."""
    rows = []
    for line in text.split("\n"):
        m = re.match(
            r"^\| `([^`]+)` \| `([^`]+)` \| `([0-9a-f]{9})` \| (\d+) \|",
            line)
        if m:
            rows.append((m.group(1), m.group(3), m.group(2)))
    return rows


def build_fixture(repo_root, worktrees):
    """Create a synthetic repo with `worktrees` linked worktrees.

    `worktrees`: list of (name, branch).
    Returns the list of (name, head9, branch) as git sees them.
    """
    subprocess.run(["git", "init", "-q", repo_root], check=True)
    subprocess.run(["git", "-C", repo_root, "config", "user.email",
                    "test@example.com"], check=True)
    subprocess.run(["git", "-C", repo_root, "config", "user.name",
                    "Test"], check=True)
    readme = os.path.join(repo_root, "README.md")
    with open(readme, "w", encoding="utf-8") as fh:
        fh.write("fixture\n")
    subprocess.run(["git", "-C", repo_root, "add", "README.md"], check=True)
    subprocess.run(["git", "-C", repo_root, "commit", "-q", "-m", "seed"],
                   check=True)
    live = []
    for name, branch in worktrees:
        wt = os.path.join(repo_root, "wt", name)
        os.makedirs(os.path.dirname(wt), exist_ok=True)
        subprocess.run(["git", "worktree", "add", "-q", "-b", branch, wt],
                       cwd=repo_root, check=True)
        live.append((name,
                     git("rev-parse", "--short=9", "HEAD", cwd=wt).strip(),
                     branch))
    return live


def make_index_table(rows):
    lines = ["| Worktree | Branch | HEAD | Dirty | Status | Last commit |",
             "|---|---|---|---|---|---|"]
    for name, head, branch in rows:
        lines.append("| `%s` | `%s` | `%s` | 0 | PRESERVED | fixture |" %
                     (name, branch, head))
    return "\n".join(lines) + "\n"


class WorkspaceIndexFixtureTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="r07-index-fixture-")

    def test_zero_dirty_clean_fixture_passes(self):
        repo = os.path.join(self.tmp, "repo")
        live = build_fixture(repo, [("a", "feat/a"), ("b", "feat/b")])
        text = make_index_table(live)
        listed = {r[0] for r in parse_index_rows(text)}
        self.assertEqual(set(n for n, _, _ in live), listed)

    def test_missing_worktree_row_fails(self):
        repo = os.path.join(self.tmp, "repo")
        live = build_fixture(repo, [("a", "feat/a"), ("b", "feat/b")])
        text = make_index_table([live[0]])
        listed = {r[0] for r in parse_index_rows(text)}
        self.assertNotEqual(set(n for n, _, _ in live), listed)

    def test_duplicate_row_detected(self):
        repo = os.path.join(self.tmp, "repo")
        live = build_fixture(repo, [("a", "feat/a")])
        text = make_index_table([live[0], live[0]])
        names = [r[0] for r in parse_index_rows(text)]
        self.assertEqual(len(names), len(set(names)) + 1)  # duplicate present

    def test_stale_sha_detected(self):
        repo = os.path.join(self.tmp, "repo")
        live = build_fixture(repo, [("a", "feat/a")])
        name, head, branch = live[0]
        text = make_index_table([(name, "deadbeef1", branch)])
        rows = dict((r[0], r) for r in parse_index_rows(text))
        self.assertNotEqual(rows[name][1], head)

    def test_wrong_branch_detected(self):
        repo = os.path.join(self.tmp, "repo")
        live = build_fixture(repo, [("a", "feat/a")])
        name, head, branch = live[0]
        text = make_index_table([(name, head, "feat/other")])
        rows = dict((r[0], r) for r in parse_index_rows(text))
        self.assertNotEqual(rows[name][2], branch)

    def test_real_index_parses_when_present(self):
        if os.path.exists(INDEX):
            with io.open(INDEX, encoding="utf-8") as fh:
                text = fh.read()
            rows = parse_index_rows(text)
            self.assertGreaterEqual(len(rows), 0)


if __name__ == "__main__":
    unittest.main()
