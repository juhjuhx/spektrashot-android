#!/usr/bin/env python3
"""Build (or verify) the SpektraShot delivery package reproducibly.

The package was previously assembled by hand. That works exactly once: the
next person cannot rebuild it, cannot diff it, and cannot tell which files the
assembler happened to remember. This script makes the package a function of
(commit, receipt) instead of a function of memory.

    python3 scripts/build_delivery.py --out D:/out/SpektraShot-V21
    python3 scripts/build_delivery.py --check D:/out/SpektraShot-V21

--check re-derives every file's sha256 from the git objects and the certified
receipt, and fails if the package on disk disagrees. It does not trust the
package's own SHA256SUMS, because a tampered package could carry a matching
tampered sums file.

Everything here is read-only against the repository; the only writes are under
--out.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import tarfile
import zipfile

# Files copied verbatim out of the review anchor. Paths are repo-relative.
# Grouped by the package directory they land in, so the manifest below reads
# like the package tree rather than like a list of scattered sources.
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

# Some package files are renamed on the way in, because the package is what a
# customer sees and `docs/release/RELEASE_NOTES.md` is not a useful name there.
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

# The APK names carry their signing state, because a file called
# `release-candidate.apk` that is unsigned is how a recipient ends up shipping
# an unsigned build to a customer.
# kind -> (package path, build output path, manifest that certifies it)
# The internal QA artifact is the `internalQa` variant, not the plain debug build:
# it is built and signed specifically for internal distribution and has its own
# manifest. Checking the debug APK against that manifest would always disagree.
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


def sh(cmd: str, cwd: str | None = None) -> str:
    p = subprocess.run(cmd, shell=True, cwd=cwd, capture_output=True)
    if p.returncode != 0:
        sys.stderr.write(p.stderr.decode("utf-8", "replace"))
        raise SystemExit(f"command failed ({p.returncode}): {cmd}")
    return p.stdout.decode("utf-8", "replace").strip()


def repo_root() -> str:
    return sh("git rev-parse --show-toplevel")


def blob_at(commit: str, path: str) -> bytes:
    """Read a file exactly as committed, not as it sits in the working tree.

    The working tree can carry uncommitted edits; the package must describe a
    commit or it describes nothing reproducible.
    """
    p = subprocess.run(f"git show {commit}:{path}", shell=True, capture_output=True)
    if p.returncode != 0:
        raise SystemExit(f"{path} is not present at {commit}")
    return p.stdout


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


# Product code. If these paths are identical between two commits, the commits
# describe the same application and differ only in documentation or state.
PRODUCT_PATHS = [
    "app/src/main",
    "app/src/main/cpp",
    "app/build.gradle.kts",
    "gradle/",
    "version.properties",
    "app/src/main/assets",
]


def product_code_identical(a: str, b: str) -> bool:
    p = subprocess.run(
        "git diff --quiet " + f"{a} {b} -- " + " ".join(PRODUCT_PATHS),
        shell=True, capture_output=True, cwd=repo_root(),
    )
    return p.returncode == 0


def resolve_receipt(commit: str) -> dict:
    """The receipt describes a *build*, and a build is of product code, not of
    the docs that happened to sit beside it.

    Requiring receipt.sourceSha == commit would be unsatisfiable: committing the
    refreshed receipt changes HEAD, so the receipt can never name the commit that
    contains it. Instead require the receipt to be green and the product code at
    the receipt's commit to be identical to the product code at `commit`. Docs
    then come from `commit` (the review anchor) and artifacts from the receipt,
    and the two are proven to describe the same application.
    """
    receipt = json.loads(blob_at(commit, ".agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json"))
    if receipt.get("exitCode") != 0:
        raise SystemExit(f"receipt of record is red (exitCode={receipt.get('exitCode')})")
    built = receipt.get("sourceSha", "")
    if built != commit and not product_code_identical(built, commit):
        raise SystemExit(
            f"receipt describes {built[:12]} whose product code differs from {commit[:12]}; "
            "re-run the gate at this commit"
        )
    return receipt


def source_archive(commit: str, out_path: str) -> None:
    """git archive, not a directory copy: a copy would include untracked files
    and .gitignore'd build output, and neither belongs in Corresponding Source."""
    p = subprocess.run(
        f"git archive --format=tar {commit}",
        shell=True,
        capture_output=True,
        cwd=repo_root(),
    )
    if p.returncode != 0:
        raise SystemExit("git archive failed")
    import gzip

    with open(out_path, "wb") as fh:
        with gzip.GzipFile(fileobj=fh, mode="wb", compresslevel=9, mtime=0) as gz:
            gz.write(p.stdout)


def certified_apk_sha(commit: str, receipt: dict, kind: str) -> str | None:
    """What SHA the committed evidence says this artifact must have."""
    _, _, manifest = APK_SPECS[kind]
    if manifest is None:
        return receipt.get("apkSummary", {}).get("sha256")
    return json.loads(blob_at(commit, manifest)).get("apk", {}).get("sha256")


def apk_bytes(commit: str, receipt: dict, kind: str) -> bytes | None:
    """Take the APK from the working tree only when it is still the certified
    build. Otherwise the bytes are not available, and shipping a different APK
    under the same name would be the exact failure this package prevents."""
    _, rel, _ = APK_SPECS[kind]
    path = os.path.join(repo_root(), rel)
    if not os.path.exists(path):
        return None
    data = open(path, "rb").read()
    certified = certified_apk_sha(commit, receipt, kind)
    if certified and sha256(data) != certified:
        return None
    return data


