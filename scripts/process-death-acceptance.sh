#!/usr/bin/env bash
# R97-V9-T3 — 進程死亡驗收（兩段式，順序不可顛倒）
#
# 為什麼要兩個獨立進程：
#   在同一個進程裡把鎖關掉再開，證明的是「我關了鎖」，不是「OS 收回了鎖」。
#   只有讓持有鎖的進程真的死掉，再由**另一個**進程去搶同一把鎖，
#   才能證明 OS 的 FileLock 回收行為。
#
# 預期結果：
#   PHASE 1 → "Process crashed."（這是設計，不是失敗）
#   PHASE 2 → "OK (6 tests)"
#
# 用法：
#   bash scripts/process-death-acceptance.sh
#
# 前置：emulator-5554 已開機、兩個 APK 已安裝。

set -u

ADB="${ADB:-$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe}"
PKG="com.spektrashoot.app.debug"
RUNNER="$PKG.test/androidx.test.runner.AndroidJUnitRunner"
LOGDIR="${LOGDIR:-/d/666/.spektrashot/logs}"

if [ ! -x "$ADB" ]; then
  echo "FAIL: adb not found at $ADB" >&2
  exit 2
fi

mkdir -p "$LOGDIR"

echo "=== PHASE 1: writer acquires the publish lock and dies holding it ==="
"$ADB" logcat -c
PHASE1_LOG="$LOGDIR/R97-V9-T3-phase1.log"
"$ADB" shell am instrument -w -r \
  -e class com.spektrashoot.app.ProcessDeathWriterInstrumentedTest \
  -e processDeathWriter true \
  "$RUNNER" > "$PHASE1_LOG" 2>&1
PHASE1_EXIT=$?

if grep -q "Process crashed" "$PHASE1_LOG"; then
  echo "PASS: the writer died inside the publish lock (expected — that is the evidence)"
else
  echo "FAIL: the writer did NOT die. This run proves nothing." >&2
  echo "      If killProcess was intercepted, the acceptance is invalid." >&2
  tail -20 "$PHASE1_LOG" >&2
  exit 3
fi

# 讓 OS 有機會完成進程回收與鎖釋放。不需要很久，但不能是零。
sleep 2

echo "=== PHASE 2: a fresh process verifies the OS reclaimed the lock ==="
PHASE2_LOG="$LOGDIR/R97-V9-T3-phase2.log"
"$ADB" logcat -c
"$ADB" shell am instrument -w -r \
  -e class com.spektrashoot.app.ProcessDeathRecoveryInstrumentedTest \
  -e processDeathWriter true \
  "$RUNNER" > "$PHASE2_LOG" 2>&1
PHASE2_EXIT=$?

if grep -q "OK (6 tests)" "$PHASE2_LOG"; then
  echo "PASS: OK (6 tests) — OS released the lock, the placeholder was reclaimable,"
  echo "      publication succeeded, unrelated files survived, a leftover .lock file"
  echo "      did not block publication."
  echo ""
  echo "logs: $PHASE1_LOG"
  echo "      $PHASE2_LOG"
  exit 0
fi

echo "FAIL: phase 2 did not report OK (6 tests)" >&2
grep -E "STATUS_CODE: -|AssertionError|FAILURES|Tests run" "$PHASE2_LOG" | head -20 >&2
exit 4
