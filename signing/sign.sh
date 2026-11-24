#!/usr/bin/env bash
# SpektraShot V20-02: sign the release-candidate APK with an EXTERNAL production key.
# No key material is read from this repository. All secrets come from the file
# named by SPEKTRASHOT_SIGNING_PROPERTIES, which must live outside the repo.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PROPS="${SPEKTRASHOT_SIGNING_PROPERTIES:-}"
APKSIGNER="${APKSIGNER:-/c/Users/USER/AppData/Local/Android/Sdk/build-tools/30.0.3/apksigner.bat}"
UNSIGNED="$ROOT_DIR/app/build/outputs/apk/release/app-release-unsigned.apk"
OUT="${1:-$ROOT_DIR/app/build/outputs/apk/release/app-release.apk}"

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

"$APKSIGNER" sign \
  --ks "$STORE_FILE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$STORE_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --out "$OUT" \
  "$UNSIGNED"
echo "SIGNED: $OUT"
echo "NOTE: verify with signing/verify.sh before any distribution."
