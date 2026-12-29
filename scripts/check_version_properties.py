#!/usr/bin/env python3
"""Strict single-key validation for version.properties.

Issue #43 R3: a merge left version.properties with a duplicated VERSION_CODE line
and a bare `HEAD` line, and the build silently took the last value. version.properties
is the single source of truth for product/version identity (BuildConfig, versionName,
versionCode, release tag), so it must parse to exactly the four declared keys, each
exactly once, with no bare/placeholder lines.

`read_version_properties()` in emit_release_manifest.py historically skipped every
line without '=', which is exactly how the bare `HEAD` line survived unnoticed.

Usage:
    python3 scripts/check_version_properties.py [path]
Exit 0 = valid, 1 = invalid (reason printed to stderr).
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

REQUIRED_KEYS = ("PRODUCT_NAME", "VERSION_NAME", "VERSION_CODE", "VERSION_CHANNEL")
PLACEHOLDERS = {"HEAD", "TODO", "TBD", "UNKNOWN", "PLACEHOLDER"}


class VersionPropertiesError(ValueError):
    """Raised when version.properties violates the single-source contract."""


def parse_version_properties(text: str) -> dict[str, str]:
    """Parse and strictly validate version.properties text.

    Rules:
      * blank lines and `#` comments are ignored
      * every other line must be `KEY=VALUE`
      * no bare line without '=' (the historical `HEAD` line)
      * no empty key, no duplicate key
      * exactly the four required keys (no unknown keys)
      * VERSION_CODE is a positive decimal integer
      * VERSION_NAME / VERSION_CHANNEL / PRODUCT_NAME are non-empty, no whitespace,
        and not placeholder tokens
    """
    props: dict[str, str] = {}
    seen: dict[str, int] = {}
    errors: list[str] = []

    for lineno, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "=" not in line:
            errors.append(f"line {lineno}: bare line without '=': {raw!r}")
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        value = value.strip()
        if not key:
            errors.append(f"line {lineno}: empty key")
            continue
        if key in seen:
            errors.append(
                f"line {lineno}: duplicate key {key!r} (first defined at line {seen[key]})"
            )
            continue
        seen[key] = lineno
        props[key] = value

    for key in REQUIRED_KEYS:
        if key not in props:
            errors.append(f"missing required key {key}")
            continue
        value = props[key]
        if not value:
            errors.append(f"{key} is empty")
        elif value.upper() in PLACEHOLDERS:
            errors.append(f"{key} contains placeholder value {value!r}")
        elif any(ch.isspace() for ch in value):
            errors.append(f"{key} contains whitespace: {value!r}")

    for key in sorted(set(props) - set(REQUIRED_KEYS)):
        errors.append(f"unknown key {key!r} (only {', '.join(REQUIRED_KEYS)} are allowed)")

    code = props.get("VERSION_CODE", "")
    if code and not re.fullmatch(r"[1-9][0-9]*", code):
        errors.append(
            f"VERSION_CODE must be a positive decimal integer without leading zeros: {code!r}"
        )

    if errors:
        raise VersionPropertiesError("; ".join(errors))
    return props


def validate_version_properties_file(path: Path) -> dict[str, str]:
    try:
        text = path.read_text(encoding="utf-8")
    except OSError as exc:
        raise VersionPropertiesError(f"cannot read {path}: {exc}") from exc
    return parse_version_properties(text)


def main(argv: list[str] | None = None) -> int:
    default = Path(__file__).resolve().parent.parent / "version.properties"
    ap = argparse.ArgumentParser(description="Validate version.properties strictly.")
    ap.add_argument("path", nargs="?", default=str(default))
    args = ap.parse_args(argv)

    try:
        props = validate_version_properties_file(Path(args.path))
    except VersionPropertiesError as exc:
        print(f"INVALID version.properties: {exc}", file=sys.stderr)
        return 1
    print(
        "OK version.properties: "
        f"{props['PRODUCT_NAME']} {props['VERSION_NAME']} vc{props['VERSION_CODE']} "
        f"[{props['VERSION_CHANNEL']}]"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
