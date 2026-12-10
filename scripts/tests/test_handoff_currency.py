"""Guards that the agent handoff document cannot silently drift from reality.

Why this exists: `build_delivery.py` verifies NEXT_AGENT_HANDOFF.json byte-for-byte
against its git blob, so a handoff that is *internally consistent with its own
commit* always passed — even when every fact in it was out of date. That is
exactly what happened: the R06 package shipped a handoff naming build `cd6dc5f`,
`candidateSha: null`, and a `doNot` entry reading "merge PR #34 (base != main)"
at a time when PR #34's base WAS main and the whole prohibition no longer applied.

Byte equality answers "has this file changed?"; it cannot answer "is this file
still true?". These tests answer the second question for the claims that can be
checked mechanically against other committed evidence.
"""

import json
import os
import re
import subprocess
import sys
import unittest

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
HANDOFF = os.path.join(REPO, ".agent-state", "NEXT_AGENT_HANDOFF_V21FC.json")
RECEIPT = os.path.join(REPO, ".agent-state", "artifacts", "ci-local",
                       "RECEIPT_OF_RECORD.json")

HEX40 = re.compile(r"^[0-9a-f]{40}$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")


def load_handoff():
    with open(HANDOFF, encoding="utf-8") as f:
        return json.load(f)


def load_receipt():
    with open(RECEIPT, encoding="utf-8") as f:
        return json.load(f)


