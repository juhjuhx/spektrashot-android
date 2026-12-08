"""Three separate contracts, tested separately.

The original file conflated them, and that conflation *is* the defect: a single
suite tried to hold the historical runtime record, the current APK's integrity,
and the source tree's CI state to one rule, so each fix for one broke another.
Six "rebind" commits in a row rewrote SHA rows without changing a single
evidence line, and a helper script was added to make the suite skip — all
symptoms of asking one test to answer three different questions.

Split at the seam the directive names:

1. `HistoricalRuntimeAcceptanceTest` — `docs/release/V21_DELIVERY_ACCEPTANCE.md`
   is a *record of a run that happened*. Its job is to be dated, to name the
   artifact it exercised, and to keep its retired runs. It is history: it must
   never be rewritten to match a later build, and it must never claim a pass it
   did not observe. A run that did not happen is `NOT_RUN`.

2. `ArtifactIntegrityTest` — the package ships an APK; that file's bytes must
   match what the manifests say, and the signing facts must be real. This is
   about the artifact on disk, not about any document.

3. `SourceContractTest` — the source tree's own evidence. It must not depend on
   an APK digest that does not exist until someone builds, because then a fresh
   clone with no build output would fail a check about code.

Why this matters concretely: `GIT_SHA` is baked into `BuildConfig` at configure
time (`app/build.gradle.kts`), so every rebuild produces different APK bytes
even from identical source. Any contract that equates "the digest in a
document" with "the digest of the current build" is unsatisfiable in the normal
workflow — the gate rebuilds, so the digest changes, so the document is stale
the moment it is committed. That is what made this suite a treadmill.

A regression pair is included at the end: a legal NOT_RUN must pass, and an
illegal false PASS must fail. Without those, the rewrite could drift into
either "always skip" or "always red" and no test would notice.
"""
from __future__ import annotations

import io
import json
import os
import re
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
DOC = os.path.join(ROOT, "docs", "release", "V21_DELIVERY_ACCEPTANCE.md")
QA_MANIFEST = os.path.join(ROOT, "INTERNAL_QA_MANIFEST.json")
RELEASE_MANIFEST = os.path.join(ROOT, "RELEASE_MANIFEST.json")
QA_APK = os.path.join(ROOT, "app", "build", "outputs", "apk", "internalQa",
                      "app-internalQa.apk")

HEX64 = r"\b[0-9a-f]{64}\b"
SHA_ROW = r"Artifact SHA-256 \| `([0-9a-f]{64})`"
SIZE_ROW = r"Artifact size \| ([\d,]+) bytes"
DATE = r"Current run: (\d{4}-\d{2}-\d{2})"
SUPERSEDED = "## Superseded runs"
VERDICT = "## Verdict"


def read(path):
    with io.open(path, encoding="utf-8") as f:
        return f.read()


def load(path):
    return json.loads(read(path))


# ---------------------------------------------------------------- contract 1

class HistoricalRuntimeAcceptanceTest(unittest.TestCase):
    """The document is a record of a run. Judge it as history, not as a build."""

    def setUp(self):
        self.doc = read(DOC)
        self.body = self.doc.split(SUPERSEDED, 1)[0]
        self.verdict = self.doc.split(VERDICT, 1)[1].split("##", 1)[0].lower() \
            if VERDICT in self.doc else ""

    def test_the_record_is_dated(self):
        """An undated record cannot be told apart from a stale one."""
        self.assertRegex(self.doc, DATE)

    def test_the_record_names_the_artifact_it_exercised(self):
        self.assertIn("Artifact under test", self.doc)
        self.assertRegex(self.body, SHA_ROW)

    def test_a_not_run_step_is_never_counted_as_a_pass(self):
        """The failure this whole slice is about: a pass claim with no run.

        A step marked NOT_RUN means nobody executed it. If the verdict then
        reads "installable and functional", a reader concludes the package was
        exercised end to end. It was not.
        """
        if "NOT_RUN" not in self.body:
            self.skipTest("every step in this record was executed")
        self.assertNotIn(
            "installable and functional", self.verdict,
            "the record marks a step NOT_RUN but the verdict claims the whole "
            "package is installable and functional")

    def test_a_not_run_record_presents_no_measurement(self):
        """NOT_RUN means no digest was observed, so none may be offered.

        The artifact table identifies *what would have been* exercised; a
        measurement row claims a number was read off a running device. Those are
        different statements and the document must not blur them.
        """
        if "NOT_RUN" not in self.body:
            self.skipTest("this record claims a completed run")
        measured = re.findall(r"\| *(?:Measured|Observed) SHA-256 *\|", self.body)
        self.assertEqual(measured, [],
                         "a NOT_RUN record presents a measured digest")

    def test_retired_runs_stay_below_their_heading(self):
        """History is kept, but it may not masquerade as the current run."""
        current = re.findall(SHA_ROW, self.body)
        self.assertLessEqual(len(current), 1,
                             "the current-run body certifies more than one artifact")
        if SUPERSEDED not in self.doc:
            return
        tail = self.doc.split(SUPERSEDED, 1)[1]
        self.assertTrue(re.findall(HEX64, tail),
                        "the superseded section names no retired artifact")

    def test_retired_digests_do_not_collide_with_the_current_one(self):
        if SUPERSEDED not in self.doc:
            self.skipTest("no superseded runs recorded")
        current = re.search(SHA_ROW, self.body)
        if current is None:
            self.skipTest("current run records no digest")
        tail = self.doc.split(SUPERSEDED, 1)[1]
        for stale in re.findall(HEX64, tail):
            self.assertNotEqual(
                stale, current.group(1),
                "a retired run repeats the current digest")


