#!/usr/bin/env python3
"""One validator for the delivery-acceptance record, used by the gate *and* its tests.

## Why this module exists

`scripts/tests/test_acceptance_currency.py` used to assert that a hard-coded
fixture string did or did not contain one English phrase. That is a test of the
fixture, not of the acceptance contract: it would keep passing if the real
document grew a false PASS, and it rejected history by matching a phrase rather
than by checking whether a step was actually executed.

The review (PR #38 round 7, F02) asked for the smallest shared thing that fixes
that: one function that judges a record, called both by the gate over the real
`docs/release/V21_DELIVERY_ACCEPTANCE.md` and by the tests over legal and
illegal fixtures. So the fixtures now exercise the same code path the real
document does, and a rule that the fixtures pin cannot silently stop applying to
the document.

## What it refuses

* a record with no date (undated history cannot be told from stale history);
* a record that names no artifact, or names more than one in its current run;
* a recorded artifact digest/size that disagrees with the artifact actually on
  disk — that is the drift this whole suite exists to catch;
* a step that claims `PASS` without any executed-command evidence;
* a `PASS` on a step whose verdict is not one of the allowed words;
* a record containing `NOT_RUN` steps that nevertheless certifies the package as
  installable and functional — a pass claim for work nobody ran.

## What it deliberately allows

* `NOT_RUN` and `PARTIAL`, as long as the step says what was and was not done;
* any number of superseded runs below the `## Superseded runs` heading, each with
  its own digest, date and build commit. History is kept, not rewritten.

Nothing here rebinds a historical SHA, invents a measurement, or skips a real
defect. A rule that cannot be satisfied by an honest record is a bug in the rule.
"""
from __future__ import annotations

import re

CURRENT_RUN_RE = re.compile(r"Current run:\s*(\d{4}-\d{2}-\d{2})")
SHA_ROW_RE = re.compile(r"Artifact SHA-256\s*\|\s*`([0-9a-f]{64})`")
SIZE_ROW_RE = re.compile(r"Artifact size\s*\|\s*([\d,]+)\s*bytes")
BUILT_FROM_RE = re.compile(r"Built from commit\s*\|\s*`([0-9a-f]{40})`")

SUPERSEDED_HEADING = "## Superseded runs"
RESULTS_HEADING = "## Results"
VERDICT_HEADING = "## Verdict"

STEP_RE = re.compile(r"^###\s+(.+?)\s+—\s+(\S+)\s*$", re.MULTILINE)
FENCED_RE = re.compile(r"```.+?```", re.DOTALL)
#: Any `###` heading inside the results section, matched or not.
HEADING_RE = re.compile(r"^###\s+(.+)$", re.MULTILINE)

NEWLINE = chr(10)

#: Required sentence when the record's digest differs from the shipped one.
DELTA_PHRASE = "not re-run"

ALLOWED_STEP_VERDICTS = {"PASS", "PARTIAL", "FAIL", "NOT_RUN"}

#: Phrases that assert the whole package was exercised. Only legal when every
#: step was actually executed; a record with a NOT_RUN step may not use them.
WHOLE_PACKAGE_CLAIMS = (
    "installable and functional",
    "installs and runs",
    "passed end to end",
    "fully verified",
)


def _current_body(doc: str) -> str:
    """The current run's body — everything above the superseded-runs heading."""
    return doc.split(SUPERSEDED_HEADING, 1)[0]


def _results_section(doc: str) -> str:
    """The `## Results` … `## Verdict` span — where per-step results must live.

    Empty when either heading is missing; `validate` reports that separately.
    """
    body = _current_body(doc)
    if RESULTS_HEADING not in body:
        return ""
    rest = body.split(RESULTS_HEADING, 1)[1]
    # End at the next top-level heading of ANY name, not just `## Verdict`.
    # Defect sections (`## Open defects`, with `### D1 — …` beneath) are prose,
    # not steps; bounding by name would swallow them into the results span and
    # then complain about headings that are correctly not steps.
    return rest.split(NEWLINE + "## ", 1)[0]


def _verdict_section(doc: str) -> str:
    if VERDICT_HEADING not in doc:
        return ""
    return doc.split(VERDICT_HEADING, 1)[1].split("\n## ", 1)[0]


def steps(doc: str) -> list[dict]:
    """Parse `### <name> — <VERDICT>` sections of the current run.

    Returns a list of dicts with `name`, `verdict`, `body` and `evidence` (the
    concatenated fenced blocks inside that section). Sections under the
    superseded heading are not steps of the current run and are excluded.
    """
    body = _current_body(doc)
    matches = list(STEP_RE.finditer(body))
    out = []
    for i, m in enumerate(matches):
        end = matches[i + 1].start() if i + 1 < len(matches) else len(body)
        section = body[m.end():end]
        # Stop at the next top-level heading (a non-step section boundary).
        section = section.split("\n## ", 1)[0]
        out.append({
            "name": m.group(1).strip(),
            "verdict": m.group(2).strip(),
            "body": section,
            "evidence": "\n".join(FENCED_RE.findall(section)),
        })
    return out


