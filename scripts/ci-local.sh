#!/usr/bin/env bash
# =============================================================================
# ci-local.sh — Local CI replacement for SpektraShot R9.8 Engineering Preview
#
# GitHub Actions is BLOCKED_BILLING (account billing exhausted, zero steps ever
# ran). This script reproduces the CI gate locally so every merge candidate has
# a verifiable build receipt before review.
#
# Usage: ./scripts/ci-local.sh [--no-native] [--skip-apk]
#
# Exit codes:
#   0 = all gates passed
#   1 = one or more gates failed
#
# Authorities:
#   AGENTS.md §5 — build gate: ./gradlew :app:testDebugUnitTest :app:lintDebug
#           :app:assembleDebug --no-daemon → BUILD SUCCESSFUL + 0 failures
# =============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
LOG_DIR="${CI_LOCAL_LOG_DIR:-$ROOT_DIR/.agent-state/logs}"
ARTIFACT_DIR="${CI_LOCAL_ARTIFACT_DIR:-$ROOT_DIR/.agent-state/artifacts/ci-local}"
export CI_LOCAL_LOG_DIR LOG_DIR CI_LOCAL_ARTIFACT_DIR ARTIFACT_DIR
mkdir -p "$LOG_DIR" "$ARTIFACT_DIR"

# -----------------------------------------------------------------------------
# Injection seams (V19-05).
#
# Every gate below reads its input through one of these variables. The defaults
# are the real build outputs, so a normal run is unaffected. The negative-path
# acceptance suite (scripts/ci-local-negative-test.sh) overrides them to point at
# disposable fixtures, which lets us prove each gate fails closed WITHOUT
# corrupting app/build/ and without running the full Gradle build seven times.
#
# Rule: a gate must never treat a missing input as a pass. If a seam points at
# nothing, the gate has to fail.
# -----------------------------------------------------------------------------
GRADLE_CMD="${CI_LOCAL_GRADLE:-./gradlew}"
PYTHON_CMD="${CI_LOCAL_PYTHON:-python3}"

# -----------------------------------------------------------------------------
# Portable Android SDK / NDK / apksigner discovery (RG21-04).
#
# V20 left three absolute Windows user paths hardcoded in this script, so the
# gate could only ever pass on the original author's machine — the exact defect
# class the owner asked to fix ("SDK/NDK/apksigner path probing, no hardcoded
# user paths"). Resolution order is: explicit CI_LOCAL_* seam -> ANDROID_SDK_ROOT
# / ANDROID_HOME -> standard per-OS install locations. Nothing user-specific
# remains below.
# -----------------------------------------------------------------------------
discover_android_sdk() {
  local candidate
  for candidate in "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}" \
                   "${LOCALAPPDATA:-}/Android/Sdk" \
                   "$HOME/Android/Sdk" \
                   "$HOME/Library/Android/sdk" \
                   "$HOME/.android/sdk"; do
    if [[ -n "$candidate" && -d "$candidate" ]]; then
      printf '%s\n' "$candidate"
      return 0
    fi
  done
  return 1
}

discover_apksigner() {
  local sdk="$1" bt
  # newest build-tools first
  for bt in $(ls -1 "$sdk/build-tools" 2>/dev/null | sort -Vr); do
    if [[ -x "$sdk/build-tools/$bt/apksigner" ]]; then
      printf '%s\n' "$sdk/build-tools/$bt/apksigner"; return 0
    fi
    if [[ -f "$sdk/build-tools/$bt/apksigner.bat" ]]; then
      printf '%s\n' "$sdk/build-tools/$bt/apksigner.bat"; return 0
    fi
  done
  return 1
}

discover_aapt() {
  local sdk="$1" bt
  # newest build-tools first
  for bt in $(ls -1 "$sdk/build-tools" 2>/dev/null | sort -Vr); do
    # On Windows, the extensionless `aapt` is an MSYS shim that Python's
    # subprocess (native Windows CreateProcess) cannot execute (rc=126).
    # Prefer the native aapt.exe so aapt parsing is authoritative.
    if [[ -f "$sdk/build-tools/$bt/aapt.exe" ]]; then
      printf '%s\n' "$sdk/build-tools/$bt/aapt.exe"; return 0
    fi
    if [[ -x "$sdk/build-tools/$bt/aapt" ]]; then
      printf '%s\n' "$sdk/build-tools/$bt/aapt"; return 0
    fi
  done
  return 1
}

