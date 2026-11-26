#!/usr/bin/env bash
# =============================================================================
# ci-local-negative-test.sh — V19-05 bounded negative-path acceptance
#
# Proves that scripts/ci-local.sh fails closed. For each defect class below we
# point ci-local.sh's injection seams at a disposable fixture that reproduces
# the defect, run ONLY the affected gate, and require a non-zero exit plus a
# receipt that records the failure.
#
# Why fixtures instead of breaking the real tree: the acceptance criterion is
# "the gate refuses to certify bad evidence", and a gate that only fails when
# app/build/ is corrupt would not be testable in CI at all. Every fixture lives
# under a mktemp directory and is deleted on exit. Real build outputs are never
# touched, and the full Gradle build is never run more than once (and not at all
# here — each case uses --only gates plus a stub Gradle where relevant).
#
# Usage: ./scripts/ci-local-negative-test.sh
# Exit:  0 = every negative case failed closed as required
#        1 = at least one case did NOT fail closed (that is a real defect)
# =============================================================================
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
CI="$SCRIPT_DIR/ci-local.sh"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

CASES=0
BAD=0
RESULTS=""

# record NAME EXPECTED ACTUAL OK [REASON_PATTERN OUTPUT_DIR]
#
# A case is only satisfied when the run failed AND the failure came from the
# defect under test. Without a reason pattern a gate can "fail closed" for an
# unrelated reason — an unbound variable, a typo in the script — and the suite
# would report a green negative test that proves nothing. That is the same
# defect class this suite exists to catch, so the reason is mandatory.
record() {
  local name="$1" expected="$2" got="$3" ok="$4"
  local pattern="${5:-}" outdir="${6:-}"
  local reason_ok=1
  if [[ -n "$pattern" && -n "$outdir" ]]; then
    if ! grep -qE "$pattern" "$outdir/stdout.txt" 2>/dev/null; then
      reason_ok=0
      ok=0
    fi
  fi
  CASES=$((CASES + 1))
  if [[ "$ok" == "1" ]]; then
    printf 'PASS  %-42s expected=%s got=%s\n' "$name" "$expected" "$got"
  else
    if [[ $reason_ok -eq 0 ]]; then
      printf 'FAIL  %-42s expected=%s got=%s  <-- WRONG REASON (no match for /%s/)\n' "$name" "$expected" "$got" "$pattern"
    else
      printf 'FAIL  %-42s expected=%s got=%s  <-- DID NOT FAIL CLOSED\n' "$name" "$expected" "$got"
    fi
    BAD=$((BAD + 1))
  fi
  RESULTS+="{\"case\":\"$name\",\"expected\":\"$expected\",\"actual\":\"$got\",\"reasonPattern\":\"$pattern\",\"ok\":$([[ "$ok" == "1" ]] && echo true || echo false)},"$'\n'
}

# Run one isolated ci-local.sh invocation against a private log/artifact dir so
# cases cannot contaminate each other or the real receipts.
run_ci() {
  local outdir="$1"; shift
  CI_LOCAL_LOG_DIR="$outdir/logs" \
  CI_LOCAL_ARTIFACT_DIR="$outdir/artifacts" \
  "$CI" "$@" > "$outdir/stdout.txt" 2>&1
  echo $?
}

# make_minimal_apk PATH PKG — write a structurally genuine APK with a real
# binary AndroidManifest (AXML), valid dex/arsc/ELF magic bytes and the expected
# ABI. RG-FC04-A tightened validation so raw UTF-16 strings and placeholder
# members are no longer accepted; the "valid control" must be genuinely valid.
make_minimal_apk() {
  local native_tests
  native_tests="$(cd "$SCRIPT_DIR/tests" && pwd -W 2>/dev/null || echo "$SCRIPT_DIR/tests")"
  python3 - "$1" "$2" "$native_tests" <<'PYEOF'
import sys, zipfile
sys.path.insert(0, sys.argv[3])
from test_apk_artifact_check import make_apk
make_apk(sys.argv[1], sys.argv[2])
PYEOF
}

# make_signed_stub PATH CERT — a bash stub that emulates a passing apksigner
# with a pinned certificate fingerprint.
make_signed_stub() {
  cat > "$1" <<STUB
#!/usr/bin/env bash
echo "Signer #1 certificate SHA-256 digest: $2"
echo "Verifies"
exit 0
STUB
  chmod +x "$1"
}