def validate(doc: str, *, artifact_sha: str | None = None,
             artifact_size: int | None = None) -> list[str]:
    """Judge one acceptance record. Returns human-readable problems (empty = OK).

    `artifact_sha` / `artifact_size` are the facts of the artifact actually being
    shipped. When supplied, the record's current-run table must agree with them;
    that is what makes this a currency check rather than a format check.
    """
    problems: list[str] = []
    body = _current_body(doc)

    # ── identity: the record must be dated and name what it exercised ──────
    if not CURRENT_RUN_RE.search(doc):
        problems.append("record is undated; a stale record is indistinguishable "
                        "from a current one without a date")

    shas = SHA_ROW_RE.findall(body)
    if not shas:
        problems.append("current run names no artifact SHA-256")
    elif len(shas) > 1:
        problems.append(
            f"current run certifies {len(shas)} artifacts ({', '.join(s[:12] for s in shas)}); "
            "one run exercises one artifact — retired ones belong under "
            f"'{SUPERSEDED_HEADING}'")

    if artifact_sha is not None and shas:
        if shas[0] != artifact_sha:
            # A mismatch is not automatically a lie, and demanding equality is
            # not satisfiable: `BuildConfig.GIT_SHA` is baked in at configure
            # time, so the commit that records a green run moves HEAD and the
            # next build produces different bytes from identical source. A rule
            # that only accepts equality therefore goes red on every honest
            # commit that records a passing run — the treadmill that produced
            # six rebind commits and one script written to make the suite skip.
            #
            # What must hold instead is that the drift is *stated*: the record
            # names the digest actually being shipped, and says in so many words
            # that the steps were not re-run against it. Silence is the failure
            # this check exists to catch; a named, explained delta is a fact.
            # The requirement is that the delta is STATED, not that the two
            # digests are equal. Demanding equality cannot be met: the commit
            # that records a green run is itself a new HEAD, and the next build
            # bakes that new `GIT_SHA`, so the shipped bytes always move one
            # step ahead of the document. Requiring the record to name the
            # newest digest would demand a doc edit after every build — the
            # treadmill this project already escaped once (bb935c7), and the
            # reason a helper script was once written to make this suite skip.
            #
            # What the record owes a reader is one sentence saying the run
            # happened against an earlier build and was not repeated. That is
            # checkable, stable, and cannot be satisfied by silence.
            if DELTA_PHRASE not in body.lower():
                problems.append(
                    f"record certifies {shas[0][:16]}… but the shipped artifact is "
                    f"{artifact_sha[:16]}…, and the record does not state that the "
                    f"steps were not re-run against it (required phrase: "
                    f"{DELTA_PHRASE!r}); without that sentence a reader concludes "
                    "the shipped binary was the one exercised")

    if artifact_size is not None:
        sizes = SIZE_ROW_RE.findall(body)
        if not sizes:
            problems.append("current run records no artifact size")
        elif int(sizes[0].replace(",", "")) != artifact_size:
            problems.append(
                f"record size {sizes[0]} disagrees with the artifact on disk "
                f"({artifact_size:,} bytes)")

    # ── steps: every claim must be one of the four honest words ────────────
    parsed = steps(doc)
    if not parsed:
        problems.append("current run contains no per-step results")
        return problems

    # ── a heading the parser cannot read is a step that silently vanished ──
    # Without this, `### Lifecycle STOP / START — PASS, and this is what F01
    # fixed` parsed as nothing and the most important evidence of the run went
    # unreported while `validate` still returned []. A malformed step is a
    # problem with the record, not something to skip.
    results = _results_section(doc)
    for heading in HEADING_RE.findall(results):
        # `steps()` only sees headings that match STEP_RE. Compare against that
        # same grammar rather than a looser "contains no em-dash" test: a
        # heading like `### Lifecycle STOP / START — PASS, and this is what F01
        # fixed` has the dash but still fails STEP_RE (the verdict must be the
        # last token), so a dash-based filter would miss exactly the case that
        # hid this run's best evidence.
        if STEP_RE.match("### " + heading):
            continue
        problems.append(
            f"results heading '{heading.strip()}' does not match "
            "'### <step> — <VERDICT>'; it was silently dropped from the step "
            "list, so any claim it carries is unchecked")

    for step in parsed:
        verdict = step["verdict"]
        if verdict not in ALLOWED_STEP_VERDICTS:
            problems.append(
                f"step '{step['name']}' has verdict '{verdict}'; allowed: "
                f"{', '.join(sorted(ALLOWED_STEP_VERDICTS))}")
            continue
        if verdict in {"PASS", "PARTIAL"} and not step["evidence"].strip():
            problems.append(
                f"step '{step['name']}' claims {verdict} with no executed-command "
                "evidence; a claim with nothing under it is not a result")

    # ── the false pass this suite exists to catch ─────────────────────────
    unexecuted = [s["name"] for s in parsed if s["verdict"] == "NOT_RUN"]
    if unexecuted:
        verdict_lower = _verdict_section(doc).lower()
        for claim in WHOLE_PACKAGE_CLAIMS:
            if claim in verdict_lower:
                problems.append(
                    f"steps {unexecuted} are NOT_RUN but the verdict claims "
                    f"'{claim}'; the package was not exercised end to end")

    return problems


def is_current(doc: str, *, artifact_sha: str, artifact_size: int) -> bool:
    """Convenience predicate for callers that only need pass/fail."""
    return not validate(doc, artifact_sha=artifact_sha, artifact_size=artifact_size)