discover_ndk_llvm_nm() {
  local sdk="$1" ndk
  for ndk in $(ls -1 "$sdk/ndk" 2>/dev/null | sort -Vr); do
    local p
    for p in "$sdk/ndk/$ndk/toolchains/llvm/prebuilt"/*/bin/llvm-nm; do
      if [[ -x "$p" ]]; then printf '%s\n' "$p"; return 0; fi
    done
  done
  return 1
}

ANDROID_SDK_DISCOVERED="$(discover_android_sdk || true)"

# CI-F03: QA_KEY_PENDING fail-closed — evaluated immediately before SDK discovery.
# When ci-local.sh is invoked by CI without the QA signing key authorized,
# the workflow sets QA_KEY_PENDING=1. Stop here so partial gates
# (ndk, room) never stand in for full PASS. No late rewrite of
# ONLY_GATES/SKIP_APK is permitted — that was the F08 contamination path.
if [[ "${QA_KEY_PENDING:-0}" == "1" ]]; then
  echo "QA_KEY_PENDING: pinned QA signing identity unavailable; full gate not executed" >&2
  exit 78
fi

if [[ -z "$ANDROID_SDK_DISCOVERED" ]]; then
  echo "FATAL: no Android SDK found (set ANDROID_SDK_ROOT or ANDROID_HOME)" >&2
  exit 1
fi

TEST_RESULTS_DIR="${CI_LOCAL_TEST_RESULTS_DIR:-$ROOT_DIR/app/build/test-results/testDebugUnitTest}"
SCHEMA_DB_DIR="${CI_LOCAL_SCHEMA_DB_DIR:-$ROOT_DIR/app/schemas/com.spektrashoot.app.library.FilmRollDatabase}"
APK_DEBUG_PATH="${CI_LOCAL_APK_DEBUG:-$ROOT_DIR/app/build/outputs/apk/debug/app-debug.apk}"
# V20-02/06: release is UNSIGNED by default (SIGNING_PENDING). Prefer a
# production-signed app-release.apk if one was built with an external key,
# otherwise the unsigned RC that assembleRelease now emits.
# R03-01/P0-B: the installable Internal QA APK is a first-class gate artifact
# with its own application id and the same debug-certificate pin.
APK_INTERNAL_QA_PATH="${CI_LOCAL_APK_INTERNAL_QA:-$ROOT_DIR/app/build/outputs/apk/internalQa/app-internalQa.apk}"
APK_RELEASE_PATH="${CI_LOCAL_APK_RELEASE:-}"
if [[ -z "$APK_RELEASE_PATH" ]]; then
  if [[ -f "$ROOT_DIR/app/build/outputs/apk/release/app-release.apk" ]]; then
    APK_RELEASE_PATH="$ROOT_DIR/app/build/outputs/apk/release/app-release.apk"
  else
    APK_RELEASE_PATH="$ROOT_DIR/app/build/outputs/apk/release/app-release-unsigned.apk"
  fi
fi
APK_SIGNER="${CI_LOCAL_APKSIGNER:-$(discover_apksigner "$ANDROID_SDK_DISCOVERED" || true)}"
if [[ -z "$APK_SIGNER" ]]; then
  echo "WARN: apksigner not found under $ANDROID_SDK_DISCOVERED/build-tools — APK signature will be UNVERIFIED" >&2
fi

# FC-04: the artifact-structure checker runs independently of apksigner. A
# signer stub returning 0 must never turn a non-ZIP byte stream into a
# PASS_UNSIGNED. The checker needs only Python's standard library.
APK_CHECKER="${CI_LOCAL_APK_CHECKER:-$SCRIPT_DIR/apk_artifact_check.py}"
# RG-FC04-A/B: explicit defaults (the checker used to read these with Python
# os.environ.get defaults; bash now consumes them directly under `set -u`).
CI_LOCAL_EXPECTED_BASE_PACKAGE="${CI_LOCAL_EXPECTED_BASE_PACKAGE:-com.spektrashoot.app}"
CI_LOCAL_ALLOWED_APP_ID_SUFFIXES="${CI_LOCAL_ALLOWED_APP_ID_SUFFIXES:-debug,internalqa}"
CI_LOCAL_EXPECTED_ABIS="${CI_LOCAL_EXPECTED_ABIS:-arm64-v8a}"
# RG-FC04-A/B: authoritative aapt discovery and certificate pinning. A signed
# APK must be verified against a pinned SHA-256 fingerprint, not a DN substring.
CI_LOCAL_AAPT="${CI_LOCAL_AAPT:-$(discover_aapt "$ANDROID_SDK_DISCOVERED" || true)}"
# Default pins: debug/internal-QA use the Android debug cert; production must
# be supplied by the owner. An unset/placeholder production pin fails closed.
CI_LOCAL_DEBUG_CERT_SHA256="${CI_LOCAL_DEBUG_CERT_SHA256:-9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487}"
CI_LOCAL_RELEASE_CERT_SHA256="${CI_LOCAL_RELEASE_CERT_SHA256:-}"
# R03-01: exact version identity comes from version.properties (the same single
# source of truth app/build.gradle.kts consumes), never from a suffix wildcard.
read_version_property() {
  local key="$1" f="$ROOT_DIR/version.properties"
  if [[ -f "$f" ]]; then
    sed -n "s/^${key}=//p" "$f" | head -1
  fi
}
CI_LOCAL_EXPECTED_VERSION_NAME="${CI_LOCAL_EXPECTED_VERSION_NAME:-$(read_version_property VERSION_NAME)}"
CI_LOCAL_EXPECTED_VERSION_CODE="${CI_LOCAL_EXPECTED_VERSION_CODE:-$(read_version_property VERSION_CODE)}"
CI_LOCAL_REQUIRED_NATIVE_LIBRARIES="${CI_LOCAL_REQUIRED_NATIVE_LIBRARIES:-libspektrafilm_engine.so}"
# At the delivery gate aapt must parse the real AndroidManifest; an omitted
# tool must fail closed rather than silently weaken identity to AXML-only.
CI_LOCAL_REQUIRE_AAPT="${CI_LOCAL_REQUIRE_AAPT:-1}"
export APK_CHECKER CI_LOCAL_EXPECTED_BASE_PACKAGE CI_LOCAL_ALLOWED_APP_ID_SUFFIXES CI_LOCAL_EXPECTED_ABIS CI_LOCAL_AAPT
export CI_LOCAL_DEBUG_CERT_SHA256 CI_LOCAL_RELEASE_CERT_SHA256
export CI_LOCAL_EXPECTED_VERSION_NAME CI_LOCAL_EXPECTED_VERSION_CODE CI_LOCAL_REQUIRED_NATIVE_LIBRARIES CI_LOCAL_REQUIRE_AAPT
# Comma-separated gate selector; empty = run every gate.
ONLY_GATES="${CI_LOCAL_ONLY_GATES:-}"
# A restricted run certifies only the gates it ran, so it may not stand in for the
# whole-tree evidence record.
if [[ -n "$ONLY_GATES" ]]; then gates_restricted=1; else gates_restricted=0; fi
export gates_restricted

# The NDK and Room gates execute inside `bash -c` subshells, which only inherit
# exported variables. Forgetting this is the same defect class as V18-FIX-05
# (unexported ROOT_DIR made the gate check /app/schemas and "pass" verifying
# nothing). Export every seam a subshell gate reads.
export ROOT_DIR SCHEMA_DB_DIR GRADLE_CMD TEST_RESULTS_DIR APK_DEBUG_PATH APK_RELEASE_PATH APK_INTERNAL_QA_PATH APK_SIGNER
export PYTHON_CMD

# F5: fail closed on an unknown gate name.
#
# Previously a typo ("jvmm") matched nothing, so no gate ran, the script exited 0,
# printed "ALL GATES PASSED", and wrote a RECEIPT_OF_RECORD with "gates": [] — a
# receipt that certifies nothing while looking green. Validate every requested name
# against the known set before anything runs.
KNOWN_GATES="ndk,room,jvm,lint,native,apk,tooling"
if [[ -n "$ONLY_GATES" ]]; then
  IFS=',' read -ra _requested <<< "$ONLY_GATES"
  for _g in "${_requested[@]}"; do
    _g="${_g// /}"
    [[ -z "$_g" ]] && continue
    # "none" is the explicit sentinel for "select no Gradle gates". It is used
    # by the negative-path suite to exercise the unconditional APK receipt and
    # reconciliation paths without launching a real build. gate_selected()
    # returns false for it, so no gate runs; the run stays "restricted".
    [[ "$_g" == "none" ]] && continue
    if [[ ",$KNOWN_GATES," != *",$_g,"* ]]; then
      echo "ERROR: CI_LOCAL_ONLY_GATES contains unknown gate '$_g'" >&2
      echo "       known gates: $KNOWN_GATES" >&2
      exit 2
    fi
  done
fi

gate_selected() {
  [[ -z "$ONLY_GATES" ]] && return 0
  local want
  IFS=',' read -ra want <<< "$ONLY_GATES"
  local w
  for w in "${want[@]}"; do
    [[ "${w// /}" == "$1" ]] && return 0
  done
  return 1
}

SKIP_NATIVE=0
SKIP_APK=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --no-native) SKIP_NATIVE=1; shift ;;
    --skip-apk)  SKIP_APK=1;  shift ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
  esac
done

cd "$ROOT_DIR"

# Exported so `bash -c` gate subshells (NDK health, Room schemas) can resolve the
# worktree root. Without this they expanded ROOT_DIR to empty and silently checked
# `/app/schemas` — the gate then "passed" while verifying nothing.
export ROOT_DIR
export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Java/jdk-17.0.2}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_SDK_DISCOVERED}"
export ANDROID_HOME="${ANDROID_HOME:-$ANDROID_SDK_ROOT}"

TIMESTAMP=$(date +%Y%m%d-%H%M%S)
GATE_LOG="$LOG_DIR/ci-local-$TIMESTAMP.log"
RECEIPT_FILE="$ARTIFACT_DIR/ci-receipt-$TIMESTAMP.json"
JVM_SUMMARY_FILE="$ARTIFACT_DIR/jvm-summary-$TIMESTAMP.json"
NATIVE_SUMMARY_FILE="$ARTIFACT_DIR/native-summary-$TIMESTAMP.json"
APK_RECEIPT_FILE="$ARTIFACT_DIR/apk-receipt-$TIMESTAMP.json"

echo "============================================================" | tee -a "$GATE_LOG"
echo "ci-local.sh — SpektraShot R9.8 Local CI Gate" | tee -a "$GATE_LOG"
echo "Started: $(date '+%Y-%m-%d %H:%M:%S %z')" | tee -a "$GATE_LOG"
echo "Worktree: $ROOT_DIR" | tee -a "$GATE_LOG"
echo "Branch: $(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo UNKNOWN)" | tee -a "$GATE_LOG"
echo "HEAD: $(git rev-parse HEAD 2>/dev/null || echo UNKNOWN)" | tee -a "$GATE_LOG"
echo "============================================================" | tee -a "$GATE_LOG"

FAILURES=0
GATE_RESULTS_FILE="$ARTIFACT_DIR/gate-results-$TIMESTAMP.json"
echo "[]" > "$GATE_RESULTS_FILE"

run_gate() {
  local label="$1"
  shift
  local start_time=$(date +%s)
  echo "" | tee -a "$GATE_LOG"
  echo "--- GATE: $label ---" | tee -a "$GATE_LOG"
  # NOTE: `output=$(cmd | tee ...)` under `set -euo pipefail` aborts the whole script
  # the moment a gate fails, so the FAIL branch below never executed and no receipt
  # was ever written for a red gate. `|| rc=$?` captures the pipeline status instead.
  local rc=0
  "$@" 2>&1 | tee -a "$GATE_LOG" || rc=$?
  local end_time=$(date +%s)
  local duration=$((end_time - start_time))
  
  if [[ $rc -eq 0 ]]; then
    echo "PASS: $label (${duration}s)" | tee -a "$GATE_LOG"
    local status="PASS"
  else
    echo "FAIL: $label (exit $rc, ${duration}s)" | tee -a "$GATE_LOG"
    local status="FAIL"
    FAILURES=$((FAILURES + 1))
  fi
  # Append to gate results file using Python
  "$PYTHON_CMD" - "$GATE_RESULTS_FILE" "$label" "$status" "$rc" "$duration" << 'PYEOF'
import json, sys
f = sys.argv[1]
label = sys.argv[2]
status = sys.argv[3]
rc = int(sys.argv[4])
duration = int(sys.argv[5])
with open(f) as fp:
    data = json.load(fp)
data.append({"gate": label, "status": status, "exitCode": rc, "duration": duration})
with open(f, "w") as fp:
    json.dump(data, fp)
PYEOF
}

# NDK health check
if gate_selected ndk; then
run_gate "NDK health check" bash -c '
  NDK_DIR=$(find "$ANDROID_SDK_ROOT/ndk" -maxdepth 1 -type d -name "29*" 2>/dev/null | head -1)
  echo "NDK dir: $NDK_DIR"
  if [[ -n "$NDK_DIR" && -f "$NDK_DIR/source.properties" ]]; then
    echo "NDK version: $(grep Pkg.Revision "$NDK_DIR/source.properties" | cut -d= -f2)"
  else
    echo "NDK version: Not found"
    exit 1
  fi
  echo "CMake: $(cmake --version | head -1)"
  [[ -n "$NDK_DIR" ]] || exit 1
'
fi

# Room schema asset verification.
# Room writes schemas under app/schemas/<fully.qualified.DatabaseClass>/N.json with
# structure {"formatVersion":1,"database":{"version":N,"entities":[{"tableName":..,"fields":[{"columnName":..}]}]}}.
# The previous version looked for app/schemas/4.json and read data["tables"]; neither
# exists, and because the check body was skipped when the file was absent the gate
# reported PASS while verifying nothing.
if gate_selected room; then
run_gate "Room schema assets" bash -c '
  set -euo pipefail
  DB_DIR="$SCHEMA_DB_DIR"
  echo "Schema dir: $DB_DIR"
  [[ -d "$DB_DIR" ]] || { echo "FAIL: schema dir missing: $DB_DIR"; exit 1; }
  for v in 1 2 3 4; do
    [[ -f "$DB_DIR/$v.json" ]] || { echo "FAIL: v$v.json missing"; exit 1; }
    echo "v$v.json: OK"
  done
  "$PYTHON_CMD" - "$DB_DIR" <<'"'"'PYEOF'"'"'
import json, sys, os
db_dir = sys.argv[1]
required = {"4": ["pageUris", "pageStatuses", "pageErrors", "totalPages"]}
rc = 0
for ver, cols in required.items():
    path = os.path.join(db_dir, ver + ".json")
    with open(path) as f:
        data = json.load(f)
    entities = data["database"]["entities"]
    table = next((e for e in entities if e["tableName"] == "contact_sheets"), None)
    if table is None:
        print("FAIL: contact_sheets table not found in v%s" % ver)
        rc = 1
        continue
    present = [fld["columnName"] for fld in table["fields"]]
    missing = [c for c in cols if c not in present]
    if missing:
        print("FAIL: v%s contact_sheets missing columns: %s" % (ver, missing))
        rc = 1
    else:
        print("v%s contact_sheets columns OK: %s" % (ver, cols))
print("schema version:", data["database"]["version"])
sys.exit(rc)
PYEOF
'
fi

# APK package. This runs BEFORE the JVM tests on purpose.
#
# ReleaseManifestTest compares RELEASE_MANIFEST.json against the APK that is on
# disk. BuildConfig embeds GIT_SHA, so every rebuild changes the APK bytes — if the
# APK were produced after the tests, the test would be checking last run's artifact
# against a manifest regenerated for this run, and the two could never agree.
#
# All three variants are built here: the receipt below reports on the DEBUG,
# INTERNAL_QA and RELEASE artifacts, so an APK left over from an earlier run
# would otherwise be signed and hashed as if this run had produced it.
#
# R06-CI-01: internalQa used to be omitted. process_apk() treats a missing
# INTERNAL_QA APK as a gate FAILURE (correctly), so a clean checkout failed the
# gate for the wrong reason and required a manual `:app:assembleInternalQa`
# beforehand. The fix is to build it here, never to stop checking it.
if gate_selected apk; then
run_gate "APK package (:app:assembleDebug :app:assembleRelease :app:assembleInternalQa)" \
  "$GRADLE_CMD" :app:assembleDebug :app:assembleRelease :app:assembleInternalQa --no-daemon
fi

# Regenerate the artifact manifests from the APKs just built, BEFORE the tooling
# gate reads them.
#
# This ordering is the whole point. `INTERNAL_QA_MANIFEST.json` names the SHA-256
# of the Internal QA APK, and `BuildConfig.GIT_SHA` is a configure-time
# `buildConfigField`, so the same source at a different commit produces different
# APK bytes. The manifest was previously written only at the very end of the run
# (after the receipt), which meant the tooling gate -- which runs earlier --
# always compared today's freshly built APK against yesterday's manifest. It
# failed on every run that changed application code, and the failure looked like
# a manifest bug rather than a step-ordering bug.
#
# Writing the manifest here is safe: it describes only the APK bytes, which are
# final at this point. The end-of-run rebind still updates `source.commit` from
# the receipt of record once that receipt exists; both writes agree on the
# digest, so the committed manifest stays self-consistent either way.
if gate_selected apk && [[ -f "$ROOT_DIR/scripts/emit_release_manifest.py" ]]; then
  if "$PYTHON_CMD" "$ROOT_DIR/scripts/emit_release_manifest.py" >> "$GATE_LOG" 2>&1; then
    echo "Artifact manifests regenerated from this run's APKs" | tee -a "$GATE_LOG"
  else
    echo "FATAL: emit_release_manifest.py failed before the tooling gate — run aborted" | tee -a "$GATE_LOG"
    exit 1
  fi
fi

# JVM unit tests.
# Gradle marks :app:testDebugUnitTest UP-TO-DATE when inputs are unchanged, so the gate
# could print PASS while the JVM summary below was parsed from XML left by an older run.
# `cleanTestDebugUnitTest` forces a real execution every time the gate runs.
if gate_selected jvm; then
run_gate "JVM unit tests (:app:cleanTestDebugUnitTest :app:testDebugUnitTest)" \
  "$GRADLE_CMD" :app:cleanTestDebugUnitTest :app:testDebugUnitTest --no-daemon
fi

# Lint
if gate_selected lint; then
run_gate "Lint (:app:lintDebug)" \
  "$GRADLE_CMD" :app:lintDebug --no-daemon
fi

# Native build
if ! gate_selected native; then
  :
elif [[ $SKIP_NATIVE -eq 0 ]]; then
  run_gate "Native build (:app:externalNativeBuildDebug)" \
    "$GRADLE_CMD" :app:externalNativeBuildDebug --no-daemon
else
  echo "SKIP: Native build (--no-native)" | tee -a "$GATE_LOG"
  "$PYTHON_CMD" - "$GATE_RESULTS_FILE" "Native build" "SKIP" 0 0 << 'PYEOF'
import json, sys
f = sys.argv[1]
with open(f) as fp:
    data = json.load(fp)
data.append({"gate": sys.argv[2], "status": sys.argv[3], "exitCode": int(sys.argv[4]), "duration": int(sys.argv[5])})
with open(f, "w") as fp:
    json.dump(data, fp)
PYEOF
fi

# Test result summary from JUnit XML
echo "" | tee -a "$GATE_LOG"
echo "--- TEST RESULT SUMMARY ---" | tee -a "$GATE_LOG"


if [[ -d "$TEST_RESULTS_DIR" ]]; then
  "$PYTHON_CMD" - "$TEST_RESULTS_DIR" "$JVM_SUMMARY_FILE" << 'PYEOF' 2>&1 | tee -a "$GATE_LOG"
import sys, glob, re, json, os
test_dir = sys.argv[1]
out_file = sys.argv[2]
files = glob.glob(f"{test_dir}/TEST-*.xml")
total_tests = total_failures = total_errors = total_skipped = 0
class_results = []
for f in files:
    try:
        content = open(f, encoding="utf-8", errors="replace").read()
        m = re.search(r'tests="(\d+)"', content); t = int(m.group(1)) if m else 0
        m = re.search(r'failures="(\d+)"', content); f_ = int(m.group(1)) if m else 0
        m = re.search(r'errors="(\d+)"', content); e = int(m.group(1)) if m else 0
        m = re.search(r'skipped="(\d+)"', content); s = int(m.group(1)) if m else 0
        total_tests += t; total_failures += f_; total_errors += e; total_skipped += s
        class_results.append({
            "file": os.path.basename(f),
            "tests": t, "failures": f_, "errors": e, "skipped": s
        })
    except Exception as ex:
        print(f"WARN: Failed to parse {f}: {ex}")
print(f"Test classes: {len(files)}")
print(f"Tests: {total_tests}, Failures: {total_failures}, Errors: {total_errors}, Skipped: {total_skipped}")
result = {
    "totalClasses": len(files),
    "totalTests": total_tests,
    "totalFailures": total_failures,
    "totalErrors": total_errors,
    "totalSkipped": total_skipped,
    "classes": class_results,
    # V19-05 / F1: FAIL when any test failed, errored, when no test actually ran,
    # or when every test that "ran" was skipped.
    #
    # Skipped is not passed. JUnit reports an assumeTrue() skip as neither a failure
    # nor an error, so a suite that skips itself entirely (which ReleaseManifestTest
    # can do on a tree with no APK and no receipt) would otherwise read as PASS.
    "executed": total_tests - total_skipped,
    "overall": ("PASS" if (total_failures == 0 and total_errors == 0
                          and total_tests > 0 and (total_tests - total_skipped) > 0)
                else "FAIL")
}
with open(out_file, "w") as f:
    json.dump(result, f)
print(json.dumps(result))
PYEOF
else
  echo "FAIL: No test results directory found at $TEST_RESULTS_DIR" | tee -a "$GATE_LOG"
  FAILURES=$((FAILURES + 1))
  echo '{"totalClasses":0,"totalTests":0,"totalFailures":0,"totalErrors":0,"totalSkipped":0,"classes":[],"overall":"NO_RESULTS"}' > "$JVM_SUMMARY_FILE"
fi

# Native summary
NATIVE_STATS="{}"
# Find the actual native library path (Gradle CMake output varies by build)
# V19-05 seam: CI_LOCAL_NATIVE_LIB overrides the search entirely so the
# negative-path suite can point at an absent library. Without an override we
# search the known Gradle/CMake output locations.
if [[ -n "${CI_LOCAL_NATIVE_LIB:-}" ]]; then
  LIB_PATHS=( "$CI_LOCAL_NATIVE_LIB" )
else
  LIB_PATHS=(
    "$ROOT_DIR/app/build/intermediates/cxx/Debug/30735715/obj/arm64-v8a/libspektrafilm_engine.so"
    "$ROOT_DIR/app/.cxx/Debug/30735715/obj/arm64-v8a/libspektrafilm_engine.so"
    "$ROOT_DIR/app/build/intermediates/merged_native_libs/debug/mergeDebugNativeLibs/out/lib/arm64-v8a/libspektrafilm_engine.so"
  )
fi
CMAKE_BUILD_DIR=""
for p in "${LIB_PATHS[@]}"; do
  if [[ -f "$p" ]]; then
    CMAKE_BUILD_DIR="$p"
    break
  fi
done

if [[ -n "$CMAKE_BUILD_DIR" && -f "$CMAKE_BUILD_DIR" ]]; then
  # Use NDK llvm-nm for symbol extraction
  NDK_LLVM_NM="${CI_LOCAL_LLVM_NM:-$(discover_ndk_llvm_nm "$ANDROID_SDK_DISCOVERED" || true)}"
  "$PYTHON_CMD" - "$CMAKE_BUILD_DIR" "$NDK_LLVM_NM" "$NATIVE_SUMMARY_FILE" << 'PYEOF'
import json, os, subprocess, sys
lib_path = sys.argv[1]
nm_path = sys.argv[2]
out_file = sys.argv[3]
stat = os.stat(lib_path)
# Symbols expected in the native library (JNI exports + internal C symbols)
symbols = ['spk_trim_pool', 'spk_session_release', 'nativeTrimPool', 'spk_engine_create']
found = {}
try:
    out = subprocess.run([nm_path, '-D', lib_path], capture_output=True, text=True, timeout=10).stdout
    for sym in symbols:
        found[sym] = sym in out
except Exception as e:
    print(f"WARN: nm failed: {e}")
    try:
        out = subprocess.run(['strings', lib_path], capture_output=True, text=True, timeout=10).stdout
        for sym in symbols:
            found[sym] = sym in out
    except Exception as e2:
        print(f"WARN: strings failed: {e2}")
        found = {sym: False for sym in symbols}
result = {
    "library": "libspektrafilm_engine.so",
    "size": stat.st_size,
    "symbols": found,
    "overall": "PASS" if all(found.values()) else "PARTIAL"
}
with open(out_file, "w") as f:
    json.dump(result, f)
print(json.dumps(result))
PYEOF
else
  echo '{"library":"libspektrafilm_engine.so","size":0,"symbols":{},"overall":"NOT_BUILT"}' > "$NATIVE_SUMMARY_FILE"
  # V19-05: an absent library is a failure of the native gate. Use --no-native to
  # skip native verification deliberately; do not let a missing artifact pass.
  if [[ $SKIP_NATIVE -eq 0 ]]; then
    echo "FAIL: native library not found in any known output path" | tee -a "$GATE_LOG"
    FAILURES=$((FAILURES + 1))
  fi
fi

# APK receipt

process_apk() {
  local label="$1"
  local apk_path="$2"
  local receipt_file="$3"
  # V20-06: "required" (debug/internal-QA must be signed) vs "optional"
  # (release is SIGNING_PENDING and legitimately unsigned without a key).
  local sig_policy="${4:-required}"
  # RG-FC04-A/B: exact application id and certificate pin for this variant.
  local expected_pkg="${5:-com.spektrashoot.app}"
  local expected_cert="${6:-}"

  if [[ -f "$apk_path" ]]; then
    APK_SHA=$(sha256sum "$apk_path" | awk '{print $1}')
    APK_SIZE=$(stat -c%s "$apk_path" 2>/dev/null || wc -c < "$apk_path")

    # RG-FC04-A/B: verify genuine artifact structure AND authoritative identity
    # before consulting the signer. aapt parses the real manifest; malformed
    # AXML, placeholder dex/resources/so, wrong package, wrong ABI, duplicate or
    # unsafe ZIP members, v2/v3 damage and wrong certificate fingerprints all
    # fail closed here regardless of what the signer returns.
    APK_STRUCTURE_JSON="$ARTIFACT_DIR/apk-structure-$label-$$.json"
    APK_STRUCTURE_VALID=0
    CHECKER_ARGS=("$apk_path" --expected-package "$expected_pkg")
    CHECKER_ARGS+=(--expected-abis "$CI_LOCAL_EXPECTED_ABIS")
    CHECKER_ARGS+=(--apksigner "$APK_SIGNER")
    CHECKER_ARGS+=(--required-native-libraries "$CI_LOCAL_REQUIRED_NATIVE_LIBRARIES")
    [[ -n "${CI_LOCAL_EXPECTED_VERSION_CODE:-}" ]] && CHECKER_ARGS+=(--expected-version-code "$CI_LOCAL_EXPECTED_VERSION_CODE")
    [[ -n "${CI_LOCAL_EXPECTED_VERSION_NAME:-}" ]] && CHECKER_ARGS+=(--expected-version-name "$CI_LOCAL_EXPECTED_VERSION_NAME")
    if [[ "${CI_LOCAL_REQUIRE_AAPT:-1}" == "1" ]]; then
      CHECKER_ARGS+=(--require-aapt)
    fi
    [[ -n "${CI_LOCAL_AAPT:-}" ]] && CHECKER_ARGS+=(--aapt "$CI_LOCAL_AAPT")
    if [[ -n "$expected_cert" ]]; then
      CHECKER_ARGS+=(--expected-cert-sha256 "$expected_cert")
    fi
    # A signed variant must never carry the debug certificate (identity swap).
    if [[ "$expected_pkg" == "com.spektrashoot.app" && "$sig_policy" == "required" ]]; then
      CHECKER_ARGS+=(--forbidden-cert-sha256 "$CI_LOCAL_DEBUG_CERT_SHA256")
    fi
    if [[ -f "$APK_CHECKER" ]]; then
      "$PYTHON_CMD" "$APK_CHECKER" "${CHECKER_ARGS[@]}" > "$APK_STRUCTURE_JSON" 2>&1 || true
      APK_STRUCTURE_VALID=$("$PYTHON_CMD" -c "import json,sys;print(json.load(open(sys.argv[1])).get('structure_valid',False) and 1 or 0)" "$APK_STRUCTURE_JSON" 2>/dev/null || echo 0)
    else
      echo "FAIL: $label APK checker not found at $APK_CHECKER" | tee -a "$GATE_LOG"
      FAILURES=$((FAILURES + 1))
    fi
    if [[ "$APK_STRUCTURE_VALID" != 1 ]]; then
      echo "FAIL: $label APK is not a valid Android artifact (structure/package/ABI/cert rejected): $(cat "$APK_STRUCTURE_JSON" 2>/dev/null)" | tee -a "$GATE_LOG"
      FAILURES=$((FAILURES + 1))
    fi

    # APK signature verification using apksigner exit code (0 = verified).
    # V19-05: `set -e` aborted the whole script the moment apksigner rejected a
    # signature, so the run exited non-zero WITHOUT writing a receipt or a FAIL
    # line — the failure was invisible in the evidence. Capture it instead.
    SIG_EXIT=0
    "$APK_SIGNER" verify "$apk_path" >/dev/null 2>&1 || SIG_EXIT=$?
    SIG_VERIFIED=0
    [[ $SIG_EXIT -eq 0 ]] && SIG_VERIFIED=1
    # Also get certificate info for logging
    SIG_INFO=$("$APK_SIGNER" verify --print-certs "$apk_path" 2>&1 || echo "apksigner failed")
    # The signer identity is part of the artifact's meaning: a debug-signed APK
    # labelled "release" is a different defect from an unsigned one, and "signed"
    # alone cannot tell them apart.
    SIG_DN="$(printf '%s
' "$SIG_INFO" | grep 'certificate DN' | head -1 | cut -d: -f2- | xargs || true)"
    
    echo "" | tee -a "$GATE_LOG"
    echo "--- $label RECEIPT ---" | tee -a "$GATE_LOG"
    echo "APK path: $apk_path" | tee -a "$GATE_LOG"
    echo "APK SHA-256: $APK_SHA" | tee -a "$GATE_LOG"
    echo "APK size: $APK_SIZE bytes" | tee -a "$GATE_LOG"
    echo "$SIG_INFO" | tee -a "$GATE_LOG"

    "$PYTHON_CMD" - "$apk_path" "$APK_SHA" "$APK_SIZE" "$SIG_VERIFIED" "$receipt_file" "$sig_policy" "$SIG_DN" "$label" "$APK_STRUCTURE_VALID" "$APK_STRUCTURE_JSON" "$expected_pkg" "$expected_cert" << 'PYEOF'
import json, sys
apk_path = sys.argv[1]
apk_sha = sys.argv[2]
apk_size = int(sys.argv[3])
sig_verified = int(sys.argv[4])
out_file = sys.argv[5]
sig_policy = sys.argv[6]  # required | optional
sig_dn = sys.argv[7] if len(sys.argv) > 7 else ""
label = sys.argv[8] if len(sys.argv) > 8 else ""
structure_valid = sys.argv[9] == "1" if len(sys.argv) > 9 else False
structure_json = {}
try:
    with open(sys.argv[10]) as _f:
        structure_json = json.load(_f)
except Exception:
    pass
expected_pkg = sys.argv[11] if len(sys.argv) > 11 else ""
expected_cert = sys.argv[12] if len(sys.argv) > 12 else ""
# V20-06: an unsigned release is a legitimate SIGNING_PENDING RC. A required
# (debug/QA) APK still fails if unsigned. Non-empty + real SHA is mandatory for
# both, so a stale/swapped artifact can never pass.
# F2: an unsigned release must NOT report overall "PASS".
#
# Previously sig_policy "optional" made signing_ok True unconditionally, so an
# unsigned APK reported {"signature_verified": 0, "overall": "PASS"}. A reader
# scanning the headline field saw PASS for an artifact whose signature was never
# verified. PASS now means verified, and the unsigned case has its own verdict.
# A debug identity on a release-labelled artifact is a mislabelled deliverable:
# the bytes verify, but they are not the artifact the label claims. "signed" alone
# could not distinguish this from a production signature.
debug_identity = "CN=Android Debug" in sig_dn
release_labelled = label.strip().lower().startswith("release")

sig_state = structure_json.get("signature_state", "")
cert_match = bool(structure_json.get("cert_match", False))
checker_cert = structure_json.get("cert_sha256", "")
actual_pkg = structure_json.get("package_name", "")

has_sig_block = bool(structure_json.get("has_signature_block"))
if not structure_valid:
    # A byte stream that is not a verifiable Android artifact can never be
    # certified, no matter what the signer claims. This is the FC-04 hole:
    # arbitrary non-ZIP bytes previously became PASS_UNSIGNED.
    verdict = "FAIL_NOT_AN_ANDROID_ARTIFACT"
elif actual_pkg and expected_pkg and actual_pkg != expected_pkg:
    verdict = "FAIL_WRONG_APPLICATION_ID"
elif sig_policy == "required" and sig_state != "VERIFIED":
    # A required (debug/QA) APK must be VERIFIED with the pinned cert.
    verdict = "FAIL_SIGNATURE_NOT_VERIFIED"
elif sig_policy == "required" and expected_cert and not cert_match:
    verdict = "FAIL_CERT_MISMATCH"
elif sig_policy == "optional" and sig_state == "INVALID":
    verdict = "FAIL_SIGNATURE_INVALID"
elif sig_policy == "optional" and sig_state == "ABSENT" and not has_sig_block:
    verdict = "PASS_UNSIGNED"
elif sig_verified == 1:
    verdict = "PASS"
else:
    verdict = "FAIL"

result = {
    "path": apk_path,
    "sha256": apk_sha,
    "size": apk_size,
    "signature_verified": sig_verified,
    "signaturePolicy": sig_policy,
    "signerDn": sig_dn,
    "structureValid": structure_valid,
    "packageName": actual_pkg,
    "expectedPackage": expected_pkg,
    "abis": structure_json.get("abis", []),
    "hasSignatureBlock": has_sig_block,
    "signatureState": sig_state,
    "certSha256": checker_cert,
    "expectedCertSha256": expected_cert,
    "certMatch": cert_match,
    "versionCode": structure_json.get("version_code"),
    "versionName": structure_json.get("version_name", ""),
    "aaptUsed": bool(structure_json.get("package_source", "").startswith("aapt")),
    "signingState": ("DEBUG_SIGNED" if (sig_verified and debug_identity) else
                     "SIGNED" if sig_verified else
                     "SIGNING_PENDING" if (sig_policy == "optional" and sig_state == "ABSENT") else "INVALID"),
    # A zero-byte artifact or a rejected structure fails regardless of policy.
    "overall": verdict if (apk_size > 0 and structure_valid) else "FAIL"
}
with open(out_file, "w") as f:
    json.dump(result, f)
print(json.dumps(result))
PYEOF
  else
    # V19-05: a missing APK is a gate failure. The previous WARN left FAILURES
    # untouched and the receipt could still print "ALL GATES PASSED".
    echo "FAIL: $label APK not found at $apk_path" | tee -a "$GATE_LOG"
    echo '{"overall":"NOT_FOUND","signature_verified":0}' > "$receipt_file"
    FAILURES=$((FAILURES + 1))
  fi
}

if [[ $SKIP_APK -eq 0 ]]; then
  process_apk "DEBUG" "$APK_DEBUG_PATH" "$ARTIFACT_DIR/apk-receipt-debug-$TIMESTAMP.json" required com.spektrashoot.app.debug "$CI_LOCAL_DEBUG_CERT_SHA256"
  process_apk "INTERNAL_QA" "$APK_INTERNAL_QA_PATH" "$ARTIFACT_DIR/apk-receipt-internal-qa-$TIMESTAMP.json" required com.spektrashoot.app.internalqa "$CI_LOCAL_DEBUG_CERT_SHA256"
  process_apk "RELEASE" "$APK_RELEASE_PATH" "$ARTIFACT_DIR/apk-receipt-release-$TIMESTAMP.json" optional com.spektrashoot.app "$CI_LOCAL_RELEASE_CERT_SHA256"
  APK_RECEIPT_FILE="$ARTIFACT_DIR/apk-receipt-release-$TIMESTAMP.json"
elif [[ $SKIP_APK -eq 1 ]]; then
  echo "SKIP: APK receipt (--skip-apk)" | tee -a "$GATE_LOG"
  echo '{"overall":"SKIP"}' > "$APK_RECEIPT_FILE"
else
  echo "WARN: APK not found" | tee -a "$GATE_LOG"
  echo '{"overall":"NOT_FOUND"}' > "$APK_RECEIPT_FILE"
fi

# Repository tooling tests (scripts/tests).
#
# These run AFTER the APK receipt block on purpose. The acceptance record is judged
# against the set of digests that gate runs actually built, which is read from
# `apk-receipt-internal-qa-*.json`; a tooling gate placed before the receipt is
# written can never see this run's own APK and fails the record for a digest the
# same run just produced. That is ordering, not leniency — the receipt is still
# required to exist and to match the artifact on disk.
#
# The suite also checks the tooling and the handoff against other committed
# evidence. It exists because a stale NEXT_AGENT_HANDOFF.json once shipped inside a
# package that passed every check: the delivery verifier compares the handoff
# byte-for-byte against its own git blob, so an internally consistent but
# factually stale document always passed.
if gate_selected tooling; then
run_gate "Repository tooling tests (scripts/tests)" \
  bash -c 'cd "$1" && "$PYTHON_CMD" -m unittest discover -s scripts/tests -p "test_*.py" -q' _ "$ROOT_DIR"
fi

# Cross-check summaries against gates. A gate can exit 0 while its summary says the
# artifact was never produced (the exact V18-02/V18-03 defect class). Treat that as a
# failure so the receipt can never claim an overall PASS on unverified evidence.
if [[ $SKIP_NATIVE -eq 0 ]] && gate_selected native; then
  NATIVE_OVERALL=$("$PYTHON_CMD" -c "import json,sys;print(json.load(open(sys.argv[1])).get('overall','MISSING'))" "$NATIVE_SUMMARY_FILE" 2>/dev/null || echo MISSING)
  if [[ "$NATIVE_OVERALL" != "PASS" ]]; then
    echo "FAIL: nativeSummary overall=$NATIVE_OVERALL (native gate cannot PASS without a verified library; PARTIAL means at least one required symbol is missing, NOT_BUILT means no .so was found)" | tee -a "$GATE_LOG"
    FAILURES=$((FAILURES + 1))
  fi
fi

# Only cross-check a gate that this run actually executed. Without this guard a
# restricted run (CI_LOCAL_ONLY_GATES=apk) always failed, because the JVM summary
# from a previous run was still on disk and was judged as if this run had run it.
if gate_selected jvm; then
  JVM_OVERALL=$("$PYTHON_CMD" -c "import json,sys;print(json.load(open(sys.argv[1])).get('overall','MISSING'))" "$JVM_SUMMARY_FILE" 2>/dev/null || echo MISSING)
  if [[ "$JVM_OVERALL" != "PASS" ]]; then
    echo "FAIL: jvmSummary overall=$JVM_OVERALL (JVM gate cannot PASS without executed tests)" | tee -a "$GATE_LOG"
    FAILURES=$((FAILURES + 1))
  fi
fi

if [[ $SKIP_APK -eq 0 ]]; then
  for r in \
    "debug:required:$ARTIFACT_DIR/apk-receipt-debug-$TIMESTAMP.json" \
    "internal-qa:required:$ARTIFACT_DIR/apk-receipt-internal-qa-$TIMESTAMP.json" \
    "release:optional:$ARTIFACT_DIR/apk-receipt-release-$TIMESTAMP.json"; do
    label="${r%%:*}"; rest="${r#*:}"; sig_policy="${rest%%:*}"; path="${rest#*:}"
    sig=$("$PYTHON_CMD" -c "import json,sys;print(json.load(open(sys.argv[1])).get('signature_verified','MISSING'))" "$path" 2>/dev/null || echo MISSING)
    # The per-APK verdict already accounts for signing identity; a non-PASS verdict
    # must fail the gate rather than be softened by the policy branch below.
    apk_overall=$("$PYTHON_CMD" -c "import json,sys;print(json.load(open(sys.argv[1])).get('overall','MISSING'))" "$path" 2>/dev/null || echo MISSING)
    if [[ "$apk_overall" == FAIL* ]]; then
      echo "FAIL: ${label} APK overall=$apk_overall (signing identity is not acceptable for this artifact)" | tee -a "$GATE_LOG"
      FAILURES=$((FAILURES + 1))
    fi
    # V20-06: debug/QA must be signed; release may legitimately be unsigned
    # (SIGNING_PENDING) when no external production key is supplied. A policy
    # of "optional" only relaxes the signature, NOT the SHA/size checks below.
    if [[ "$sig_policy" == "required" && "$sig" != "1" ]]; then
      echo "FAIL: ${label} APK signature_verified=$sig (must be 1)" | tee -a "$GATE_LOG"
      FAILURES=$((FAILURES + 1))
    elif [[ "$sig_policy" == "optional" && "$sig" != "1" ]]; then
      echo "NOTE: ${label} APK is unsigned (SIGNING_PENDING — no external production key supplied)" | tee -a "$GATE_LOG"
    fi
    # V19-05: re-hash the artifact and compare with the receipt. A receipt that
    # names a SHA the file on disk does not have is evidence of a stale or
    # swapped artifact, so it must fail rather than be trusted.
    receipt_sha=$("$PYTHON_CMD" -c "import json,sys;print(json.load(open(sys.argv[1])).get('sha256','MISSING'))" "$path" 2>/dev/null || echo MISSING)
    receipt_apk=$("$PYTHON_CMD" -c "import json,sys;print(json.load(open(sys.argv[1])).get('path','MISSING'))" "$path" 2>/dev/null || echo MISSING)
    if [[ -f "$receipt_apk" ]]; then
      actual_sha=$(sha256sum "$receipt_apk" | awk '{print $1}')
      if [[ "$actual_sha" != "$receipt_sha" ]]; then
        echo "FAIL: ${label} APK receipt sha256=$receipt_sha does not match on-disk sha256=$actual_sha" | tee -a "$GATE_LOG"
        FAILURES=$((FAILURES + 1))
      else
        echo "OK: ${label} APK receipt sha256 matches the artifact on disk" | tee -a "$GATE_LOG"
      fi
    fi
  done
fi

# Generate ci-receipt.json
BRANCH=$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo UNKNOWN)
SOURCE_SHA=$(git rev-parse HEAD 2>/dev/null || echo UNKNOWN)
TREE_STATUS=$(git status --porcelain=v1 -uall | wc -l)

"$PYTHON_CMD" - "$RECEIPT_FILE" "$ROOT_DIR" "$BRANCH" "$SOURCE_SHA" "$FAILURES" "$GATE_RESULTS_FILE" "$JVM_SUMMARY_FILE" "$NATIVE_SUMMARY_FILE" "$APK_RECEIPT_FILE" "$TREE_STATUS" "$GATE_LOG" << 'PYEOF'
import json, datetime, os, sys
receipt_file = sys.argv[1]
worktree = sys.argv[2]
branch = sys.argv[3]
source_sha = sys.argv[4]
exit_code = int(sys.argv[5])
gate_results_file = sys.argv[6]
jvm_summary_file = sys.argv[7]
native_summary_file = sys.argv[8]
apk_summary_file = sys.argv[9]
tree_status = sys.argv[10]
gate_log = sys.argv[11]

with open(gate_results_file) as f:
    gates = json.load(f)
with open(jvm_summary_file) as f:
    jvm_summary = json.load(f)
with open(native_summary_file) as f:
    native_summary = json.load(f)
with open(apk_summary_file) as f:
    apk_summary = json.load(f)

receipt = {
    "schemaVersion": 1,
    "timestamp": datetime.datetime.now().isoformat(),
    "worktree": worktree,
    "branch": branch,
    "sourceSha": source_sha,
    "command": "ci-local.sh",
    "exitCode": exit_code,
    "gates": gates,
    "jvmSummary": jvm_summary,
    "nativeSummary": native_summary,
    "apkSummary": apk_summary,
    "treeStatus": f"{tree_status} uncommitted files",
    # The receipt must be able to name the evidence behind it. Without this the
    # packaging step had to guess the log filename from a timestamp, and the
    # receipt's timestamp is written at the END of the run while the log is named
    # at the START -- so the guess was wrong by however long the gates took.
    "gateLog": os.path.basename(gate_log),
}
with open(receipt_file, "w") as f:
    json.dump(receipt, f, indent=2)
print(f"Receipt written: {receipt_file}")

# Stable, tracked copy of the receipt that README.md and RELEASE_MANIFEST.json cite.
# Per-run receipts are gitignored (one 25 KB file per run inflates clones), so the
# evidence chain must survive a fresh clone through a single named file. Only a
# passing run overwrites it — a red gate must never replace the last green receipt.
#
# A PARTIAL run must not overwrite it either. Running `CI_LOCAL_ONLY_GATES=apk` to
# check one artifact would otherwise replace the full-gate receipt with one that
# certifies a single gate, and the file still reads as the tree's evidence. I hit
# exactly that while negative-testing the signing-identity check: the subset run
# went green and quietly rewrote the record of record.
gates_restricted = os.environ.get("gates_restricted", "0") == "1"
if receipt.get("exitCode") == 0 and not gates_restricted:
    record = os.path.join(os.path.dirname(receipt_file), "RECEIPT_OF_RECORD.json")
    with open(record, "w") as f:
        json.dump(receipt, f, indent=2)
    print(f"Receipt of record: {record}")
elif receipt.get("exitCode") != 0:
    print(f"Receipt of record NOT updated (exit {receipt.get('exitCode')})")
else:
    print("Receipt of record NOT updated (restricted gate selection: this run "
          "certifies only the gates it ran, not the whole tree)")
PYEOF

# Rebind RELEASE_MANIFEST.json to the APK bytes this run produced, and to the
# receipt of record this run just wrote.
#
# This must happen AFTER the receipt is written, not after the APK build: the
# manifest cites the receipt's sourceSha, so rebinding earlier made it cite the
# PREVIOUS run's receipt and left the two committed artifacts disagreeing. Only a
# green run rebinds — a red gate must not relabel an artifact it did not certify.
if [[ $FAILURES -eq 0 ]] && gate_selected apk && [[ -f "$ROOT_DIR/scripts/emit_release_manifest.py" ]]; then
  if "$PYTHON_CMD" "$ROOT_DIR/scripts/emit_release_manifest.py" >> "$GATE_LOG" 2>&1; then
    echo "RELEASE_MANIFEST.json rebound to this run's APKs and receipt" | tee -a "$GATE_LOG"
  else
    echo "FATAL: emit_release_manifest.py failed on end-of-run rebind — run aborted" | tee -a "$GATE_LOG"
    exit 1
  fi
fi

echo "" | tee -a "$GATE_LOG"
echo "============================================================" | tee -a "$GATE_LOG"
echo "Finished: $(date '+%Y-%m-%d %H:%M:%S %z')" | tee -a "$GATE_LOG"
if [[ $FAILURES -eq 0 ]]; then
  if [[ "$gates_restricted" == "1" ]]; then
    echo "RESULT: SELECTED GATES PASSED ($ONLY_GATES) — not a whole-tree certification" | tee -a "$GATE_LOG"
  else
    echo "RESULT: ALL GATES PASSED" | tee -a "$GATE_LOG"
  fi
else
  echo "RESULT: $FAILURES GATE(S) FAILED" | tee -a "$GATE_LOG"
fi
echo "Log: $GATE_LOG" | tee -a "$GATE_LOG"
echo "Receipt: $RECEIPT_FILE" | tee -a "$GATE_LOG"
echo "============================================================" | tee -a "$GATE_LOG"

exit $FAILURES