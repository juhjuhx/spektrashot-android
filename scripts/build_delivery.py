#!/usr/bin/env python3
"""Build (or verify) the SpektraShot delivery package reproducibly.

The package is a function of (review anchor, gate receipt), never of memory.

    python3 scripts/build_delivery.py --out D:/out/SpektraShot-V21
    python3 scripts/build_delivery.py --check D:/out/SpektraShot-V21

--check re-derives every file from git objects and the certified receipt. It
does not trust the package's own SHA256SUMS: a tampered package could carry a
matching tampered sums file. It verifies the source archive member-by-member
(path, type, mode, symlink target and blob digest), rejects extra/duplicate/
unsafe members, and rejects any file in the package that is not in the expected
inventory. No arbitrary --out directory is ever deleted.
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile

# Files copied verbatim out of the review anchor. Paths are repo-relative.
COPY_MAP = {
    "engineering": [
        "docs/BUILDING.md",
        "docs/ARCHITECTURE.md",
        "docs/release/BUILD_INSTRUCTIONS.md",
        "docs/release/ci.yml.ready",
        "docs/release/CI_WORKFLOW_READY.patch",
        "docs/release/V20_PRODUCT_ACCEPTANCE.md",
        "docs/release/V21_DELIVERY_ACCEPTANCE.md",
        "docs/reports/V21_ENGINEERING_REPORT.md",
        "docs/handoff/CLAUDE_TO_ASTRA_V20.md",
        "docs/reviews/R99A_BUILD_GOAL.md",
        "docs/reviews/R99A_ARCHITECTURE.md",
        "requirements-assets.txt",
    ],
    "licenses": [
        "LICENSE",
        "THIRD_PARTY_NOTICES.md",
        "SBOM.cdx.json",
        "docs/release/CUSTOMER_LICENSE_NOTICE.md",
    ],
    "customer": [
        "docs/customer/USER_GUIDE.md",
        "docs/customer/SUPPORTED_DEVICES.md",
        "docs/customer/KNOWN_LIMITATIONS.md",
        "docs/customer/UPDATE_AND_RECOVERY.md",
        "docs/release/CUSTOMER_LICENSE_NOTICE.md",
    ],
    "signing": [
        "signing/SIGNING_GUIDE.md",
        "signing/sign.sh",
        "signing/verify.sh",
        "signing/signing-config.example",
    ],
    "release": [
        "docs/release/RELEASE_NOTES.md",
    ],
    "workspace": [
        "docs/workspace/WORKSPACE_README.md",
        "docs/workspace/INDEX.md",
        "docs/workspace/FOLDER_TREE.txt",
        "docs/workspace/WORKTREE_MANIFEST_V21.json",
        "docs/workspace/MIGRATION_LEDGER_V21.json",
        "docs/workspace/RELOCATION_ROLLBACK.md",
    ],
}

RENAME = {
    "docs/customer/USER_GUIDE.md": "USER_GUIDE.md",
    "docs/customer/SUPPORTED_DEVICES.md": "SUPPORTED_DEVICES.md",
    "docs/customer/KNOWN_LIMITATIONS.md": "KNOWN_LIMITATIONS.md",
    "docs/customer/UPDATE_AND_RECOVERY.md": "UPDATE_AND_RECOVERY.md",
    "docs/release/CUSTOMER_LICENSE_NOTICE.md": "CUSTOMER_LICENSE_NOTICE.md",
    "docs/workspace/WORKSPACE_README.md": "README.md",
    "docs/release/BUILD_INSTRUCTIONS.md": "BUILD_INSTRUCTIONS.md",
    "docs/release/ci.yml.ready": "ci.yml.ready",
    "docs/release/CI_WORKFLOW_READY.patch": "CI_WORKFLOW_READY.patch",
    "docs/release/V20_PRODUCT_ACCEPTANCE.md": "PRODUCT_ACCEPTANCE.md",
    "docs/reports/V21_ENGINEERING_REPORT.md": "V21_ENGINEERING_REPORT.md",
    "docs/handoff/CLAUDE_TO_ASTRA_V20.md": "CLAUDE_TO_ASTRA_V20.md",
}

# kind -> (package path, build output path, manifest that certifies it)
APK_SPECS = {
    "release": (
        "app/release-candidate-UNSIGNED_SIGNING_READY.apk",
        "app/build/outputs/apk/release/app-release-unsigned.apk",
        None,  # certified by the gate receipt's apkSummary
    ),
    "internalqa": (
        "app/internal-qa-INTERNAL_TEST_ONLY.apk",
        "app/build/outputs/apk/internalQa/app-internalQa.apk",
        "INTERNAL_QA_MANIFEST.json",
    ),
}

# Documentation/evidence copied from the review anchor, with its package path.
SINGLE_FILES = [
    ("source/README.md", "docs/release/SOURCE_README.md"),
    ("START_HERE.md", "docs/release/DELIVERY_START_HERE.md"),
    ("release/GATE_RECEIPT_OF_RECORD.json", ".agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json"),
    ("release/RELEASE_MANIFEST.json", "RELEASE_MANIFEST.json"),
    ("release/INTERNAL_QA_MANIFEST.json", "INTERNAL_QA_MANIFEST.json"),
    ("NEXT_AGENT_HANDOFF.json", ".agent-state/NEXT_AGENT_HANDOFF_V21FC.json"),
]

# Raw run evidence, copied from disk rather than from git.
#
# These are the primary records behind the gate receipt: the gate log, the JUnit
# XML the test counts are actually parsed from, and the lint report. They are
# gitignored (they are build output), so a git-only package could never contain
# them -- which is how earlier deliveries ended up with a summary that had no
# evidence behind it. Copying them from disk is the only way to ship them, so
# each one is hashed into the package's own SHA256SUMS like any other file.
EVIDENCE_SPECS = [
    ("evidence/gate.log", ".agent-state/logs/{log}"),
    ("evidence/lint-results-debug.txt", "app/build/reports/lint-results-debug.txt"),
    ("evidence/lint-results-debug.xml", "app/build/reports/lint-results-debug.xml"),
]

SUMS_REL = "release/SHA256SUMS"
ARCHIVE_REL = "source/corresponding-source.tar.gz"

# Everything that actually affects built application bytes. Tests, gate output
# and delivery documentation are deliberately excluded: they do not change the
# APK, and a receipt may legitimately postdate the code it certifies.
BUILD_INPUT_PATHS = [
    "app",
    "gradle",
    "settings.gradle.kts",
    "build.gradle.kts",
    "gradle.properties",
    "version.properties",
    "CMakeLists.txt",
]

RECEIPT_REL = ".agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json"

COMMIT_RE = re.compile(r"^[0-9a-f]{40}$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")


class DeliveryError(ValueError):
    """A deterministic, user-facing packaging failure."""


def _run(argv: list[str], cwd: str | None = None) -> bytes:
    p = subprocess.run(argv, cwd=cwd, capture_output=True)
    if p.returncode != 0:
        err = p.stderr.decode("utf-8", "replace").strip()
        raise DeliveryError(f"command failed ({p.returncode}): {' '.join(argv)}: {err}")
    return p.stdout


def _git_cwd() -> str:
    """Repository containing the current directory (not cached: tests use fresh repos)."""
    p = subprocess.run(["git", "rev-parse", "--show-toplevel"], capture_output=True)
    if p.returncode != 0:
        raise DeliveryError("not inside a git repository")
    return p.stdout.decode("utf-8", "replace").strip()


def _git(args: list[str], cwd: str | None = None) -> bytes:
    return _run(["git", *args], cwd=cwd or _git_cwd())


def sh(cmd: str, cwd: str | None = None) -> str:
    """Compatibility helper. Git operations use argv exclusively (no shell)."""
    p = subprocess.run(cmd, shell=True, cwd=cwd, capture_output=True)
    if p.returncode != 0:
        sys.stderr.write(p.stderr.decode("utf-8", "replace"))
        raise DeliveryError(f"command failed ({p.returncode}): {cmd}")
    return p.stdout.decode("utf-8", "replace").strip()


def repo_root() -> str:
    return _git_cwd()


def _validate_commit(commit: str) -> str:
    if not COMMIT_RE.fullmatch(commit or ""):
        raise DeliveryError(f"invalid commit id: {commit!r}")
    return commit


def _safe_repo_path(path: str) -> bool:
    if not path or "\0" in path or path.startswith("/") or "\\" in path:
        return False
    if re.match(r"^[A-Za-z]:", path):
        return False
    return not re.search(r"(^|/)\.\.(/|$)", path)


def _validate_repo_path(path: str) -> str:
    if not _safe_repo_path(path):
        raise DeliveryError(f"unsafe repository path: {path!r}")
    return path


def blob_at(commit: str, path: str) -> bytes:
    """Read a file exactly as committed, never as it sits in the working tree."""
    _validate_commit(commit)
    _validate_repo_path(path)
    return _git(["show", f"{commit}:{path}"])


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _file_bytes(path: str) -> bytes:
    with open(path, "rb") as fh:
        return fh.read()


def _file_sha256(path: str) -> str:
    return sha256(_file_bytes(path))


def git_blob_oid(data: bytes) -> str:
    """Object id git assigns to blob bytes: sha1('blob <len>\\0' + data)."""
    return hashlib.sha1(b"blob " + str(len(data)).encode("ascii") + b"\0" + data).hexdigest()


def _tree_identity(commit: str, paths: list[str]) -> tuple[tuple[str, str | None], ...]:
    """Identity of every real build input at a commit, using object ids."""
    _validate_commit(commit)
    result = []
    for path in paths:
        _validate_repo_path(path)
        p = subprocess.run(
            ["git", "rev-parse", f"{commit}:{path}"], capture_output=True
        )
        oid = p.stdout.decode("utf-8", "replace").strip() if p.returncode == 0 else None
        result.append((path, oid))
    return tuple(result)


def product_code_identical(a: str, b: str) -> bool:
    """True when both commits have identical application build inputs."""
    return _tree_identity(_validate_commit(a), BUILD_INPUT_PATHS) == _tree_identity(
        _validate_commit(b), BUILD_INPUT_PATHS
    )


def resolve_receipt(commit: str) -> dict:
    """A receipt describes a build of product code, not of adjacent docs.

    Requiring receipt.sourceSha == commit would be unsatisfiable: committing the
    refreshed receipt changes HEAD, so it can never name the commit containing
    it. Require instead that the receipt is green and that the product code at
    its build commit equals the product code at the review anchor.
    """
    receipt = json.loads(blob_at(commit, RECEIPT_REL))
    if receipt.get("exitCode") != 0:
        raise DeliveryError(f"receipt of record is red (exitCode={receipt.get('exitCode')})")
    built = receipt.get("sourceSha", "")
    if not COMMIT_RE.fullmatch(built or ""):
        raise DeliveryError("receipt has no valid sourceSha build anchor")
    if built != commit and not product_code_identical(built, commit):
        raise DeliveryError(
            f"receipt describes {built[:12]} whose build inputs differ from {commit[:12]}; "
            "re-run the gate at this commit"
        )
    return receipt


def _git_tree_entries(commit: str) -> tuple[dict[str, tuple[str, str, str]], set[str]]:
    """path -> (mode, type, blob oid), plus implicit directory paths."""
    raw = _git(["ls-tree", "-r", "-z", commit])
    entries: dict[str, tuple[str, str, str]] = {}
    dirs: set[str] = set()
    for rec in raw.split(b"\0"):
        if not rec:
            continue
        meta, sep, path_b = rec.partition(b"\t")
        if not sep or not path_b:
            raise DeliveryError(f"malformed git ls-tree record at {commit}")
        parts = meta.split()
        if len(parts) != 3:
            raise DeliveryError(f"malformed git ls-tree metadata at {commit}")
        path = path_b.decode("utf-8")
        if not _safe_repo_path(path) or path in entries:
            raise DeliveryError(f"unsafe or duplicate git tree path: {path!r}")
        mode, typ, oid = (x.decode("ascii") for x in parts)
        entries[path] = (mode, typ, oid)
        components = path.split("/")
        for i in range(1, len(components)):
            dirs.add("/".join(components[:i]))
    return entries, dirs


def certified_apk_sha(commit: str, receipt: dict, kind: str) -> str | None:
    """What SHA the committed evidence says this artifact must have."""
    _, _, manifest = APK_SPECS[kind]
    value = (
        receipt.get("apkSummary", {}).get("sha256")
        if manifest is None
        else json.loads(blob_at(commit, manifest)).get("apk", {}).get("sha256")
    )
    if value is not None and not SHA256_RE.fullmatch(value or ""):
        raise DeliveryError(f"{kind}: missing or malformed certified SHA-256")
    return value


def apk_bytes(commit: str, receipt: dict, kind: str) -> bytes:
    """Take the APK only when it is still the certified build."""
    _, rel, _ = APK_SPECS[kind]
    _validate_repo_path(rel)
    path = os.path.join(repo_root(), rel)
    if not os.path.isfile(path):
        raise DeliveryError(f"required {kind} APK is missing at {rel}; rebuild that variant")
    data = _file_bytes(path)
    certified = certified_apk_sha(commit, receipt, kind)
    if not certified:
        raise DeliveryError(f"{kind} APK has no certified SHA-256; refusing to package it")
    if sha256(data) != certified:
        raise DeliveryError(
            f"{kind} APK on disk is not the certified build ({rel}); rebuild that variant"
        )
    return data


EVIDENCE_MANIFEST_REL = "evidence/EVIDENCE_MANIFEST.json"

# Screenshots and uiautomator dumps from the Adaptive-UI sweep, when present.
ADAPTIVE_EVIDENCE_REL = ".agent-state/evidence/adaptive"


def copy_evidence(root: str, receipt: dict) -> None:
    """Copy the raw run evidence this receipt summarises, plus a digest manifest.

    The gate log and JUnit XML are gitignored build output, so they can only come
    from disk. That makes them non-reproducible by `git archive`, which is why
    they get their own manifest: `check()` verifies each file against the digest
    recorded here rather than against whatever happens to be on disk now. A later
    `--check` of an archived package therefore stays valid even after the
    developer rebuilds and overwrites the originals.
    """
    entries = []
    for dest, template in EVIDENCE_SPECS:
        src_rel = template.format(log=_gate_log_name(receipt))
        src = os.path.join(repo_root(), *src_rel.split("/"))
        if not os.path.isfile(src):
            raise DeliveryError(
                f"raw evidence missing: {src_rel}. The package must not ship a "
                "summary with no evidence behind it; re-run the gate that produces it")
        full = os.path.join(root, *dest.split("/"))
        os.makedirs(os.path.dirname(full), exist_ok=True)
        shutil.copyfile(src, full)
        entries.append({
            "path": dest,
            "source": src_rel,
            "sha256": _file_sha256(full),
            "size": os.path.getsize(full),
        })

    # JUnit XML: every test result the gate parsed, one entry per class.
    junit_dir = os.path.join(repo_root(), "app", "build", "test-results",
                             "testDebugUnitTest")
    junit_entries = []
    if os.path.isdir(junit_dir):
        for name in sorted(os.listdir(junit_dir)):
            if not (name.startswith("TEST-") and name.endswith(".xml")):
                continue
            src = os.path.join(junit_dir, name)
            dest = "evidence/junit/" + name
            full = os.path.join(root, *dest.split("/"))
            os.makedirs(os.path.dirname(full), exist_ok=True)
            shutil.copyfile(src, full)
            junit_entries.append({
                "path": dest,
                "sha256": _file_sha256(full),
                "size": os.path.getsize(src),
            })
    if not junit_entries:
        raise DeliveryError(
            "no JUnit XML found under app/build/test-results/testDebugUnitTest; "
            "the package must carry the results the test counts came from")

    # Adaptive-UI sweep: screenshots and view-hierarchy dumps from the run
    # recorded in V21_DELIVERY_ACCEPTANCE.md. Optional on purpose -- a package
    # built before that sweep existed should not fail -- but when the directory
    # is present it ships whole, because the acceptance record points a reviewer
    # at these files by name and a dangling pointer is worse than no pointer.
    adaptive_dir = os.path.join(repo_root(), ADAPTIVE_EVIDENCE_REL)
    adaptive_entries = []
    if os.path.isdir(adaptive_dir):
        for name in sorted(os.listdir(adaptive_dir)):
            src = os.path.join(adaptive_dir, name)
            if not os.path.isfile(src):
                continue
            dest = "evidence/adaptive/" + name
            full = os.path.join(root, *dest.split("/"))
            os.makedirs(os.path.dirname(full), exist_ok=True)
            shutil.copyfile(src, full)
            adaptive_entries.append({
                "path": dest,
                "sha256": _file_sha256(full),
                "size": os.path.getsize(src),
            })

    manifest = {
        "schemaVersion": 1,
        "note": (
            "Raw evidence behind the gate receipt. Digests are of the copies in "
            "this package, so a later --check stays valid even after the build "
            "directory is regenerated."
        ),
        "receiptSourceSha": receipt.get("sourceSha"),
        "files": entries,
        "junit": junit_entries,
        "adaptive": adaptive_entries,
    }
    path = os.path.join(root, *EVIDENCE_MANIFEST_REL.split("/"))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with io.open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(json.dumps(manifest, indent=2) + "\n")


def _gate_log_name(receipt: dict) -> str:
    """The gate log this receipt summarises.

    Read from `receipt.gateLog`, not derived. The receipt's `timestamp` is written
    at the END of the run while the log is named at the START, so deriving the name
    from the timestamp is wrong by however long the gates took -- it looked correct
    only because a 15-minute run keeps the same date.
    """
    name = receipt.get("gateLog")
    if not name:
        raise DeliveryError(
            "the receipt does not name its gate log; re-run the gate with a "
            "ci-local.sh that records `gateLog`")
    return name


def write_sums(root: str) -> None:
    """LF endings, explicitly: a CRLF sums file fails `sha256sum -c`."""
    lines = []
    for dirpath, _, filenames in os.walk(root):
        for name in sorted(filenames):
            full = os.path.join(dirpath, name)
            rel = os.path.relpath(full, root).replace("\\", "/")
            if rel == SUMS_REL:
                continue
            lines.append(f"{_file_sha256(full)}  {rel}")
    lines.sort(key=lambda line: line.split("  ", 1)[1])
    with io.open(os.path.join(root, SUMS_REL), "w", encoding="utf-8", newline="\n") as fh:
        fh.write("\n".join(lines) + "\n")


def _populate(staging: str, commit: str, receipt: dict) -> None:
    for group, paths in COPY_MAP.items():
        os.makedirs(os.path.join(staging, group), exist_ok=True)
        for src in paths:
            data = blob_at(commit, src)
            name = RENAME.get(src, os.path.basename(src))
            with open(os.path.join(staging, group, name), "wb") as fh:
                fh.write(data)

    os.makedirs(os.path.join(staging, "source"), exist_ok=True)
    source_archive(commit, os.path.join(staging, ARCHIVE_REL))
    for rel, src in SINGLE_FILES:
        full = os.path.join(staging, *rel.split("/"))
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "wb") as fh:
            fh.write(blob_at(commit, src))

    for kind, (name, _, _) in APK_SPECS.items():
        full = os.path.join(staging, *name.split("/"))
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "wb") as fh:
            fh.write(apk_bytes(commit, receipt, kind))

    copy_evidence(staging, receipt)
    write_sums(staging)


def source_archive(commit: str, out_path: str) -> None:
    """git archive, not a directory copy: no untracked/ignored build output."""
    _validate_commit(commit)
    raw = _git(["archive", "--format=tar", commit])
    with open(out_path, "wb") as fh:
        with gzip.GzipFile(fileobj=fh, mode="wb", compresslevel=9, mtime=0) as gz:
            gz.write(raw)


def build(out: str, commit: str) -> None:
    """Stage into a fresh private directory, verify, then publish atomically."""
    _validate_commit(commit)
    receipt = resolve_receipt(commit)
    out_abs = os.path.abspath(out)
    root_abs = os.path.abspath(repo_root())
    if out_abs == root_abs or out_abs.startswith(root_abs + os.sep):
        raise DeliveryError(f"refusing to build delivery inside the repository: {out_abs}")
    if os.path.exists(out_abs):
        if not os.path.isdir(out_abs):
            raise DeliveryError(f"output path is not a directory: {out_abs}")
        if os.listdir(out_abs):
            raise DeliveryError(f"refusing non-empty output directory (nothing removed): {out_abs}")
        os.rmdir(out_abs)  # empty by the check above; never recursive
    parent = os.path.dirname(out_abs)
    os.makedirs(parent, exist_ok=True)
    staging = tempfile.mkdtemp(prefix=".spektra-delivery-", dir=parent)
    try:
        _populate(staging, commit, receipt)
        if check(staging, commit) != 0:
            raise DeliveryError("staged delivery failed its own verification")
        os.replace(staging, out_abs)
    except BaseException:
        shutil.rmtree(staging, ignore_errors=True)
        raise


def _check_file(root: str, rel: str, expected: bytes, problems: list[str]) -> None:
    full = os.path.join(root, *rel.split("/"))
    if not os.path.isfile(full):
        problems.append(f"missing {rel}")
        return
    if _file_bytes(full) != expected:
        problems.append(f"{rel} differs from the certified git content")


def _check_source_archive(root: str, commit: str, problems: list[str]) -> None:
    full = os.path.join(root, *ARCHIVE_REL.split("/"))
    if not os.path.isfile(full):
        problems.append(f"missing {ARCHIVE_REL}")
        return
    expected, expected_dirs = _git_tree_entries(commit)
    try:
        tf = tarfile.open(full, "r:gz")
    except (OSError, tarfile.TarError) as exc:
        problems.append(f"{ARCHIVE_REL} is not a readable tar.gz: {exc}")
        return
    with tf:
        seen: set[str] = set()
        try:
            members = tf.getmembers()
        except tarfile.TarError as exc:
            problems.append(f"{ARCHIVE_REL} has a malformed member: {exc}")
            return
        for member in members:
            name = member.name[2:] if member.name.startswith("./") else member.name
            if name in seen:
                problems.append(f"{ARCHIVE_REL}: duplicate member {name}")
                continue
            seen.add(name)
            if not _safe_repo_path(name):
                problems.append(f"{ARCHIVE_REL}: unsafe member path {name!r}")
                continue
            if member.isdir():
                if name not in expected_dirs:
                    problems.append(f"{ARCHIVE_REL}: unexpected directory {name}")
                continue
            if name not in expected:
                problems.append(f"{ARCHIVE_REL}: unexpected member {name}")
                continue
            mode, typ, oid = expected[name]
            if member.issym():
                if mode != "120000" or typ != "blob":
                    problems.append(f"{ARCHIVE_REL}: {name} is not a git symlink")
                elif member.linkname.encode("utf-8") != _git(["cat-file", "blob", oid]).rstrip(b"\n"):
                    problems.append(f"{ARCHIVE_REL}: {name} symlink target differs from git")
            elif member.isfile():
                if typ != "blob" or mode not in ("100644", "100755"):
                    problems.append(f"{ARCHIVE_REL}: {name} is not a regular git blob")
                    continue
                # Git tracks only the executable bit; `git archive` honours the
                # host umask for the rest (0664 is common on Windows). Compare
                # the executable bit, not the full POSIX mode.
                want_exec = mode == "100755"
                got_exec = bool(member.mode & 0o111)
                if got_exec != want_exec:
                    problems.append(f"{ARCHIVE_REL}: {name} executable bit differs from git")
                data_stream = tf.extractfile(member)
                if data_stream is None or git_blob_oid(data_stream.read()) != oid:
                    problems.append(f"{ARCHIVE_REL}: {name} content differs from git blob")
            else:
                problems.append(f"{ARCHIVE_REL}: unsupported member type for {name}")
    missing = sorted(set(expected) - seen)
    if missing:
        problems.append(
            f"{ARCHIVE_REL}: {len(missing)} missing member(s), e.g. {missing[:5]}"
        )


def check(root: str, commit: str) -> int:
    _validate_commit(commit)
    receipt = resolve_receipt(commit)
    problems: list[str] = []
    expected_files: set[str] = set()

    for group, paths in COPY_MAP.items():
        for src in paths:
            name = RENAME.get(src, os.path.basename(src))
            rel = f"{group}/{name}"
            expected_files.add(rel)
            _check_file(root, rel, blob_at(commit, src), problems)

    for rel, src in SINGLE_FILES:
        expected_files.add(rel)
        _check_file(root, rel, blob_at(commit, src), problems)

    expected_files.add(ARCHIVE_REL)
    _check_source_archive(root, commit, problems)

    for kind, (name, _, _) in APK_SPECS.items():
        rel = name  # APK_SPECS package paths already include the app/ directory
        expected_files.add(rel)
        full = os.path.join(root, *rel.split("/"))
        certified = certified_apk_sha(commit, receipt, kind)
        if not os.path.isfile(full):
            problems.append(f"missing {rel}")
        elif not certified:
            problems.append(f"{rel} has no certified SHA-256")
        elif not _file_sha256(full) == certified:
            problems.append(f"{rel} is not the APK its receipt/manifest certifies")

    # Raw evidence: verified against the digests recorded in the package's own
    # manifest, not against the build directory. The originals are gitignored build
    # output, so they are the one part of the package that cannot be re-derived
    # from git -- which is exactly why the manifest must travel with them.
    expected_files.add(EVIDENCE_MANIFEST_REL)
    manifest_path = os.path.join(root, *EVIDENCE_MANIFEST_REL.split("/"))
    if not os.path.isfile(manifest_path):
        problems.append(f"missing {EVIDENCE_MANIFEST_REL} (raw evidence manifest)")
    else:
        try:
            ev = json.loads(_file_bytes(manifest_path).decode("utf-8"))
        except (ValueError, UnicodeDecodeError) as exc:
            problems.append(f"{EVIDENCE_MANIFEST_REL} is not valid JSON: {exc}")
            ev = None
        if ev is not None:
            for entry in (ev.get("files", []) + ev.get("junit", [])
                          + ev.get("adaptive", [])):
                rel = entry.get("path", "")
                expected_files.add(rel)
                full = os.path.join(root, *rel.split("/"))
                if not os.path.isfile(full):
                    problems.append(f"missing evidence file {rel}")
                elif _file_sha256(full) != entry.get("sha256"):
                    problems.append(f"evidence file {rel} does not match its recorded digest")
            if not ev.get("junit"):
                problems.append("the evidence manifest records no JUnit results")

    expected_files.add(SUMS_REL)
    sums_path = os.path.join(root, *SUMS_REL.split("/"))
    lines = []
    for rel in sorted(expected_files - {SUMS_REL}):
        full = os.path.join(root, *rel.split("/"))
        if os.path.isfile(full):
            lines.append(f"{_file_sha256(full)}  {rel}")
    expected_sums = "\n".join(lines) + "\n"
    if not os.path.isfile(sums_path):
        problems.append(f"missing {SUMS_REL}")
    else:
        data = _file_bytes(sums_path)
        if b"\r" in data:
            problems.append(f"{SUMS_REL} has CRLF line endings")
        if data.decode("utf-8", "replace") != expected_sums:
            problems.append(f"{SUMS_REL} does not match independently recomputed digests")

    actual: set[str] = set()
    for dirpath, _, filenames in os.walk(root):
        for filename in filenames:
            rel = os.path.relpath(os.path.join(dirpath, filename), root).replace("\\", "/")
            actual.add(rel)
    extras = sorted(actual - expected_files)
    if extras:
        problems.append(f"unexpected file(s) in package: {extras[:10]}")

    if problems:
        print(f"DELIVERY CHECK FAILED ({len(problems)} problem(s))")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(f"DELIVERY CHECK OK — package agrees with {commit[:12]} and its gate receipt")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", help="directory to build the package into")
    ap.add_argument("--check", metavar="DIR", help="verify an existing package")
    ap.add_argument("--commit", default="HEAD", help="review anchor (default HEAD)")
    args = ap.parse_args()

    commit = _git(["rev-parse", args.commit]).decode("utf-8", "replace").strip()
    _validate_commit(commit)
    if args.check:
        return check(args.check, commit)
    if not args.out:
        ap.error("either --out or --check is required")
    build(args.out, commit)
    print(f"built {args.out} from {commit[:12]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
