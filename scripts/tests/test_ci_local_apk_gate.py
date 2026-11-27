#!/usr/bin/env python3
"""R06-CI-01 — ci-local.sh must build every APK it then gates.

Defect this guards: `process_apk "INTERNAL_QA"` treats a missing internal-QA
APK as a gate FAILURE (correctly — a missing artifact must never pass), but the
APK package gate only assembled `:app:assembleDebug :app:assembleRelease`. On a
clean checkout the internal-QA APK therefore did not exist, so a perfectly good
tree failed the gate and the operator had to remember a manual
`:app:assembleInternalQa` first. That manual step is exactly the kind of hidden
prerequisite that makes a gate report a false failure — or, worse, makes someone
"fix" it by relaxing the missing-artifact check.

The contract asserted here:

  * the APK package gate assembles internalQa, and
  * the gate label names it, so the log says what was actually built.

Run:  python3 -m unittest discover -s scripts/tests -p test_ci_local_apk_gate.py -q
"""

import os
import re
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
CI_LOCAL = os.path.join(HERE, os.pardir, "ci-local.sh")


def read_ci_local():
    with open(CI_LOCAL, encoding="utf-8") as f:
        return f.read()


class CiLocalApkGateTest(unittest.TestCase):
    def test_apk_gate_assembles_internal_qa(self):
        src = read_ci_local()
        # The gate invocation line(s) that assemble the APK variants.
        gate_calls = re.findall(
            r'"?\$GRADLE_CMD"?\s+((?::app:\w+\s+)+)--no-daemon', src)
        self.assertTrue(gate_calls, "no GRADLE_CMD gate invocation found")
        apk_calls = [c for c in gate_calls if ":app:assemble" in c]
        self.assertTrue(apk_calls, "no APK assemble gate invocation found")
        joined = " ".join(apk_calls)
        self.assertIn(
            ":app:assembleInternalQa", joined,
            "the APK package gate must assemble :app:assembleInternalQa — "
            "process_apk treats a missing internal-QA APK as a gate failure, "
            "so leaving it out makes a clean tree fail for the wrong reason")

    def test_apk_gate_label_names_every_variant_it_builds(self):
        src = read_ci_local()
        m = re.search(r'run_gate\s+"APK package \(([^)]*)\)"', src)
        self.assertIsNotNone(m, "APK package gate label not found")
        label = m.group(1)
        for variant in ("assembleDebug", "assembleRelease", "assembleInternalQa"):
            self.assertIn(
                variant, label,
                "the gate label must name %s so the log matches what ran" % variant)

    def test_missing_apk_still_fails_the_gate(self):
        # The fix must be "build it", never "stop checking it".
        src = read_ci_local()
        self.assertIn(
            'FAIL: $label APK not found at $apk_path', src,
            "a missing APK must remain a hard gate failure")
        self.assertIn("FAILURES=$((FAILURES + 1))", src)


if __name__ == "__main__":
    unittest.main()