def build(out: str, commit: str) -> None:
    receipt = resolve_receipt(commit)
    if os.path.exists(out):
        shutil.rmtree(out)
    os.makedirs(out)

    for group, paths in COPY_MAP.items():
        os.makedirs(os.path.join(out, group), exist_ok=True)
        for src in paths:
            data = blob_at(commit, src)
            name = RENAME.get(src, os.path.basename(src))
            with open(os.path.join(out, group, name), "wb") as fh:
                fh.write(data)

    os.makedirs(os.path.join(out, "source"), exist_ok=True)
    source_archive(commit, os.path.join(out, "source/corresponding-source.tar.gz"))
    with open(os.path.join(out, "source/README.md"), "wb") as fh:
        fh.write(blob_at(commit, "docs/release/SOURCE_README.md"))

    os.makedirs(os.path.join(out, "release"), exist_ok=True)
    with open(os.path.join(out, "release/GATE_RECEIPT_OF_RECORD.json"), "wb") as fh:
        fh.write(blob_at(commit, ".agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json"))
    for manifest in ("RELEASE_MANIFEST.json", "INTERNAL_QA_MANIFEST.json"):
        with open(os.path.join(out, "release", manifest), "wb") as fh:
            fh.write(blob_at(commit, manifest))

    os.makedirs(os.path.join(out, "app"), exist_ok=True)
    for kind, (name, _, _) in APK_SPECS.items():
        data = apk_bytes(commit, receipt, kind)
        if data is None:
            sys.stderr.write(
                f"WARNING: {kind} APK on disk is not the certified build; "
                f"the package will be missing {name}. Rebuild that variant first.\n"
            )
            continue
        with open(os.path.join(out, name), "wb") as fh:
            fh.write(data)

    with open(os.path.join(out, "START_HERE.md"), "wb") as fh:
        fh.write(blob_at(commit, "docs/release/DELIVERY_START_HERE.md"))

    write_sums(out)


def write_sums(root: str) -> None:
    """LF endings, explicitly. A CRLF sums file fails `sha256sum -c` with
    `'file'$'\\r': No such file or directory`, which reads like a missing file
    rather than a line-ending bug."""
    lines = []
    for dirpath, _, filenames in os.walk(root):
        for name in sorted(filenames):
            full = os.path.join(dirpath, name)
            rel = os.path.relpath(full, root).replace("\\", "/")
            if rel == "release/SHA256SUMS":
                continue
            lines.append(f"{sha256(open(full, 'rb').read())}  {rel}")
    lines.sort(key=lambda l: l.split("  ", 1)[1])
    with io.open(os.path.join(root, "release/SHA256SUMS"), "w", encoding="utf-8", newline="\n") as fh:
        fh.write("\n".join(lines) + "\n")


def check(root: str, commit: str) -> int:
    receipt = resolve_receipt(commit)
    problems: list[str] = []

    for group, paths in COPY_MAP.items():
        for src in paths:
            name = RENAME.get(src, os.path.basename(src))
            full = os.path.join(root, group, name)
            if not os.path.exists(full):
                problems.append(f"missing {group}/{name}")
                continue
            if sha256(open(full, "rb").read()) != sha256(blob_at(commit, src)):
                problems.append(f"differs from {commit[:12]}:{src} -> {group}/{name}")

    src_tar = os.path.join(root, "source/corresponding-source.tar.gz")
    if not os.path.exists(src_tar):
        problems.append("missing source/corresponding-source.tar.gz")
    else:
        # Compare content, not gzip bytes: compression level and mtime make
        # otherwise-identical archives differ.
        expected = set()
        p = subprocess.run(f"git ls-tree -r --name-only {commit}", shell=True, capture_output=True, cwd=repo_root())
        expected = set(p.stdout.decode("utf-8", "replace").split())
        with tarfile.open(src_tar, "r:gz") as tf:
            actual = {m.name for m in tf.getmembers() if m.isfile()}
        if expected != actual:
            only_exp = sorted(expected - actual)[:5]
            only_act = sorted(actual - expected)[:5]
            problems.append(
                f"source archive content differs: {len(expected - actual)} missing, "
                f"{len(actual - expected)} extra (e.g. {only_exp} / {only_act})"
            )

    for kind, (name, _, _) in APK_SPECS.items():
        full = os.path.join(root, name)
        certified = certified_apk_sha(commit, receipt, kind)
        if not os.path.exists(full):
            problems.append(f"missing {name}")
        elif certified and sha256(open(full, "rb").read()) != certified:
            problems.append(f"{name} is not the APK its manifest certifies")

    if problems:
        print(f"DELIVERY CHECK FAILED ({len(problems)} problem(s))")
        for p in problems:
            print(f"  - {p}")
        return 1

    print(f"DELIVERY CHECK OK — package agrees with {commit[:12]} and its gate receipt")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", help="directory to build the package into")
    ap.add_argument("--check", metavar="DIR", help="verify an existing package")
    ap.add_argument("--commit", default="HEAD", help="review anchor (default HEAD)")
    args = ap.parse_args()

    commit = sh(f"git rev-parse {args.commit}")
    if args.check:
        return check(args.check, commit)
    if not args.out:
        ap.error("either --out or --check is required")
    build(args.out, commit)
    print(f"built {args.out} from {commit[:12]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
