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
LOG_DIR="$ROOT_DIR/.agent-state/logs"
ARTIFACT_DIR="$ROOT_DIR/.agent-state/artifacts/ci-local"
mkdir -p "$LOG_DIR" "$ARTIFACT_DIR"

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

export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Java/jdk-17.0.2}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-/c/Users/USER/AppData/Local/Android/Sdk}"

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
  local output
  output=$("$@" 2>&1 | tee -a "$GATE_LOG")
  local rc=${PIPESTATUS[0]}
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
  python3 - "$GATE_RESULTS_FILE" "$label" "$status" "$rc" "$duration" << 'PYEOF'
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

# Room schema asset verification
run_gate "Room schema assets" bash -c '
  SCHEMA_DIR="$ROOT_DIR/app/schemas"
  echo "Checking schemas in $SCHEMA_DIR"
  [[ -f "$SCHEMA_DIR/1.json" ]] && echo "v1.json: OK" || echo "v1.json: MISSING"
  [[ -f "$SCHEMA_DIR/2.json" ]] && echo "v2.json: OK" || echo "v2.json: MISSING"
  [[ -f "$SCHEMA_DIR/3.json" ]] && echo "v3.json: OK" || echo "v3.json: MISSING"
  [[ -f "$SCHEMA_DIR/4.json" ]] && echo "v4.json: OK" || echo "v4.json: MISSING"
  if [[ -f "$SCHEMA_DIR/4.json" ]]; then
    python3 -c "
