#!/usr/bin/env bash
# SpektraShot V20-02: verify APK signature and emit a certificate-fingerprint receipt.
# Usage: signing/verify.sh <apk> [receipt.json]
set -euo pipefail

APK="${1:?usage: verify.sh <apk> [receipt.json]}"
RECEIPT="${2:-}"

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

[[ -f "$APK" ]] || { echo "ERROR: APK not found: $APK" >&2; exit 3; }

# F7: three distinct outcomes, not two.
#
# "SIGNED" previously covered a debug-signed artifact, so a debug APK produced a
# receipt saying SIGNED and could be mistaken for a production build. And
# "UNSIGNED_OR_INVALID" conflated "no signature at all" with "signature present but
# broken" — different problems needing different fixes.
if "$APKSIGNER" verify "$APK" >/dev/null 2>&1; then
  DN_RAW="$("$APKSIGNER" verify --print-certs "$APK" 2>/dev/null | grep 'certificate DN' | head -1 | cut -d: -f2- | xargs || true)"
  if [[ "$DN_RAW" == *"CN=Android Debug"* ]]; then
    STATE="DEBUG_SIGNED"
  else
    STATE="SIGNED"
  fi
else
  # A zip with no META-INF signature is UNSIGNED; a zip that claims one but fails
  # verification is INVALID. apksigner says which.
  #
  # Capture first, then match. Piping into `grep -q` closes the pipe as soon as it
  # matches, apksigner then dies of SIGPIPE, and `set -o pipefail` propagates that
  # as a failed pipeline — so the match was reported as a miss and every unsigned
  # APK came back INVALID.
  VERIFY_ERR="$("$APKSIGNER" verify "$APK" 2>&1 || true)"
  if [[ "$VERIFY_ERR" == *"Missing META-INF"* ]]; then
    STATE="UNSIGNED"
  else
    STATE="INVALID"
  fi
fi

SHA256="$(sha256sum "$APK" | awk '{print $1}')"
SIZE="$(stat -c%s "$APK" 2>/dev/null || stat -f%z "$APK")"

echo "APK: $APK"
echo "SHA-256: $SHA256"
echo "Size: $SIZE bytes"
echo "Signature state: $STATE"
if [[ "$STATE" == "SIGNED" || "$STATE" == "DEBUG_SIGNED" ]]; then
  "$APKSIGNER" verify --print-certs "$APK"
fi

if [[ -n "$RECEIPT" ]]; then
  DN="$([[ "$STATE" == "SIGNED" || "$STATE" == "DEBUG_SIGNED" ]] && "$APKSIGNER" verify --print-certs "$APK" | grep 'certificate DN' | head -1 | cut -d: -f2- | xargs || echo '')"
  CERT_SHA="$([[ "$STATE" == "SIGNED" || "$STATE" == "DEBUG_SIGNED" ]] && "$APKSIGNER" verify --print-certs "$APK" | grep 'SHA-256 digest' | head -1 | awk '{print $NF}' || echo '')"
  # F7: emit through python, not a shell heredoc. A Windows backslash path made
  # `sha256sum` prefix an escape marker (recording "\da3bafe8...") and made the
  # heredoc produce invalid JSON (Invalid \escape).
  APK_PATH="$APK" RECEIPT_PATH="$RECEIPT" STATE="$STATE" SHA="$SHA256" \
  SIZE="$SIZE" DN="$DN" CERT_SHA="$CERT_SHA" python3 - <<'PYEOF'
import json, os
doc = {
    "apkPath": os.environ["APK_PATH"],
    "sha256": os.environ["SHA"],
    "size": int(os.environ["SIZE"]),
    "signatureState": os.environ["STATE"],
    "signerDn": os.environ["DN"],
    "signerCertSha256": os.environ["CERT_SHA"],
    "note": "Receipt records identity only. No signing key or password is stored.",
}
with open(os.environ["RECEIPT_PATH"], "w", encoding="utf-8", newline="\n") as f:
    json.dump(doc, f, ensure_ascii=False, indent=2)
    f.write("\n")
PYEOF
  echo "Receipt written: $RECEIPT"
fi

# Exit 0 only for a production-signed APK. A debug signature is not that.
[[ "$STATE" == "SIGNED" ]]
