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
mkdir -p "$LOG_DIR"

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

GATE_LOG="$LOG_DIR/ci-local-$(date +%Y%m%d-%H%M%S).log"
echo "============================================================" | tee -a "$GATE_LOG"
echo "ci-local.sh — SpektraShot R9.8 Local CI Gate" | tee -a "$GATE_LOG"
echo "Started: $(date '+%Y-%m-%d %H:%M:%S %z')" | tee -a "$GATE_LOG"
echo "Worktree: $ROOT_DIR" | tee -a "$GATE_LOG"
echo "Branch: $(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo UNKNOWN)" | tee -a "$GATE_LOG"
echo "HEAD: $(git rev-parse HEAD 2>/dev/null || echo UNKNOWN)" | tee -a "$GATE_LOG"
echo "============================================================" | tee -a "$GATE_LOG"

FAILURES=0

run_gate() {
  local label="$1"
  shift
  echo "" | tee -a "$GATE_LOG"
  echo "--- GATE: $label ---" | tee -a "$GATE_LOG"
  if "$@" 2>&1 | tee -a "$GATE_LOG"; then
    echo "PASS: $label" | tee -a "$GATE_LOG"
  else
    local rc=${PIPESTATUS[0]}
    echo "FAIL: $label (exit $rc)" | tee -a "$GATE_LOG"
    FAILURES=$((FAILURES + 1))
  fi
}

run_gate "JVM unit tests (:app:testDebugUnitTest)" \
  ./gradlew :app:testDebugUnitTest --no-daemon

run_gate "Lint (:app:lintDebug)" \
  ./gradlew :app:lintDebug --no-daemon

if [[ $SKIP_NATIVE -eq 0 ]]; then
  run_gate "Native build (:app:externalNativeBuildDebug)" \
    ./gradlew :app:externalNativeBuildDebug --no-daemon
else
  echo "SKIP: Native build (--no-native)" | tee -a "$GATE_LOG"
fi

run_gate "APK package (:app:assembleDebug)" \
  ./gradlew :app:assembleDebug --no-daemon

# Test result summary from JUnit XML
echo "" | tee -a "$GATE_LOG"
echo "--- TEST RESULT SUMMARY ---" | tee -a "$GATE_LOG"
TEST_RESULTS_DIR="$ROOT_DIR/app/build/test-results/testDebugUnitTest"
if [[ -d "$TEST_RESULTS_DIR" ]]; then
  python3 - "$TEST_RESULTS_DIR" << 'PYEOF' 2>&1 | tee -a "$GATE_LOG"
import sys, glob, re
test_dir = sys.argv[1]
files = glob.glob(f"{test_dir}/TEST-*.xml")
total_tests = total_failures = total_errors = total_skipped = 0
for f in files:
    content = open(f, encoding="utf-8", errors="replace").read()
    m = re.search(r'tests="(\d+)"', content); total_tests += int(m.group(1)) if m else 0
    m = re.search(r'failures="(\d+)"', content); total_failures += int(m.group(1)) if m else 0
    m = re.search(r'errors="(\d+)"', content); total_errors += int(m.group(1)) if m else 0
    m = re.search(r'skipped="(\d+)"', content); total_skipped += int(m.group(1)) if m else 0
print(f"Test classes: {len(files)}")
print(f"Tests: {total_tests}, Failures: {total_failures}, Errors: {total_errors}, Skipped: {total_skipped}")
if total_failures > 0 or total_errors > 0:
    print("RESULT: FAIL — test failures or errors present")
    sys.exit(1)
else:
    print("RESULT: PASS — all tests passed")
PYEOF
else
  echo "WARN: No test results directory found at $TEST_RESULTS_DIR" | tee -a "$GATE_LOG"
fi

# APK receipt
APK_PATH="$ROOT_DIR/app/build/outputs/apk/debug/app-debug.apk"
if [[ $SKIP_APK -eq 0 && -f "$APK_PATH" ]]; then
  echo "" | tee -a "$GATE_LOG"
  echo "--- APK RECEIPT ---" | tee -a "$GATE_LOG"
  APK_SHA=$(sha256sum "$APK_PATH" | awk '{print $1}')
  APK_SIZE=$(stat -c%s "$APK_PATH" 2>/dev/null || wc -c < "$APK_PATH")
  echo "APK path: $APK_PATH" | tee -a "$GATE_LOG"
  echo "APK SHA-256: $APK_SHA" | tee -a "$GATE_LOG"
  echo "APK size: $APK_SIZE bytes" | tee -a "$GATE_LOG"
elif [[ $SKIP_APK -eq 1 ]]; then
  echo "SKIP: APK receipt (--skip-apk)" | tee -a "$GATE_LOG"
fi

echo "" | tee -a "$GATE_LOG"
echo "============================================================" | tee -a "$GATE_LOG"
echo "Finished: $(date '+%Y-%m-%d %H:%M:%S %z')" | tee -a "$GATE_LOG"
if [[ $FAILURES -eq 0 ]]; then
  echo "RESULT: ALL GATES PASSED" | tee -a "$GATE_LOG"
else
  echo "RESULT: $FAILURES GATE(S) FAILED" | tee -a "$GATE_LOG"
fi
echo "Log: $GATE_LOG" | tee -a "$GATE_LOG"
echo "============================================================" | tee -a "$GATE_LOG"

exit $FAILURES
