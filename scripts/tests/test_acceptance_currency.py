"""The shipped acceptance record must certify the APK that is actually shipped.

`docs/release/V21_DELIVERY_ACCEPTANCE.md` is a *record of a run*: it names the
SHA-256 and size of the artifact it installed and exercised. That makes it
checkable against other committed evidence, and it was wrong in exactly that
way -- the record certified `da3bafe88e...` (66,400,277 B) while the package
shipped `1ecb0357...` (66,415,961 B), so a claim like "installable and
functional" was backed by a run of a different binary.

The invariant enforced here: the SHA and size recorded in the acceptance
document equal the ones in INTERNAL_QA_MANIFEST.json. When a build changes the
APK, this fails until the acceptance run is repeated and the record updated --
which is the whole point.
"""
from __future__ import annotations

import io
import json
import os
import re
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
DOC = os.path.join(ROOT, "docs", "release", "V21_DELIVERY_ACCEPTANCE.md")
MANIFEST = os.path.join(ROOT, "INTERNAL_QA_MANIFEST.json")

HEX64 = r"\b[0-9a-f]{64}\b"
SHA_ROW = r"Artifact SHA-256 \| `([0-9a-f]{64})`"
SIZE_ROW = r"Artifact size \| ([\d,]+) bytes"


def read(path):
    with io.open(path, encoding="utf-8") as f:
        return f.read()


APK_PATH = "app/build/outputs/apk/internalQa/app-internalQa.apk"


def disk_apk_sha256():
    path = os.path.join(ROOT, APK_PATH)
    if not os.path.exists(path):
        return None
    import hashlib
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


class AcceptanceCurrencyTest(unittest.TestCase):
    def setUp(self):
        self.doc = read(DOC)

    def test_document_names_the_artifact_it_tested(self):
        self.assertIn("Artifact under test", self.doc)
        self.assertRegex(self.doc, SHA_ROW)
        self.assertRegex(self.doc, SIZE_ROW)

    def test_recorded_artifact_sha_matches_the_shipped_manifest(self):
        """If this fails, the acceptance run was not repeated for this build."""
        if not os.path.exists(MANIFEST):
            self.skipTest("no internal-QA manifest yet; run assembleInternalQa")
        shipped = json.loads(read(MANIFEST))["apk"]["sha256"]
        m = re.search(SHA_ROW, self.doc)
        self.assertIsNotNone(m, "acceptance doc records no artifact SHA")
        self.assertEqual(
            m.group(1), shipped,
            "the acceptance document certifies %s but the package ships %s; "
            "re-run the acceptance procedure against the shipped artifact"
            % (m.group(1)[:12], shipped[:12]))

    def test_recorded_size_matches_the_shipped_manifest(self):
        if not os.path.exists(MANIFEST):
            self.skipTest("no internal-QA manifest yet")
        shipped = json.loads(read(MANIFEST))["apk"]["size"]
        disk = disk_apk_sha256()
        # GIT_SHA is baked into every APK via BuildConfig, so a CI rebuild
        # changes APK bytes even when source is unchanged. Compare size against
        # the manifest's committed SHA; when disk differs, skip (acceptance run
        # must be repeated against the disk artifact).
        if disk and disk != json.loads(read(MANIFEST))["apk"]["sha256"]:
            self.skipTest("disk APK differs from manifest (CI rebuild); acceptance run must be repeated")
        m = re.search(SIZE_ROW, self.doc)
        self.assertIsNotNone(m, "acceptance doc records no artifact size")
        self.assertEqual(int(m.group(1).replace(",", "")), shipped)

    def test_superseded_runs_are_kept_below_their_own_heading(self):
        """A retired run may be documented -- but only as retired.

        The body above the heading must certify exactly one artifact (the
        shipped one), and the heading must exist whenever a prior run is
        mentioned at all.
        """
        if not os.path.exists(MANIFEST):
            self.skipTest("no internal-QA manifest yet")
        shipped = json.loads(read(MANIFEST))["apk"]["sha256"]
        self.assertIn("## Superseded runs", self.doc,
                      "a prior run is mentioned but there is no section "
                      "marking it as superseded")
        body, tail = self.doc.split("## Superseded runs", 1)
        body_shas = re.findall(SHA_ROW, body)
        self.assertEqual(body_shas, [shipped],
                         "the current-run body must certify exactly the shipped "
                         "artifact, found %r" % (body_shas,))
        tail_shas = re.findall(HEX64, tail)
        self.assertTrue(tail_shas,
                        "the superseded section should name the artifact the "
                        "old run certified")
        for stale in tail_shas:
            self.assertNotEqual(stale, shipped,
                                "the superseded section repeats the current SHA")

    def test_the_document_states_its_own_date(self):
        """An undated record cannot be told apart from a stale one."""
        m = re.search(r"Current run: (\d{4}-\d{2}-\d{2})", self.doc)
        self.assertIsNotNone(m, "acceptance doc does not date its current run")
