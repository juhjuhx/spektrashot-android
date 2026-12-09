"""Three separate contracts, tested separately — now against one shared validator.

The original file conflated three questions, and that conflation *is* the
defect: a single suite tried to hold the historical runtime record, the current
APK's integrity, and the source tree's CI state to one rule, so each fix for one
broke another. Six "rebind" commits in a row rewrote SHA rows without changing a
single evidence line, and a helper script was added to make the suite skip — all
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
the moment it is committed.

## Round 7 / F02: the fixtures now exercise the real validator

Previously `AcceptanceRegressionTest` asserted on fixture *strings* — it checked
that a literal contained a phrase. That proves the fixture is what the fixture
says, not that the acceptance contract holds: the real document could grow a
false PASS and these tests would still pass, and they rejected history by
matching an English phrase rather than by asking whether a step was executed.

`scripts/acceptance_record.py` is now the single judge. The gate runs it over the
real document; these tests run it over legal and illegal fixtures, so the rules
the fixtures pin are the rules the document is held to. The fixture set covers
what the review asked for: a legal NOT_RUN passes, a partial record is honest,
a wrong digest is rejected, a PASS with no executed step is rejected, and a
false whole-package claim over an unexecuted step is rejected.
"""
from __future__ import annotations

import hashlib
import io
import json
import os
import sys
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
sys.path.insert(0, os.path.join(ROOT, "scripts"))

import acceptance_record  # noqa: E402  (path must be set up first)
from build_delivery import product_code_identical  # noqa: E402

DOC = os.path.join(ROOT, "docs", "release", "V21_DELIVERY_ACCEPTANCE.md")
QA_MANIFEST = os.path.join(ROOT, "INTERNAL_QA_MANIFEST.json")
RELEASE_MANIFEST = os.path.join(ROOT, "RELEASE_MANIFEST.json")
QA_APK = os.path.join(ROOT, "app", "build", "outputs", "apk", "internalQa",
                      "app-internalQa.apk")

