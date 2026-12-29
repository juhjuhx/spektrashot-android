#!/usr/bin/env python3
"""R3 version guard — version.properties must be unique-key and placeholder-free.

Defect this guards (Issue #43, 8174180112): a merged version.properties carried a
duplicated VERSION_CODE=26 and a bare `HEAD` line (no '='). Both the Gradle reader
and emit_release_manifest.py's reader silently accepted it (the duplicate won by
order, the bare line was skipped), so the build could pick an arbitrary version.

Run:  python3 -m unittest discover -s scripts/tests -p test_version_properties.py -q
"""
from __future__ import annotations

import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPTS = os.path.dirname(HERE)
ROOT = os.path.dirname(SCRIPTS)
sys.path.insert(0, SCRIPTS)

from check_version_properties import (  # noqa: E402
    VersionPropertiesError,
    parse_version_properties,
)

VALID = """\
# comment
PRODUCT_NAME=SpektraShot
VERSION_NAME=R9.9.2-rc-film-mech
VERSION_CODE=28
VERSION_CHANNEL=INTERNAL_QA
"""


class VersionPropertiesTest(unittest.TestCase):
    def test_repository_file_is_valid(self):
        with open(os.path.join(ROOT, "version.properties"), encoding="utf-8") as f:
            props = parse_version_properties(f.read())
        self.assertEqual(set(props), {"PRODUCT_NAME", "VERSION_NAME", "VERSION_CODE", "VERSION_CHANNEL"})
        self.assertGreater(int(props["VERSION_CODE"]), 0)

    def test_valid_fixture_parses(self):
        props = parse_version_properties(VALID)
        self.assertEqual(props["VERSION_CODE"], "28")
        self.assertEqual(props["VERSION_NAME"], "R9.9.2-rc-film-mech")

    def test_duplicate_version_code_is_rejected(self):
        text = VALID + "VERSION_CODE=29\n"
        with self.assertRaises(VersionPropertiesError) as ctx:
            parse_version_properties(text)
        self.assertIn("duplicate key 'VERSION_CODE'", str(ctx.exception))

    def test_bare_head_line_is_rejected(self):
        text = VALID + "HEAD\n"
        with self.assertRaises(VersionPropertiesError) as ctx:
            parse_version_properties(text)
        self.assertIn("bare line without '='", str(ctx.exception))

    def test_bare_head_value_is_rejected(self):
        text = VALID.replace("VERSION_NAME=R9.9.2-rc-film-mech", "VERSION_NAME=HEAD")
        with self.assertRaises(VersionPropertiesError) as ctx:
            parse_version_properties(text)
        self.assertIn("placeholder", str(ctx.exception))

    def test_missing_key_is_rejected(self):
        text = "\n".join(l for l in VALID.splitlines() if not l.startswith("VERSION_CHANNEL=")) + "\n"
        with self.assertRaises(VersionPropertiesError) as ctx:
            parse_version_properties(text)
        self.assertIn("missing required key VERSION_CHANNEL", str(ctx.exception))

    def test_duplicate_other_key_is_rejected(self):
        text = VALID + "PRODUCT_NAME=Other\n"
        with self.assertRaises(VersionPropertiesError) as ctx:
            parse_version_properties(text)
        self.assertIn("duplicate key 'PRODUCT_NAME'", str(ctx.exception))

    def test_unknown_key_is_rejected(self):
        text = VALID + "SOMETHING_ELSE=1\n"
        with self.assertRaises(VersionPropertiesError) as ctx:
            parse_version_properties(text)
        self.assertIn("unknown key 'SOMETHING_ELSE'", str(ctx.exception))

    def test_non_positive_and_non_numeric_code_rejected(self):
        for bad in ("0", "-3", "abc", "1.5", "01", ""):
            text = VALID.replace("VERSION_CODE=28", f"VERSION_CODE={bad}")
            with self.assertRaises(VersionPropertiesError, msg=f"code={bad!r} should be rejected"):
                parse_version_properties(text)

    def test_empty_name_rejected(self):
        text = VALID.replace("VERSION_NAME=R9.9.2-rc-film-mech", "VERSION_NAME=")
        with self.assertRaises(VersionPropertiesError) as ctx:
            parse_version_properties(text)
        self.assertIn("VERSION_NAME is empty", str(ctx.exception))

    def test_cli_exit_codes(self):
        with tempfile.TemporaryDirectory() as td:
            good = os.path.join(td, "good.properties")
            with open(good, "w", encoding="utf-8") as f:
                f.write(VALID)
            bad = os.path.join(td, "bad.properties")
            with open(bad, "w", encoding="utf-8") as f:
                f.write(VALID + "VERSION_CODE=30\nHEAD\n")

            script = os.path.join(SCRIPTS, "check_version_properties.py")
            r_good = subprocess.run([sys.executable, script, good], capture_output=True, text=True)
            self.assertEqual(r_good.returncode, 0, r_good.stderr)
            self.assertIn("OK version.properties", r_good.stdout)

            r_bad = subprocess.run([sys.executable, script, bad], capture_output=True, text=True)
            self.assertEqual(r_bad.returncode, 1)
            self.assertIn("duplicate key 'VERSION_CODE'", r_bad.stderr)
            self.assertIn("bare line without '='", r_bad.stderr)


if __name__ == "__main__":
    unittest.main()
