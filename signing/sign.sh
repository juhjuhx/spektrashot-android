#!/usr/bin/env bash
# SpektraShot V20-02: sign the release-candidate APK with an EXTERNAL production key.
# No key material is read from this repository. All secrets come from the file
# named by SPEKTRASHOT_SIGNING_PROPERTIES, which must live outside the repo.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PROPS="${SPEKTRASHOT_SIGNING_PROPERTIES:-}"
# R03-02: explicit input/output contract. Usage:
#   sign.sh <signed-output.apk> [unsigned-input.apk]
# One-arg calls keep the local canonical input for backwards compatibility; a
# trusted signing runner passes the exact downloaded + SHA-verified input as $2
# so it never silently signs a different file in a fresh checkout.
UNSIGNED="${2:-$ROOT_DIR/app/build/outputs/apk/release/app-release-unsigned.apk}"
OUT="${1:-$ROOT_DIR/app/build/outputs/apk/release/app-release.apk}"

# F-02 (V20 independent audit): discover apksigner from the Android SDK so this
# works on both Windows hosts and GitHub ubuntu runners. No hardcoded user path.
discover_apksigner() {
  local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  [[ -n "$sdk" && -d "$sdk/build-tools" ]] || return 1
  local bt
  for bt in $(ls -1 "$sdk/build-tools" | sort -Vr); do
    if [[ -f "$sdk/build-tools/$bt/apksigner" ]]; then
      echo "$sdk/build-tools/$bt/apksigner"; return 0
    fi
    if [[ -f "$sdk/build-tools/$bt/apksigner.bat" ]]; then
      echo "$sdk/build-tools/$bt/apksigner.bat"; return 0
    fi
  done
  return 1
}
APKSIGNER="${APKSIGNER:-$(discover_apksigner || true)}"
if [[ -z "$APKSIGNER" ]]; then
  echo "ERROR: apksigner not found. Set APKSIGNER=<path to apksigner> or ANDROID_HOME/ANDROID_SDK_ROOT." >&2
  exit 6
fi

if [[ -z "$PROPS" || ! -f "$PROPS" ]]; then
  echo "SIGNING_PENDING: SPEKTRASHOT_SIGNING_PROPERTIES is unset or file missing." >&2
  echo "No production key supplied — refusing to sign. (Use the unsigned RC.)" >&2
  exit 2
fi
if [[ ! -f "$UNSIGNED" ]]; then
  echo "ERROR: unsigned APK not found: $UNSIGNED (run ./gradlew :app:assembleRelease)" >&2
  exit 3
fi

# Read the four required keys from the external properties file.
get() { grep -E "^$1=" "$PROPS" | head -1 | cut -d= -f2-; }
STORE_FILE="$(get storeFile)"; STORE_PASS="$(get storePassword)"
KEY_ALIAS="$(get keyAlias)"; KEY_PASS="$(get keyPassword)"
for v in "$STORE_FILE" "$STORE_PASS" "$KEY_ALIAS" "$KEY_PASS"; do
  [[ -n "$v" ]] || { echo "ERROR: signing properties file is incomplete" >&2; exit 4; }
done
[[ -f "$STORE_FILE" ]] || { echo "ERROR: storeFile does not exist" >&2; exit 5; }

# F8: refuse to write over the input, and never leave a half-written artifact.
#
# `sign.sh <path>/app-release-unsigned.apk` used to resolve OUT == UNSIGNED, sign in
# place, and destroy the unsigned RC the whole release process is built around. And
# a failed signing run left a 0-byte file at OUT that downstream tooling could pick
# up as "the release APK".
OUT_DIR="$(dirname "$OUT")"
UNSIGNED_DIR="$(dirname "$UNSIGNED")"
if [[ "$(cd "$OUT_DIR" 2>/dev/null && pwd)/$(basename "$OUT")" == \
      "$(cd "$UNSIGNED_DIR" && pwd)/$(basename "$UNSIGNED")" ]]; then
  echo "ERROR: refusing to sign in place — the output path is the unsigned input." >&2
  echo "       OUT = $OUT" >&2
  echo "       Give a distinct output path: signing/sign.sh <signed.apk> [unsigned.apk]" >&2
  exit 7
fi

TMP_OUT="${OUT}.signing-tmp.$$"
# apksigner also emits a v4 ".idsig" companion next to its output; clean both so a
# failed or completed run never leaves signing scaffolding in the artifact directory.
cleanup() { rm -f "$TMP_OUT" "$TMP_OUT.idsig"; }
trap cleanup EXIT

# F15: hand the passwords to apksigner through the environment, not argv, so they
# are not visible in the process table for the duration of the run.
export SPEKTRASHOT_KS_PASS="$STORE_PASS"
export SPEKTRASHOT_KEY_PASS="$KEY_PASS"

# Sign to a temp path and move into place only on success, so a failure can never
# leave a partial artifact at OUT.
"$APKSIGNER" sign \
  --ks "$STORE_FILE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "env:SPEKTRASHOT_KS_PASS" \
  --key-pass "env:SPEKTRASHOT_KEY_PASS" \
  --out "$TMP_OUT" \
  "$UNSIGNED"

if [[ ! -s "$TMP_OUT" ]]; then
  echo "ERROR: apksigner produced no output — refusing to publish an empty artifact." >&2
  exit 8
fi
mv -f "$TMP_OUT" "$OUT"
rm -f "$TMP_OUT.idsig"
trap - EXIT
echo "SIGNED: $OUT"
echo "NOTE: verify with signing/verify.sh before any distribution."