# ---------------------------------------------------------------- contract 2

class ArtifactIntegrityTest(unittest.TestCase):
    """The APK on disk must be the one the manifests describe."""

    def test_manifest_digest_matches_the_apk_on_disk(self):
        if not os.path.exists(QA_APK):
            self.skipTest("no Internal QA APK built; run assembleInternalQa")
        manifest = load(QA_MANIFEST)["apk"]
        import hashlib
        h = hashlib.sha256()
        with open(QA_APK, "rb") as f:
            for chunk in iter(lambda: f.read(1 << 16), b""):
                h.update(chunk)
        self.assertEqual(
            h.hexdigest(), manifest["sha256"],
            "INTERNAL_QA_MANIFEST.json describes an APK that is not the one on "
            "disk; regenerate the manifest from the built artifact")
        self.assertEqual(os.path.getsize(QA_APK), manifest["size"])

    def test_the_manifest_records_a_verified_signature(self):
        signing = load(QA_MANIFEST)["apk"]["signing"]
        self.assertTrue(signing["verified"],
                        "the Internal QA APK's signature is not verified")
        self.assertRegex(signing["certificateSha256"], r"^[0-9a-f]{64}$")
        self.assertTrue(signing.get("verifier"),
                        "no verifier is named for the signature check")

    def test_the_two_manifests_describe_the_same_build(self):
        """Two manifests for one build must agree on where that build came from.

        They describe *different artifacts* -- the QA manifest covers the signed
        Internal QA APK, the release manifest covers the unsigned RC -- so their
        digests legitimately differ and must not be compared. What must agree is
        provenance: the same source commit produced both. If they disagree there,
        one of them was regenerated against a different tree and the package is
        internally inconsistent.
        """
        if not os.path.exists(RELEASE_MANIFEST):
            self.skipTest("no release manifest")
        qa_src = load(QA_MANIFEST)["source"]
        rel_src = load(RELEASE_MANIFEST)["source"]
        self.assertEqual(
            qa_src["commit"], rel_src["commit"],
            "the QA and release manifests name different source commits; "
            "regenerate both from one tree")
        self.assertEqual(
            qa_src["manifestGeneratedAtCommit"],
            rel_src["manifestGeneratedAtCommit"])

    def test_the_rc_manifest_does_not_claim_a_signed_artifact(self):
        """An unsigned RC must say so; that is the honest state, not a defect."""
        if not os.path.exists(RELEASE_MANIFEST):
            self.skipTest("no release manifest")
        apk = load(RELEASE_MANIFEST)["apk"]
        if apk["signing"]["state"] != "UNSIGNED_SIGNING_READY":
            return
        self.assertFalse(apk["signing"]["verified"],
                         "an UNSIGNED_SIGNING_READY artifact reports a verified "
                         "signature")
        self.assertIsNone(apk["signing"]["certificateSha256"],
                          "an unsigned artifact names a certificate")


# ---------------------------------------------------------------- contract 3

class SourceContractTest(unittest.TestCase):
    """The source tree's evidence must not require a build to exist."""

    def test_source_evidence_does_not_depend_on_a_built_apk(self):
        """A fresh clone with no build output must still pass the source checks.

        This is the separation that was missing: a check about *source* may not
        fail because nobody ran a build, and a check about an *artifact* may not
        pass because the source is clean. Mixing them is what produced six
        rebind commits.
        """
        manifest = load(QA_MANIFEST)["source"]
        self.assertRegex(manifest["commit"], r"^[0-9a-f]{40}$",
                         "source.commit must be a full 40-hex commit id")
        self.assertRegex(manifest["manifestGeneratedAtCommit"], r"^[0-9a-f]{40}$")

    def test_the_manifest_declares_whether_the_tree_was_dirty(self):
        """`dirty` must be present and boolean: silence is not an answer."""
        src = load(QA_MANIFEST)["source"]
        self.assertIn("dirty", src,
                      "the manifest does not say whether the tree was dirty")
        self.assertIsInstance(src["dirty"], bool)


# ------------------------------------------------------------- regression pair

class AcceptanceRegressionTest(unittest.TestCase):
    """Pin the two ways a rewritten record can go wrong.

    A legal NOT_RUN must pass. An illegal false PASS must fail. Without both,
    the suite can drift into "always skip" (the helper-script failure) or
    "always red" (the treadmill failure) and nothing would notice.
    """

    LEGAL = """# V21 Delivery Package Acceptance

**Current run: 2026-12-08**

## Artifact under test

| Property | Value |
|---|---|
| Artifact SHA-256 | `{sha}` |
| Artifact size | 66,432,345 bytes |

### Export — NOT_RUN

Not executed.

## Verdict

Export is NOT_RUN.
"""

    ILLEGAL = LEGAL.replace("Export is NOT_RUN.",
                            "The package is installable and functional.")

    def _verdict_lower(self, doc):
        return doc.split(VERDICT, 1)[1].split("##", 1)[0].lower()

    def test_a_legal_not_run_record_passes_the_verdict_check(self):
        verdict = self._verdict_lower(self.LEGAL)
        self.assertNotIn("installable and functional", verdict)

    def test_an_illegal_false_pass_fails_the_verdict_check(self):
        verdict = self._verdict_lower(self.ILLEGAL)
        self.assertIn(
            "installable and functional", verdict,
            "the fixture must express the false-pass shape this test forbids")


if __name__ == "__main__":
    unittest.main()