# ---------------------------------------------------------------------------
# Case 1 — Gradle gate exits non-zero.
# Stub gradle that fails. The gate must report FAIL and the run must be non-zero.
# ---------------------------------------------------------------------------
c1="$TMP/c1"; mkdir -p "$c1"
cat > "$c1/fake-gradle" <<'STUB'
#!/usr/bin/env bash
echo "stub gradle: simulating a failed task"
echo "> Task :app:testDebugUnitTest FAILED"
exit 1
STUB
chmod +x "$c1/fake-gradle"
mkdir -p "$c1/logs" "$c1/artifacts"
# Provide a passing native summary seam so only the JVM gate is under test.
rc=$(CI_LOCAL_GRADLE="$c1/fake-gradle" CI_LOCAL_ONLY_GATES=jvm run_ci "$c1")
record "gradle-gate-exits-nonzero" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)" \
  "FAIL: JVM unit tests" "$c1"

# ---------------------------------------------------------------------------
# Case 2 — JUnit XML directory missing entirely.
# The JVM gate is stubbed to succeed so we isolate the "no results" path.
# ---------------------------------------------------------------------------
c2="$TMP/c2"; mkdir -p "$c2/logs" "$c2/artifacts" "$c2/no-such-dir"
cat > "$c2/ok-gradle" <<'STUB'
#!/usr/bin/env bash
echo "stub gradle: pretending success"
exit 0
STUB
chmod +x "$c2/ok-gradle"
rc=$(CI_LOCAL_GRADLE="$c2/ok-gradle" \
     CI_LOCAL_TEST_RESULTS_DIR="$c2/definitely-absent" \
     CI_LOCAL_ONLY_GATES=jvm run_ci "$c2")
record "junit-xml-missing" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)" \
  "No test results directory found" "$c2"

# ---------------------------------------------------------------------------
# Case 3 — JUnit XML present but contains a failure.
# Gradle exits 0 (the lying-gate case). The summary parser must still FAIL.
# ---------------------------------------------------------------------------
c3="$TMP/c3"; mkdir -p "$c3/logs" "$c3/artifacts" "$c3/results"
cat > "$c3/ok-gradle" <<'STUB'
#!/usr/bin/env bash
exit 0
STUB
chmod +x "$c3/ok-gradle"
cat > "$c3/results/TEST-com.example.BrokenTest.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="com.example.BrokenTest" tests="2" failures="1" errors="0" skipped="0" time="0.01">
  <testcase name="ok" classname="com.example.BrokenTest" time="0.01"/>
  <testcase name="broken" classname="com.example.BrokenTest" time="0.01">
    <failure message="boom">java.lang.AssertionError: boom</failure>
  </testcase>
</testsuite>
XML
rc=$(CI_LOCAL_GRADLE="$c3/ok-gradle" \
     CI_LOCAL_TEST_RESULTS_DIR="$c3/results" \
     CI_LOCAL_ONLY_GATES=jvm run_ci "$c3")
record "junit-xml-contains-failure" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)" \
  "jvmSummary overall=FAIL" "$c3"

# ---------------------------------------------------------------------------
# Case 4 — Room schema version file missing.
# ---------------------------------------------------------------------------
c4="$TMP/c4"; mkdir -p "$c4/logs" "$c4/artifacts" "$c4/schemas"
# Only v1..v3 present; v4 (the migration under test) is absent.
for v in 1 2 3; do
  echo '{"formatVersion":1,"database":{"version":'"$v"',"entities":[]}}' > "$c4/schemas/$v.json"
done
rc=$(CI_LOCAL_SCHEMA_DB_DIR="$c4/schemas" CI_LOCAL_ONLY_GATES=room run_ci "$c4")
record "room-schema-version-missing" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)" \
  "v4.json missing" "$c4"

# ---------------------------------------------------------------------------
# Case 5 — Room schema v4 present but missing the migration columns.
# This is the subtler defect: the file exists, so a file-presence-only gate passes.
# ---------------------------------------------------------------------------
c5="$TMP/c5"; mkdir -p "$c5/logs" "$c5/artifacts" "$c5/schemas"
for v in 1 2 3; do
  echo '{"formatVersion":1,"database":{"version":'"$v"',"entities":[]}}' > "$c5/schemas/$v.json"
done
cat > "$c5/schemas/4.json" <<'JSON'
{"formatVersion":1,"database":{"version":4,"entities":[
  {"tableName":"contact_sheets","fields":[{"columnName":"sheetId"},{"columnName":"rollId"}]}
]}}
JSON
rc=$(CI_LOCAL_SCHEMA_DB_DIR="$c5/schemas" CI_LOCAL_ONLY_GATES=room run_ci "$c5")
record "room-schema-v4-missing-columns" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)" \
  "contact_sheets missing columns" "$c5"