HEX64 = r"\b[0-9a-f]{64}\b"
SUPERSEDED = "## Superseded runs"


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

    def test_the_record_passes_the_shared_validator(self):
        """The real document must satisfy the same rules the fixtures pin.

        No artifact digest is supplied here on purpose: this is contract 1, and
        it must not depend on a build having run (see `SourceContractTest`).
        """
        problems = acceptance_record.validate(self.doc)
        self.assertEqual(problems, [], "\n".join(problems))

    def test_the_record_is_dated(self):
        """An undated record cannot be told apart from a stale one."""
        self.assertRegex(self.doc, acceptance_record.CURRENT_RUN_RE)

    def test_the_record_names_the_artifact_it_exercised(self):
        self.assertIn("Artifact under test", self.doc)
        self.assertRegex(self.body, acceptance_record.SHA_ROW_RE)

    def test_the_record_names_the_commit_the_artifact_was_built_from(self):
        """A digest identifies bytes; a commit identifies the source they came from.

        Both are needed: the digest ties the record to the file, the commit ties
        the file to the tree that can be rebuilt and reviewed.
        """
        self.assertRegex(self.body, acceptance_record.BUILT_FROM_RE)

    def test_a_not_run_step_is_never_counted_as_a_pass(self):
        """The failure this whole slice is about: a pass claim with no run.

        A step marked NOT_RUN means nobody executed it. If the verdict then
        claims the package is installable and functional, a reader concludes it
        was exercised end to end. It was not.
        """
        parsed = acceptance_record.steps(self.doc)
        unexecuted = [s["name"] for s in parsed if s["verdict"] == "NOT_RUN"]
        if not unexecuted:
            self.skipTest("every step in this record was executed")
        verdict = acceptance_record._verdict_section(self.doc).lower()
        for claim in acceptance_record.WHOLE_PACKAGE_CLAIMS:
            self.assertNotIn(
                claim, verdict,
                f"steps {unexecuted} are NOT_RUN but the verdict claims '{claim}'")

    def test_retired_runs_stay_below_their_heading(self):
        """History is kept, but it may not masquerade as the current run."""
        current = acceptance_record.SHA_ROW_RE.findall(self.body)
        self.assertLessEqual(len(current), 1,
                             "the current-run body certifies more than one artifact")
        if SUPERSEDED not in self.doc:
            return
        tail = self.doc.split(SUPERSEDED, 1)[1]
        self.assertTrue(__import__("re").findall(HEX64, tail),
                        "the superseded section names no retired artifact")

    def test_retired_digests_do_not_collide_with_the_current_one(self):
        if SUPERSEDED not in self.doc:
            self.skipTest("no superseded runs recorded")
        current = acceptance_record.SHA_ROW_RE.search(self.body)
        if current is None:
            self.skipTest("current run records no digest")
        tail = self.doc.split(SUPERSEDED, 1)[1]
        for stale in __import__("re").findall(HEX64, tail):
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
        h = hashlib.sha256()
        with open(QA_APK, "rb") as f:
            for chunk in iter(lambda: f.read(1 << 16), b""):
                h.update(chunk)
        self.assertEqual(
            h.hexdigest(), manifest["sha256"],
            "INTERNAL_QA_MANIFEST.json describes an APK that is not the one on "
            "disk; regenerate the manifest from the built artifact")
        self.assertEqual(os.path.getsize(QA_APK), manifest["size"])

    def test_the_record_matches_the_shipped_artifact(self):
        """The record's table must describe the artifact the steps ran against.

        Not the shipped one: those differ whenever a later commit rebuilds from
        identical source, because `GIT_SHA` is baked in at configure time. What
        the text can check is that a differing digest is accompanied by a stated
        delta naming its source; `test_a_stated_delta_is_provenance_equivalent`
        checks the part that needs git.
        """
        if not os.path.exists(QA_APK):
            self.skipTest("no Internal QA APK built; run assembleInternalQa")
        manifest = load(QA_MANIFEST)["apk"]
        problems = acceptance_record.validate(
            read(DOC),
            artifact_sha=manifest["sha256"],
            artifact_size=manifest["size"],
        )
        self.assertEqual(problems, [], "\n".join(problems))

    def test_a_stated_delta_is_provenance_equivalent(self):
        """A delta may explain a different digest, never a different product.

        The text validator cannot tell a genuine rebuild from a fabricated
        digest -- both look like "a different SHA plus a delta sentence". This
        test closes that gap with the one thing text cannot supply: git. The
        commit the exercised binary was built from must have identical build
        inputs to the commit the shipped APK came from. `build_delivery.py`
        applies the same rule to the gate receipt, so the record and the package
        are held to one standard.
        """
        if not os.path.exists(QA_APK):
            self.skipTest("no Internal QA APK built; run assembleInternalQa")
        body = acceptance_record._current_body(read(DOC))
        exercised_sha = acceptance_record.SHA_ROW_RE.search(body).group(1)
        shipped_sha = load(QA_MANIFEST)["apk"]["sha256"]
        if exercised_sha == shipped_sha:
            self.skipTest("the record describes the shipped artifact directly")

        exercised_commit = acceptance_record.BUILT_FROM_RE.search(body)
        self.assertIsNotNone(
            exercised_commit,
            "the record certifies a digest the package does not ship and names "
            "no source commit, so nothing ties the exercised binary to this tree")
        shipped_commit = load(QA_MANIFEST)["source"]["commit"]

        self.assertTrue(
            product_code_identical(exercised_commit.group(1), shipped_commit),
            f"the record's run was against a build of {exercised_commit.group(1)[:12]} "
            f"whose build inputs differ from the shipped {shipped_commit[:12]}; the "
            "delta explains a rebuild, not a different product")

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
        provenance: the same source commit produced both.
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

GOOD_SHA = "a" * 64
GOOD_SIZE = 66_432_345

BASE_RECORD = """# V21 Delivery Package Acceptance

**Current run: 2026-12-08**

## Artifact under test

| Property | Value |
|---|---|
| Artifact SHA-256 | `{sha}` |
| Artifact size | {size:,} bytes |
| Built from commit | `{commit}` |

## Results

{steps}

## Verdict

{verdict}
"""

STEP_RUN = """### Install — {verdict}

```
adb install -r app-internalQa.apk
→ Success
```
"""

STEP_NORUN = """### Export — NOT_RUN

Not executed: the export blocked and nothing was written.
"""


def record(steps, verdict, sha=GOOD_SHA, size=GOOD_SIZE, commit="b" * 40):
    return BASE_RECORD.format(sha=sha, size=size, commit=commit,
                              steps=steps, verdict=verdict)


