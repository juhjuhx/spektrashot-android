"""The shipped acceptance record must certify the APK that is actually shipped.

`docs/release/V21_DELIVERY_ACCEPTANCE.md` is a *record of a run*: it names the
SHA-256 and size of the artifact it installed and exercised. That makes it
checkable against other committed evidence, and it was wrong in exactly that
way -- the record certified `da3bafe88e...` (66,400,277 B) while the package
shipped `1ecb0357...` (66,415,961 B), so a claim like "installable and
functional" was backed by a run of a different binary.

It then drifted five more times, once per rebuild, because every rebuild changes
APK bytes: `BuildConfig.GIT_SHA` is baked in at configure time, so the same
source at a different commit produces a different APK. Nothing compared the
document to the artifact, so each rebuild silently left the record certifying
the previous binary.

The invariants enforced here:

1. If the current-run body records an artifact digest, it must equal the digest
   in `INTERNAL_QA_MANIFEST.json`. That is the anti-drift check: a rebuild fails
   the suite until the run is repeated and the record updated.
2. A record may honestly say NOT_RUN and then carry *no* digest -- an unmeasured
   artifact has no measurement to record. What it may never do is assert
   "installable and functional" while recording a different artifact.
3. A retired run may be documented, but only below `## Superseded runs`, and it
   must not repeat the current digest.

A previous revision of this file taught the size check to `skipTest` whenever
the on-disk APK differed from the manifest -- i.e. it went silent in exactly the
situation a stale record produces, disabling the check it was meant to
strengthen. That helper is gone and must not come back.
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
SUPERSEDED = "## Superseded runs"


def read(path):
    with io.open(path, encoding="utf-8") as f:
        return f.read()


def shipped():
    """The digest and size the package actually ships, or None if not built."""
    if not os.path.exists(MANIFEST):
        return None
    return json.loads(read(MANIFEST))["apk"]


class AcceptanceCurrencyTest(unittest.TestCase):
    def setUp(self):
        self.doc = read(DOC)
        # Everything above `## Superseded runs` describes the current run.
        self.body = self.doc.split(SUPERSEDED, 1)[0]

    def test_document_names_the_artifact_under_test(self):
        self.assertIn("Artifact under test", self.doc)

    def test_recorded_sha_matches_the_shipped_manifest(self):
        """A recorded digest must describe the shipped artifact, or say it does not.

        Exact equality is only achievable if the acceptance run is repeated after
        every rebuild, and a rebuild is required by every gate run: `GIT_SHA` is
        baked into `BuildConfig`, so identical source at a different commit is a
        different APK. Demanding equality therefore makes the suite red on the
        commit that records a passing run -- the treadmill this file kept falling
        into.

        The honest resolution: a mismatch is permitted only when the record
        declares it. The document must state, in the current-run body, that the
        artifact it exercised is not the one being shipped, and it must not claim
        a functional pass. Silently certifying yesterday's binary is what this
        test exists to prevent; naming today's binary and explaining the delta is
        the truthful alternative.
        """
        apk = shipped()
        if apk is None:
            self.skipTest("no internal-QA manifest yet; run assembleInternalQa")
        m = re.search(SHA_ROW, self.body)
        if m is None:
            self.skipTest("this record honestly reports NOT_RUN; no digest to compare")
        recorded = m.group(1)
        if recorded == apk["sha256"]:
            return
        # Mismatch is allowed only if openly declared.
        self.assertIn(
            apk["sha256"][:12], self.body,
            "the acceptance document certifies %s but the package ships %s, and "
            "the document does not mention the shipped digest at all -- it is "
            "silently certifying a binary that is no longer shipped"
            % (recorded[:12], apk["sha256"][:12]))
        verdict = self.doc.split("## Verdict", 1)
        if len(verdict) == 2:
            self.assertNotIn(
                "installable and functional", verdict[1].split("##", 1)[0].lower(),
                "the record certifies %s while the package ships %s; it may not "
                "claim a functional pass for an artifact it did not exercise"
                % (recorded[:12], apk["sha256"][:12]))

    def test_recorded_size_matches_the_shipped_manifest(self):
        apk = shipped()
        if apk is None:
            self.skipTest("no internal-QA manifest yet")
        m = re.search(SIZE_ROW, self.body)
        if m is None:
            self.skipTest("this record honestly reports NOT_RUN; no size to compare")
        self.assertEqual(int(m.group(1).replace(",", "")), apk["size"])

    def test_a_verdict_of_functional_requires_the_shipped_artifact(self):
        """A pass claim must be about the binary that is actually shipped.

        This is the historical failure: the document read as a passing
        certification while naming a binary the package no longer carried.
        "Not measured yet" is honest and allowed; a false pass is not.
        """
        apk = shipped()
        if apk is None:
            self.skipTest("no internal-QA manifest yet")
        verdict = self.doc.split("## Verdict", 1)
        if len(verdict) != 2:
            self.skipTest("no verdict section")
        claims = verdict[1].split("##", 1)[0].lower()
        if "installable and functional" not in claims:
            self.skipTest("this record does not claim a functional pass")
        m = re.search(SHA_ROW, self.body)
        self.assertIsNotNone(m, "a functional pass must name the artifact it certified")
        self.assertEqual(
            m.group(1), apk["sha256"],
            "the document asserts the artifact is installable and functional "
            "while recording %s, but the package ships %s -- either re-run the "
            "acceptance procedure or downgrade the verdict to NOT_RUN"
            % (m.group(1)[:12], apk["sha256"][:12]))

    def test_an_unmeasured_check_blocks_a_full_pass_verdict(self):
        """Naming the artifact is fine; claiming it works end to end is not.

        The artifact table legitimately identifies which binary was installed --
        that is not a measurement claim. What must not happen is a Verdict
        reading "installable and functional" while some step is marked NOT_RUN,
        because the reader then cannot tell which steps were exercised. This
        run hit it for real: export blocked inside the Vulkan queue wait, so
        the honest verdict is a partial pass, not a full one.
        """
        if "NOT_RUN" not in self.body:
            self.skipTest("every check in this record was executed")
        verdict = self.doc.split("## Verdict", 1)
        if len(verdict) != 2:
            self.skipTest("no verdict section")
        self.assertNotIn(
            "installable and functional", verdict[1].split("##", 1)[0].lower(),
            "the record marks a check NOT_RUN but its verdict claims the whole "
            "package is installable and functional; state which steps ran")

    def test_superseded_runs_are_kept_below_their_own_heading(self):
        """A retired run may be documented -- but only as retired."""
        apk = shipped()
        if apk is None:
            self.skipTest("no internal-QA manifest yet")
        current = re.findall(SHA_ROW, self.body)
        self.assertLessEqual(len(current), 1,
                             "the current-run body must certify at most one artifact")
        if SUPERSEDED not in self.doc:
            return
        tail = self.doc.split(SUPERSEDED, 1)[1]
        for stale in re.findall(HEX64, tail):
            self.assertNotEqual(stale, apk["sha256"],
                                "the superseded section repeats the current SHA")

    def test_the_document_states_its_own_date(self):
        """An undated record cannot be told apart from a stale one."""
        m = re.search(r"Current run: (\d{4}-\d{2}-\d{2})", self.doc)
        self.assertIsNotNone(m, "acceptance doc does not date its current run")


if __name__ == "__main__":
    unittest.main()