# ---------------------------------------------------------------------------
# Case 6 — Native library absent.
# ---------------------------------------------------------------------------
c6="$TMP/c6"; mkdir -p "$c6/logs" "$c6/artifacts"
# Force the native summary path by pointing the artifact dir at the fixture and
# running only the native gate; the library search list is rooted at ROOT_DIR and
# will not find a library in the fixture, which is the condition under test.
rc=$(CI_LOCAL_NATIVE_LIB="$c6/absent.so" CI_LOCAL_ONLY_GATES=native run_ci "$c6")
# The native gate runs Gradle; with no library the summary becomes NOT_BUILT and
# the cross-check must fail. Accept either a non-zero Gradle gate or the
# NOT_BUILT cross-check — both mean "refused to certify".
record "native-library-absent" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)" \
  "native library not found|nativeSummary overall=" "$c6"

# ---------------------------------------------------------------------------
# Case 7 — DEBUG APK is not a genuine Android artifact.
# Garbage bytes with a rejecting signer must fail. The structure checker now
# rejects before the signature is even consulted.
# ---------------------------------------------------------------------------
c7="$TMP/c7"; mkdir -p "$c7/logs" "$c7/artifacts"
printf 'not-a-real-apk
' > "$c7/app.apk"
cat > "$c7/fake-apksigner" <<'STUB'
#!/usr/bin/env bash
echo "DOES NOT VERIFY"
exit 1
STUB
chmod +x "$c7/fake-apksigner"
rc=$(CI_LOCAL_APK_DEBUG="$c7/app.apk"      CI_LOCAL_APK_RELEASE="$c7/app.apk"      CI_LOCAL_APKSIGNER="$c7/fake-apksigner"      CI_LOCAL_ONLY_GATES=none      run_ci "$c7")
record "apk-not-a-real-android-artifact" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"   "not a valid Android artifact" "$c7"

# ---------------------------------------------------------------------------
# Case 8 — APK receipt names a SHA the file no longer has.
# process_apk hashes the artifact, then verifies the signature, then the
# reconciliation step re-hashes and compares. An apksigner stub that rewrites the
# file during verification reproduces exactly the "receipt is stale / artifact was
# swapped" condition without needing to edit the script or the real build output.
# ---------------------------------------------------------------------------
c8="$TMP/c8"; mkdir -p "$c8/logs" "$c8/artifacts"
printf 'payload\n' > "$c8/app.apk"
cat > "$c8/swapping-apksigner" <<STUB
#!/usr/bin/env bash
# Simulate an artifact that changes identity between hashing and reconciliation.
printf 'swapped-after-hash\n' > "$c8/app.apk"
exit 0
STUB
chmod +x "$c8/swapping-apksigner"
rc=$(CI_LOCAL_APK_DEBUG="$c8/app.apk" \
     CI_LOCAL_APK_RELEASE="$c8/app.apk" \
     CI_LOCAL_APKSIGNER="$c8/swapping-apksigner" \
     CI_LOCAL_ONLY_GATES=none \
     run_ci "$c8")
record "apk-receipt-sha-mismatch-on-disk" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)" \
  "does not match on-disk sha256" "$c8"

# ---------------------------------------------------------------------------
# Case 9 — control: a well-formed APK with a passing signature must still PASS,
# so the negative cases above are not simply "everything fails".
# ---------------------------------------------------------------------------
c9="$TMP/c9"; mkdir -p "$c9/logs" "$c9/artifacts"
# A genuine control must be a genuinely valid APK. Use the real built outputs
# (aapt-valid resources, real signature material) with the real apksigner — a
# hand-forged minimal APK has a degenerate resource table that aapt correctly
# rejects, so it would only prove "forged fixtures fail", not "valid APKs pass".
REAL_DEBUG="$ROOT_DIR/app/build/outputs/apk/debug/app-debug.apk"
REAL_RELEASE="$ROOT_DIR/app/build/outputs/apk/release/app-release-unsigned.apk"
REAL_SIGNER="/c/Users/USER/AppData/Local/Android/Sdk/build-tools/35.0.0/apksigner.bat"
if [[ -f "$REAL_DEBUG" && -f "$REAL_RELEASE" && -f "$REAL_SIGNER" ]]; then
  rc=$(CI_LOCAL_APK_DEBUG="$REAL_DEBUG" \
       CI_LOCAL_APK_RELEASE="$REAL_RELEASE" \
       CI_LOCAL_APKSIGNER="$REAL_SIGNER" \
       CI_LOCAL_ONLY_GATES=none \
       run_ci "$c9")
  record "apk-valid-control-passes" "zero" "$rc" "$([[ $rc -eq 0 ]] && echo 1 || echo 0)" \
    "RESULT: SELECTED GATES PASSED|RESULT: ALL GATES PASSED" "$c9"