import json, sys
with open(\"$SCHEMA_DIR/4.json\") as f:
    data = json.load(f)
for table in data.get(\"tables\", []):
    if table.get(\"name\") == \"contact_sessions\":
        cols = [c[\"name\"] for c in table.get(\"columns\", [])]
        if \"pageErrors\" in cols:
            print(\"pageErrors column: PRESENT\")
            sys.exit(0)
        else:
            print(\"pageErrors column: MISSING\")
            sys.exit(1)
print(\"contact_sessions table: NOT FOUND\")
sys.exit(1)
"
  fi
'

# JVM unit tests
run_gate "JVM unit tests (:app:testDebugUnitTest)" \
  ./gradlew :app:testDebugUnitTest --no-daemon

# Lint
run_gate "Lint (:app:lintDebug)" \
  ./gradlew :app:lintDebug --no-daemon

# Native build
if [[ $SKIP_NATIVE -eq 0 ]]; then
  run_gate "Native build (:app:externalNativeBuildDebug)" \
    ./gradlew :app:externalNativeBuildDebug --no-daemon
else
  echo "SKIP: Native build (--no-native)" | tee -a "$GATE_LOG"
  python3 - "$GATE_RESULTS_FILE" "Native build" "SKIP" 0 0 << 'PYEOF'
import json, sys
f = sys.argv[1]
with open(f) as fp:
    data = json.load(fp)
data.append({"gate": sys.argv[2], "status": sys.argv[3], "exitCode": int(sys.argv[4]), "duration": int(sys.argv[5])})
with open(f, "w") as fp:
    json.dump(data, fp)
PYEOF
fi

# APK package
run_gate "APK package (:app:assembleDebug)" \
  ./gradlew :app:assembleDebug --no-daemon

# Test result summary from JUnit XML
echo "" | tee -a "$GATE_LOG"
echo "--- TEST RESULT SUMMARY ---" | tee -a "$GATE_LOG"

TEST_RESULTS_DIR="$ROOT_DIR/app/build/test-results/testDebugUnitTest"

if [[ -d "$TEST_RESULTS_DIR" ]]; then
  python3 - "$TEST_RESULTS_DIR" "$JVM_SUMMARY_FILE" << 'PYEOF' 2>&1 | tee -a "$GATE_LOG"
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
    "overall": "PASS" if total_failures == 0 and total_errors == 0 and total_tests > 0 else "FAIL"
}
with open(out_file, "w") as f:
    json.dump(result, f)
print(json.dumps(result))
PYEOF
else
  echo "WARN: No test results directory found at $TEST_RESULTS_DIR" | tee -a "$GATE_LOG"
  echo '{"totalClasses":0,"totalTests":0,"totalFailures":0,"totalErrors":0,"totalSkipped":0,"classes":[],"overall":"NO_RESULTS"}' > "$JVM_SUMMARY_FILE"
fi

# Native summary
NATIVE_STATS="{}"
CMAKE_BUILD_DIR="$ROOT_DIR/app/.cxx/Debug/30735715/obj/arm64-v8a/libspektrafilm_engine.so"
if [[ -f "$CMAKE_BUILD_DIR" ]]; then
  python3 - "$CMAKE_BUILD_DIR" "$NATIVE_SUMMARY_FILE" << 'PYEOF'
import json, os, subprocess, sys
lib_path = sys.argv[1]
out_file = sys.argv[2]
stat = os.stat(lib_path)
symbols = ['spk_trim_pool', 'nativeTrimPool', 'spk_session_release', 'spk_engine_open']
found = {}
try:
    out = subprocess.run(['nm', '-D', lib_path], capture_output=True, text=True, timeout=5).stdout
    for sym in symbols:
        found[sym] = sym in out
except:
    try:
        out = subprocess.run(['strings', lib_path], capture_output=True, text=True, timeout=5).stdout
        for sym in symbols:
            found[sym] = sym in out
    except:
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
fi

# APK receipt
APK_PATH="$ROOT_DIR/app/build/outputs/apk/debug/app-debug.apk"
if [[ $SKIP_APK -eq 0 && -f "$APK_PATH" ]]; then
  APK_SHA=$(sha256sum "$APK_PATH" | awk '{print $1}')
  APK_SIZE=$(stat -c%s "$APK_PATH" 2>/dev/null || wc -c < "$APK_PATH")
  
  # APK signature verification
  SIG_INFO=$(apksigner verify --print-certs "$APK_PATH" 2>&1 || echo "apksigner not available")
  SIG_VERIFIED=0
  if echo "$SIG_INFO" | grep -q "VERIFIED"; then
    SIG_VERIFIED=1
  fi
  
  echo "" | tee -a "$GATE_LOG"
  echo "--- APK RECEIPT ---" | tee -a "$GATE_LOG"
  echo "APK path: $APK_PATH" | tee -a "$GATE_LOG"
  echo "APK SHA-256: $APK_SHA" | tee -a "$GATE_LOG"
  echo "APK size: $APK_SIZE bytes" | tee -a "$GATE_LOG"
  echo "$SIG_INFO" | tee -a "$GATE_LOG"
  
  python3 - "$APK_PATH" "$APK_SHA" "$APK_SIZE" "$SIG_VERIFIED" "$APK_RECEIPT_FILE" << 'PYEOF'
import json, sys
apk_path = sys.argv[1]
apk_sha = sys.argv[2]
apk_size = int(sys.argv[3])
sig_verified = int(sys.argv[4])
out_file = sys.argv[5]
result = {
    "path": apk_path,
    "sha256": apk_sha,
    "size": apk_size,
    "signature_verified": sig_verified,
    "overall": "PASS"
}
with open(out_file, "w") as f:
    json.dump(result, f)
print(json.dumps(result))
PYEOF
elif [[ $SKIP_APK -eq 1 ]]; then
  echo "SKIP: APK receipt (--skip-apk)" | tee -a "$GATE_LOG"
  echo '{"overall":"SKIP"}' > "$APK_RECEIPT_FILE"
else
  echo "WARN: APK not found at $APK_PATH" | tee -a "$GATE_LOG"
  echo '{"overall":"NOT_FOUND"}' > "$APK_RECEIPT_FILE"
fi

# Generate ci-receipt.json
BRANCH=$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo UNKNOWN)
SOURCE_SHA=$(git rev-parse HEAD 2>/dev/null || echo UNKNOWN)
TREE_STATUS=$(git status --porcelain=v1 -uall | wc -l)

python3 - "$RECEIPT_FILE" "$ROOT_DIR" "$BRANCH" "$SOURCE_SHA" "$FAILURES" "$GATE_RESULTS_FILE" "$JVM_SUMMARY_FILE" "$NATIVE_SUMMARY_FILE" "$APK_RECEIPT_FILE" "$TREE_STATUS" << 'PYEOF'
import json, datetime, sys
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
    "treeStatus": f"{tree_status} uncommitted files"
}
with open(receipt_file, "w") as f:
    json.dump(receipt, f, indent=2)
print(f"Receipt written: {receipt_file}")
PYEOF

echo "" | tee -a "$GATE_LOG"
echo "============================================================" | tee -a "$GATE_LOG"
echo "Finished: $(date '+%Y-%m-%d %H:%M:%S %z')" | tee -a "$GATE_LOG"
if [[ $FAILURES -eq 0 ]]; then
  echo "RESULT: ALL GATES PASSED" | tee -a "$GATE_LOG"
else
  echo "RESULT: $FAILURES GATE(S) FAILED" | tee -a "$GATE_LOG"
fi
echo "Log: $GATE_LOG" | tee -a "$GATE_LOG"
echo "Receipt: $RECEIPT_FILE" | tee -a "$GATE_LOG"
echo "============================================================" | tee -a "$GATE_LOG"

exit $FAILURES