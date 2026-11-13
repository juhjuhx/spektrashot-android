# R9.7 Engineering Completion Plan

**Branch:** feat/r9-7-integration-recovery
**Base main:** 8e019467145844dc226699c2748bb3a4ead34100
**Local HEAD:** 3ed03892c559bd409a0b8dc8df4dc975288fd8eb
**PR:** #31 (https://github.com/juhjuhx/spektrashot-android/pull/31)
**Mode:** LONG_CYCLE / IMPLEMENTATION_FIRST / UNATTENDED_WHILE_CAPABLE
**Date:** 2026-11-13

## North Star

產生一份真正能安裝、操作、拍攝、完整顯影並保留整卷照片的 R9.7 Engineering Preview APK。

## Constraints (from AGENTS.md + Luna mandate)

- 不捏造：所有完成/PASS/已修復必須對應實際檔案變更、實際執行的指令與輸出、或 CI run 連結。
- 不捏造效能：沒有 DEVICE_PENDING 轉綠前，任何「加速 N%」不得寫進文件或回報。
- 不為架構漂亮而重寫：R7 資產保留，R8 是加法。
- 不得直接操作 JNI 全域 result slot 於 Film Roll、Contact Sheet、UI 層；RenderCoordinator 唯一渲染排程持有者。
- 不 Force Push，不合併 main，不對自己核發 CODE APPROVED，不公開 Release，不刪使用者照片，不重置其他工作樹。
- 單一寫入者：同一時間同一個 Room Schema / cpp/ / build.gradle.kts 只能一名 Builder 寫入。

## Task Graph (P0 → P1 → P2)

| Task | Priority | Depends On | Description |
|------|----------|------------|-------------|
| R97-01 | P0 | — | Contact Sheet Retry Atomic Page State — PageResult-based merge, failed→success updates URI+Status+Error together |
| R97-02 | P0 | R97-01 | Contact Sheet First-Create / Room Upsert — overallStatus exported/partial/failed on first create |
| R97-03 | P0 | — | JNI Native Ownership / Session Lifecycle — Render/Copy/End/Close/Concurrent session safety |
| R97-04 | P0 | R97-01, R97-02 | Room v1–v4 Historical Migration — data retention on real historical DB upgrade |
| R97-05 | P0 | R97-01, R97-02, R97-04 | Full Roll Development / Export Recovery — 12/36/72 frames, multi-page, retry/restart |
| R97-06 | P0 | — | Spectral Memory Budget / OOM — MemoryBudgetController, RenderCoordinator, JNI buffers |
| R97-07 | P1 | — | Material 3 Camera / Darkroom Runtime — FilmPicker, LensSelector, ZoomEVControl, etc. |
| R97-08 | P1 | — | Crop / Output Fidelity — 4:3, 3:2, 16:9, 1:1; 24MP/50MP; orientation/mirror/sensor crop |
| R97-09 | P0 | — | Android Emulator Bring-up — SDK/AVD/Gradle/JDK/NDK inventory, instrumentation |
| R97-10 | P1 | — | CI K-03 / Integration Strategy — merge order #21→#31, verify main CI + APK |
| R97-11 | P0 | All P0 | Final Engineering Preview APK — build, lint, JVM, APK SHA-256, INTERNAL_TEST_ONLY |
| R97-12 | P2 | — | D:/666 Workspace Consolidation — read-only inventory, hash, rollback map |

## Level A Completion (Engineering Preview Candidate)

- Product P0 fixes done.
- Contact Sheet full-roll output + retry consistent.
- JNI Result Ownership no known critical race.
- Room Migration has credible tests.
- JVM Tests, Lint, Native, APK Build pass.
- APK SHA-256, signature, source traceable.
- Android Runtime Tests run; unable-to-run explicitly Pending.
- PR #31 pushed latest implementation + acceptance record updated.

## Level B (Device Acceptance) — DEVICE_PENDING

Requires X200 Pro / MIAD01 physical device. Cannot be substituted by emulator/JVM.

## Open Objectives (from R95_RUN_STATE.json)

1. ChatGPT CODE APPROVED PR #21→#31
2. Merge order: #21→#22→#23→#25→#26→#28→#29→#30→#31 → verify main CI + APK
3. TASK 08 Vulkan perf (DEVICE_PENDING: no X200 Pro/MIAD01)
4. Level B device acceptance
5. D:/666 consolidation verification
6. R9.7_ENGINEERING_PREVIEW_READY / DEVICE_ACCEPTANCE_PENDING

## External Blockers

- ChatGPT CODE APPROVED required before any PR merge
- CI K-03: gh CLI no workflow scope, ci.yml not editable, CI_ROOT_CAUSE_UNVERIFIED
- DEVICE_PENDING: no X200 Pro/MIAD01 physical devices