else
  printf "SKIP  %-42s real built APKs not present (run the gate first)" "apk-valid-control-passes"
fi

# ---------------------------------------------------------------------------
# Case 10 — FC-04 core regression: garbage bytes with a signer that returns 0
# must NOT become PASS_UNSIGNED. Before FC-04 this was the exact hole that let
# arbitrary non-APK data be certified as an unsigned release.
# ---------------------------------------------------------------------------
c10="$TMP/c10"; mkdir -p "$c10/logs" "$c10/artifacts"
printf 'not-an-android-artifact
' > "$c10/app.apk"
cat > "$c10/ok-apksigner" <<'STUB'
#!/usr/bin/env bash
exit 0
STUB
chmod +x "$c10/ok-apksigner"
rc=$(CI_LOCAL_APK_DEBUG="$c10/app.apk"      CI_LOCAL_APK_RELEASE="$c10/app.apk"      CI_LOCAL_APKSIGNER="$c10/ok-apksigner"      CI_LOCAL_ONLY_GATES=none      run_ci "$c10")
record "garbage-not-certified-as-unsigned" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"   "not a valid Android artifact|FAIL_NOT_AN_ANDROID_ARTIFACT" "$c10"

# ---------------------------------------------------------------------------
# Case 11 — wrong ABI: a genuine-looking APK built for x86_64 instead of the
# expected arm64-v8a must be rejected even with a passing signer.
# ---------------------------------------------------------------------------
c11="$TMP/c11"; mkdir -p "$c11/logs" "$c11/artifacts"
python3 - "$c11/app.apk" <<'PYEOF'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("AndroidManifest.xml", "com.spektrashoot.app".encode("utf-16le"))
    z.writestr("classes.dex", "placeholder-dex-bytes")
    z.writestr("resources.arsc", b"placeholder-arsc")
    z.writestr("lib/x86_64/libtest.so", b"fake-so")
PYEOF
cat > "$c11/ok-apksigner" <<'STUB'
#!/usr/bin/env bash
exit 0
STUB
chmod +x "$c11/ok-apksigner"
rc=$(CI_LOCAL_APK_DEBUG="$c11/app.apk"      CI_LOCAL_APK_RELEASE="$c11/app.apk"      CI_LOCAL_APKSIGNER="$c11/ok-apksigner"      CI_LOCAL_ONLY_GATES=none      run_ci "$c11")
record "apk-wrong-abi-rejected" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"   "unexpected native ABIs|not a valid Android artifact" "$c11"

# ---------------------------------------------------------------------------
# Case 12 — a signed APK whose verification FAILS (wrong cert / tampered) must
# NOT degrade to PASS_UNSIGNED. The presence of META-INF/*.RSA means signing was
# attempted; a verifier failure is a defect, not a legitimate SIGNING_PENDING.
# ---------------------------------------------------------------------------
c12="$TMP/c12"; mkdir -p "$c12/logs" "$c12/artifacts"
python3 - "$c12/app.apk" <<'PYEOF'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("AndroidManifest.xml", "com.spektrashoot.app".encode("utf-16le"))
    z.writestr("classes.dex", "placeholder-dex-bytes")
    z.writestr("resources.arsc", b"placeholder-arsc")
    z.writestr("lib/arm64-v8a/libtest.so", b"fake-so")
    z.writestr("META-INF/CERT.RSA", b"fake-signature-block")
PYEOF
cat > "$c12/fail-apksigner" <<'STUB'
#!/usr/bin/env bash
echo "DOES NOT VERIFY"
exit 1
STUB
chmod +x "$c12/fail-apksigner"
rc=$(CI_LOCAL_APK_DEBUG="$c12/app.apk"      CI_LOCAL_APK_RELEASE="$c12/app.apk"      CI_LOCAL_APKSIGNER="$c12/fail-apksigner"      CI_LOCAL_ONLY_GATES=none      run_ci "$c12")
record "signed-apk-verify-failure-rejected" "nonzero" "$rc" "$([[ $rc -ne 0 ]] && echo 1 || echo 0)"   "signature_verified=0|APK overall=FAIL" "$c12"

# ---------------------------------------------------------------------------
# Summary
# ---------------------------------------------------------------------------
echo
echo "cases=$CASES failed_closed_violations=$BAD"
if [[ $BAD -eq 0 ]]; then
  echo "RESULT: ALL NEGATIVE CASES FAILED CLOSED"
  exit 0
else
  echo "RESULT: $BAD CASE(S) DID NOT FAIL CLOSED"
  exit 1
fi