NL = chr(10)


class AcceptanceRegressionTest(unittest.TestCase):
    """Pin the ways a record can lie, using the validator the gate itself runs.

    Each case is a shape that must be accepted or rejected, so the suite cannot
    drift into "always skip" (the helper-script failure) or "always red" (the
    treadmill failure) without a test noticing.
    """

    def assertOk(self, doc, **kw):
        problems = acceptance_record.validate(doc, **kw)
        self.assertEqual(problems, [], "\n".join(problems))

    def assertRejected(self, doc, fragment, **kw):
        problems = acceptance_record.validate(doc, **kw)
        self.assertTrue(problems, "the validator accepted a record it must reject")
        joined = "\n".join(problems)
        self.assertIn(fragment, joined,
                      f"expected a problem mentioning {fragment!r}; got:\n{joined}")

    # ── accepted shapes ───────────────────────────────────────────────

    def test_a_legal_not_run_record_is_accepted(self):
        """An honest NOT_RUN is legal. It is the record's job to say so."""
        self.assertOk(record(STEP_RUN.format(verdict="PASS") + STEP_NORUN,
                             "Export is NOT_RUN."))

    def test_a_partial_record_is_accepted_when_it_shows_its_evidence(self):
        self.assertOk(record(STEP_RUN.format(verdict="PARTIAL"),
                             "One step partially completed; see above."))

    def test_a_record_matching_the_shipped_artifact_is_accepted(self):
        self.assertOk(record(STEP_RUN.format(verdict="PASS"), "All steps passed."),
                      artifact_sha=GOOD_SHA, artifact_size=GOOD_SIZE)

    def test_history_below_the_superseded_heading_is_not_judged(self):
        """Retired runs may carry any digest; they are history, not claims."""
        doc = record(STEP_RUN.format(verdict="PASS"), "All steps passed.")
        doc += ("\n" + SUPERSEDED + "\n\n### 2026-12-01 — certified `" + "c" * 64
                + "…`\n\nSHA `" + "c" * 64 + "` at 1 B, built from `" + "d" * 40
                + "`.\n")
        self.assertOk(doc, artifact_sha=GOOD_SHA, artifact_size=GOOD_SIZE)

    # ── rejected shapes ───────────────────────────────────────────────

    def test_a_wrong_artifact_digest_is_rejected(self):
        """The drift this suite exists to catch: the record certifies a binary
        the package does not ship."""
        self.assertRejected(
            record(STEP_RUN.format(verdict="PASS"), "All steps passed."),
            "but the shipped artifact is",
            artifact_sha="e" * 64, artifact_size=GOOD_SIZE)

    def test_a_stated_rebuild_delta_is_accepted(self):
        """A record may predate a rebuild, provided it says so.

        Demanding digest equality is unsatisfiable: the commit recording a green
        run is a new HEAD, so the next build bakes a new `GIT_SHA` and ships
        different bytes. What must hold is that the difference is stated, not
        that it does not exist.
        """
        doc = record(STEP_RUN.format(verdict="PASS"),
                     "All steps passed. A later rebuild was not re-run through "
                     "this procedure.")
        self.assertOk(doc, artifact_sha="e" * 64, artifact_size=GOOD_SIZE)

    def test_a_stated_delta_must_name_the_source_commit(self):
        """The hole the real record exposed.

        `DELTA_PHRASE` lives in an unconditional paragraph of the record, so
        requiring only the phrase let *any* digest through -- including a
        fabricated one. The suite never caught it because its fixtures had no
        such paragraph, and the shipped record did.

        The fix cannot be "name the shipped digest": `GIT_SHA` is a
        configure-time field, so every recording commit yields a new APK and the
        document would have to name a digest that does not exist yet -- the
        rebind treadmill this project already escaped once. What a delta owes a
        reader is the *source* the exercised binary came from.
        """
        doc = record(STEP_RUN.format(verdict="PASS"),
                     "All steps passed. A later rebuild was not re-run through "
                     "this procedure.")
        no_commit = NL.join(line for line in doc.split(NL)
                            if "Built from commit" not in line)
        self.assertRejected(no_commit, "names no `Built from commit`",
                            artifact_sha="e" * 64, artifact_size=GOOD_SIZE)

    def test_a_silent_rebuild_delta_is_rejected(self):
        """Naming no explanation is the failure; the digest is not the point."""
        doc = record(STEP_RUN.format(verdict="PASS"), "All steps passed.")
        self.assertRejected(doc, "does not state that the steps were not re-run",
                            artifact_sha="e" * 64, artifact_size=GOOD_SIZE)

    def test_a_wrong_artifact_size_is_rejected(self):
        self.assertRejected(
            record(STEP_RUN.format(verdict="PASS"), "All steps passed."),
            "disagrees with the artifact on disk",
            artifact_sha=GOOD_SHA, artifact_size=GOOD_SIZE + 1)

    def test_a_pass_with_no_executed_step_is_rejected(self):
        """A PASS verdict with nothing under it is a claim, not a result."""
        bare = "### Install — PASS\n\nIt worked.\n"
        self.assertRejected(record(bare, "All steps passed."),
                            "no executed-command evidence")

    def test_an_unexecuted_step_behind_a_whole_package_claim_is_rejected(self):
        """The exact false pass: NOT_RUN somewhere, "installable" in the verdict."""
        self.assertRejected(
            record(STEP_RUN.format(verdict="PASS") + STEP_NORUN,
                   "The package is installable and functional."),
            "NOT_RUN but the verdict claims")

    def test_an_undated_record_is_rejected(self):
        doc = record(STEP_RUN.format(verdict="PASS"), "All steps passed.")
        doc = doc.replace("**Current run: 2026-12-08**", "")
        self.assertRejected(doc, "undated")

    def test_a_record_with_no_artifact_is_rejected(self):
        doc = record(STEP_RUN.format(verdict="PASS"), "All steps passed.")
        doc = doc.replace("| Artifact SHA-256 | `" + GOOD_SHA + "` |", "")
        self.assertRejected(doc, "names no artifact SHA-256")

    def test_two_current_artifacts_are_rejected(self):
        """One run exercises one binary; a second digest belongs in history."""
        doc = record(STEP_RUN.format(verdict="PASS"), "All steps passed.")
        doc = doc.replace(
            "| Artifact size |",
            "| Artifact SHA-256 | `" + "f" * 64 + "` |\n| Artifact size |")
        self.assertRejected(doc, "certifies 2 artifacts")

    def test_an_unknown_verdict_word_is_rejected(self):
        self.assertRejected(
            record(STEP_RUN.format(verdict="PROBABLY_OK"), "All steps passed."),
            "has verdict 'PROBABLY_OK'")

    # ── headings the step parser cannot read ──────────────────────────
    #
    # These are not hypothetical. `### Lifecycle STOP / START — PASS, and this
    # is what F01 fixed` was written into the real record and parsed as
    # nothing: the step vanished from the list and `validate` returned [] while
    # the run's most important evidence went unreported. A heading that carries
    # a claim but does not match the step grammar must be a problem, not a skip.

    def test_a_results_heading_with_no_verdict_is_rejected(self):
        doc = record(STEP_RUN.format(verdict="PASS")
                     + "### Export" + NL + NL + "```" + NL
                     + "native export ok" + NL + "```" + NL,
                     "All steps passed.")
        self.assertRejected(doc, "does not match '### <step> — <VERDICT>'")

    def test_a_verdict_word_followed_by_prose_is_rejected(self):
        """The exact shape that hid the F01 evidence."""
        doc = record(STEP_RUN.format(verdict="PASS")
                     + "### Lifecycle STOP / START — PASS, and this is what F01 fixed"
                     + NL + NL + "```" + NL + "probes while stopped: 0" + NL
                     + "```" + NL,
                     "All steps passed.")
        self.assertRejected(doc, "does not match '### <step> — <VERDICT>'")

    def test_a_defect_heading_outside_the_results_section_is_not_a_step(self):
        """`### D1 — …` under `## Open defects` is prose, not an unreadable step."""
        doc = record(STEP_RUN.format(verdict="PASS"), "All steps passed.")
        doc = doc.replace(
            "## Verdict",
            "## Open defects this run found" + NL + NL
            + "### D1 — composition re-encode discards 4:4:4 chroma" + NL + NL
            + "Re-encoding subsamples." + NL + NL + "## Verdict", 1)
        self.assertOk(doc)


if __name__ == "__main__":
    unittest.main()
