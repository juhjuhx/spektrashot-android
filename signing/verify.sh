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

if "$APKSIGNER" verify "$APK" >/dev/null 2>&1; then
  STATE="SIGNED"
else
  STATE="UNSIGNED_OR_INVALID"
fi

SHA256="$(sha256sum "$APK" | awk '{print $1}')"
SIZE="$(stat -c%s "$APK" 2>/dev/null || stat -f%z "$APK")"

echo "APK: $APK"
echo "SHA-256: $SHA256"
echo "Size: $SIZE bytes"
echo "Signature state: $STATE"
if [[ "$STATE" == "SIGNED" ]]; then
  "$APKSIGNER" verify --print-certs "$APK"
fi

if [[ -n "$RECEIPT" ]]; then
  DN="$([[ "$STATE" == "SIGNED" ]] && "$APKSIGNER" verify --print-certs "$APK" | grep 'certificate DN' | head -1 | cut -d: -f2- | xargs || echo '')"
  CERT_SHA="$([[ "$STATE" == "SIGNED" ]] && "$APKSIGNER" verify --print-certs "$APK" | grep 'SHA-256 digest' | head -1 | awk '{print $NF}' || echo '')"
  cat > "$RECEIPT" <<EOF
{
  "apkPath": "$APK",
  "sha256": "$SHA256",
  "size": $SIZE,
  "signatureState": "$STATE",
  "signerDn": "$DN",
  "signerCertSha256": "$CERT_SHA",
  "note": "Receipt records identity only. No signing key or password is stored."
}
EOF
  echo "Receipt written: $RECEIPT"
fi

# Exit 0 only for a signed APK; unsigned RC verification still prints its identity.
[[ "$STATE" == "SIGNED" ]]