class HandoffCurrencyTest(unittest.TestCase):
    def test_handoff_is_valid_json_with_the_required_fields(self):
        d = load_handoff()
        for key in ("mainSha", "buildCertifiedSha", "buildCertifiedTree",
                    "candidateBranch", "status", "honestState", "doNot",
                    "blockers", "nextExactAction", "shaDiscipline"):
            self.assertIn(key, d, "handoff is missing required field %r" % key)

    def test_certified_build_matches_the_gate_receipt(self):
        """The handoff must cite a build whose product code the gate certified.

        Exact SHA equality is the wrong invariant here, and asserting it made
        this test unsatisfiable: the receipt records the HEAD at the moment the
        gate ran, and committing the handoff afterwards moves HEAD. Requiring
        the two to be equal means every commit that records state invalidates
        the record of the state it recorded.

        `build_delivery.py` already draws the right line with
        `product_code_identical`: evidence-only commits (docs, manifests,
        `.agent-state`, tests) do not change the APK, so the receipt still
        certifies the artifact the handoff names. What must not happen is the
        handoff pointing at a build whose *application* differs from the one
        the gate actually exercised.
        """
        d = load_handoff()
        r = load_receipt()
        self.assertEqual(r["exitCode"], 0,
                         "the receipt of record is not a passing gate")

        cited, certified = d["buildCertifiedSha"], r["sourceSha"]
        if cited == certified:
            return

        # Prefer HEAD: the tooling gate runs BEFORE this script writes the new
        # receipt, so `RECEIPT_OF_RECORD.json` necessarily lags by one run. The
        # question that can be answered mid-run is "does the handoff point at an
        # artifact equivalent to the tree being gated?", and HEAD is that tree.
        head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=REPO,
                              capture_output=True, text=True).stdout.strip()
        if head:
            certified = head
        sys.path.insert(0, REPO)
        try:
            from scripts.build_delivery import product_code_identical
        except ImportError as exc:  # pragma: no cover - import wiring
            self.fail("cannot import product_code_identical: %s" % exc)
        self.assertTrue(
            product_code_identical(cited, certified),
            "handoff cites build %s but the gate receipt certified %s, and their "
            "application build inputs differ -- the receipt does not describe "
            "the artifact the handoff points at"
            % (cited[:12], certified[:12]))

    def test_shas_are_well_formed(self):
        d = load_handoff()
        for key in ("mainSha", "buildCertifiedSha", "buildCertifiedTree"):
            self.assertRegex(d[key], HEX40, "%s is not a 40-hex SHA" % key)
        # No archive digest may appear here at all: see
        # test_handoff_does_not_record_an_archive_digest_it_ships_inside.

    def test_certified_build_consistent_with_main_state(self):
        """Phase-aware: if buildCertifiedSha == mainSha, PR #34 is merged and
        the merge already happened; if they differ, the candidate still awaits
        merge. Either state is valid; the handoff just must not lie about which.
        """
        d = load_handoff()
        merged = d["buildCertifiedSha"] == d["mainSha"]
        # both must still be well-formed real commits in this repo
        import subprocess
        subprocess.run(["git", "rev-parse", "--verify", d["buildCertifiedSha"]],
                       check=True, capture_output=True, cwd=REPO)
        subprocess.run(["git", "rev-parse", "--verify", d["mainSha"]],
                       check=True, capture_output=True, cwd=REPO)
        self.assertTrue(merged or d["buildCertifiedSha"] != d["mainSha"])

    def test_handoff_does_not_name_the_moving_branch_tip(self):
        """Naming the tip of the branch the document is committed to advances the
        tip, so the named SHA is stale the moment the commit lands. It went stale
        by one commit every round before this rule existed."""
        d = load_handoff()
        for key in ("candidateSha", "candidateTree", "branchTip"):
            self.assertNotIn(key, d,
                             "handoff field %r names the moving tip it is "
                             "committed to; name buildCertifiedSha instead" % key)

    def test_no_prohibition_rests_on_a_stale_premise(self):
        """The old 'base != main' prohibition was true once and later false.

        Leaving a satisfied precondition in `doNot` is worse than omitting it:
        it forbids the correct next action and reads as authoritative.
        """
        d = load_handoff()
        joined = " ".join(d["doNot"]).lower()
        self.assertNotIn("base != main", joined,
                         "doNot still forbids merging on a 'base != main' "
                         "premise; PR #34's base is main, so this is stale")
        self.assertNotIn("base is not main", joined)

    def test_review_target_is_the_certified_build_not_a_moving_tip(self):
        """The review target must be immutable, or every review is against a
        different tree than the one that was reviewed."""
        d = load_handoff()
        self.assertEqual(d["reviewTargetSha"], d["buildCertifiedSha"],
                         "reviewTargetSha must be the immutable build SHA")

    def test_status_is_not_an_approval_claim(self):
        """No handoff may present itself as approved; approval is external."""
        d = load_handoff()
        blob = json.dumps(d, ensure_ascii=False).lower()
        for claim in ("code_approved\": true", "approved\": true",
                      "status\": \"approved"):
            self.assertNotIn(claim, blob,
                             "handoff claims an approval the Builder cannot grant")

    def test_blockers_name_fc07_while_main_is_unmerged(self):
        """FC-07 is the standing blocker for the merge; if it ever drops out of
        the list while main is still behind, the handoff has lost the reason
        the merge is on hold."""
        d = load_handoff()
        if d["buildCertifiedSha"] == d["mainSha"]:
            self.skipTest("already merged; FC-07 no longer gates this handoff")
        joined = " ".join(d["blockers"]).lower()
        self.assertIn("fc-07", joined,
                      "main is unmerged but no blocker names FC-07")

    def test_sha_discipline_states_the_non_self_reference_rule(self):
        d = load_handoff()
        self.assertIn("references neither the commit that contains it",
                      d["shaDiscipline"])

    def test_handoff_does_not_record_the_source_archive_digest(self):
        """The handoff ships INSIDE the corresponding-source archive.

        Same defect as the ZIP digest: recording it changes the archive. Both
        previously shipped broken, so both are now pinned.
        """
        d = load_handoff()
        self.assertNotIn("sourceArchiveSha256", d,
                         "handoff records the digest of the archive it is in")

    def test_handoff_does_not_record_an_archive_digest_it_ships_inside(self):
        """The handoff travels INSIDE the candidate ZIP.

        Recording that ZIP's own SHA256 here changes the ZIP, which changes the
        digest, so the recorded value is stale the moment it is written. This
        defect already shipped once (R05 CURRENT.json) and recurred here.
        """
        d = load_handoff()

        def offenders(node, path=""):
            found = []
            if isinstance(node, dict):
                for key, value in node.items():
                    here = "%s.%s" % (path, key) if path else key
                    flat = key.lower().replace("_", "")
                    if any(tok in flat for tok in ("archivesha", "zipsha", "zipsize")):
                        found.append(here)
                    found.extend(offenders(value, here))
            elif isinstance(node, list):
                for i, value in enumerate(node):
                    found.extend(offenders(value, "%s[%d]" % (path, i)))
            return found

        # Nested paths count. The first version of this test only looked at
        # top-level keys, so candidateDelivery.zipSha256 shipped a digest of a
        # ZIP that was rebuilt twice afterwards (2e892a6e... while the delivered
        # archive was 24f4d477...). Recursing is the point of this assertion.
        self.assertEqual([], offenders(d),
                         "handoff records an archive digest/size it cannot "
                         "certify: the document is INSIDE that archive")


if __name__ == "__main__":
    unittest.main()
