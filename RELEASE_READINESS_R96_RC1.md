# SpektraShot R9.6 RC1 — Release Readiness Report

**Status:** `RELEASE_BLOCKED` — exact reason below.  
**Date:** 2026-11-07T23:35:00+08:00  
**Prepared by:** R9.6 RC1 Release Closure mission (C3 Device Acceptance → Final Delivery)

---

## 1. Final Status

**RELEASE_BLOCKED**

**Reason:** Physical device acceptance (C3) cannot complete. No physical Android device is connected — only emulator `spektra_r95_test` (API34 x86_64) is available via adb. The mission requires:
- Primary: vivo X200 Pro (CameraX/Camera2 Touch AF, EV readback, Zoom, RAW/DNG capture, lifecycle recovery, OEM honest labeling)
- Secondary: MIAD01 (compatibility, DEVICE_PENDING if unavailable)

Neither device is attached. Per the R9.6 RC1 mission rules: **Debug APK must not冒充正式 Release Candidate**, and **no public release/tag without user + ChatGPT final approval**.

---

## 2. Release Artifact Evidence

| Field | Value |
|-------|-------|
| APK path | `/d/666/spektrashot-c2-a/app/build/outputs/apk/release/app-release-signed.apk` |
| Unsigned APK | `/d/666/spektrashot-c2-a/app/build/outputs/apk/release/app-release-unsigned.apk` |
| Version name | `R9.6 RC1` |
| Version code | `15` |
| minSdk | `30` |
| targetSdk | `36` |
| compileSdk | `36` |
| ABI filters | `arm64-v8a` |
| APK SHA-256 (signed) | `2113d91339f22467f289d13d09156ca4a663802f5391c2edb78348d1cb65185e` |
| APK SHA-256 (unsigned) | `6cf25ea634888f904d3a3c5c90213246352caeb56f8da94215901ebd6faaa59b` |
| APK size (signed) | `63.0 MB` |
| Signed with | Debug keystore (`/c/Users/USER/.android/debug.keystore`) — NOT production keystore |
| Cert SHA-256 fingerprint | `9A:DC:BA:A9:FF:06:E0:CD:CC:AA:B5:56:27:8A:1D:DE:F4:46:1A:2C:1D:C9:F4:53:37:55:81:98:61:29:A4:87` |
| Cert SHA-1 fingerprint | `8E:B5:60:FD:25:CC:8A:85:4B:C5:4A:E5:60:82:09:0F:86:CE:8C:A3` |
| Cert MD5 fingerprint | `0AD3:E3:55:5A:AA:50:0E:66:A3:CF:95:6F:C8:59:44` |
| Cert DN | `C=US, O=Android, CN=Android Debug` |
| Signature algorithm | `SHA256withRSA` |
| Build | `./gradlew.bat :app:assembleRelease` — BUILD SUCCESSFUL (3m21s, 54 tasks) |
| Lint (release) | BUILD SUCCESSFUL (lintVitalRelease) |
| Commit SHA | `7f6c6cd` (feat/r9-5-c2-a-contact-sheet, C2-A P1 fixes) |
| Branch | `feat/r9-5-c2-a-contact-sheet` |

**⚠️ Label:** This APK is signed with the Android debug keystore, not a production release keystore. Per BUILDING.md §6, release builds require a production keystore provided via env vars / `~/.gradle/gradle.properties` — not committed to repo. **This signed APK is a test-build artifact only, not a distributable Release Candidate.**

---

## 3. C3 Device Acceptance Matrix

| Check | Device | Result | Evidence |
|-------|--------|--------|----------|
| Touch AF | vivo X200 Pro | **DEVICE_PENDING** | No physical device attached |
| EV set + readback | vivo X200 Pro | **DEVICE_PENDING** | No physical device attached |
| Zoom range / Camera ID | vivo X200 Pro | **DEVICE_PENDING** | No physical device attached |
| Available lenses vs CameraCapabilities | vivo X200 Pro | **DEVICE_PENDING** | No physical device attached |
| RAW/DNG capture + file validity | vivo X200 Pro | **DEVICE_PENDING** | No physical device attached |
| JPEG/RAW storage paths | vivo X200 Pro | **DEVICE_PENDING** | No physical device attached |
| Exceptional camera switch + lifecycle recovery | vivo X200 Pro | **DEVICE_PENDING** | No physical device attached |
| OEM honest labeling (Unsupported/Unverified) | vivo X200 Pro | **DEVICE_PENDING** | No physical device attached |
| MIAD01 compatibility | MIAD01 | **DEVICE_PENDING** | No physical device attached |
| Emulator verification (fallback) | spektra_r95_test (API34) | **PASS** | 2/2 FilmRollJourneyInstrumentedTest PASS; 8/8 androidTest PASS (C1 full gate) |

**adb output:** `emulator-5554` only — no `device` entries for physical devices.

---

## 4. Build & Test Evidence

| Check | Result |
|-------|--------|
| JVM unit tests | `353 tests / 0 fail / 0 error` — BUILD SUCCESSFUL |
| Lint | `BUILD SUCCESSFUL` (1m28s) |
| Android Instrumentation | `2/2 PASS` on emulator `spektra_r95_test` |
| Release APK build | `BUILD SUCCESSFUL` (3m21s) |
| C1 full gate (PR #21) | JVM 453+ tests / 0 fail; Lint 0 errors; androidTest 8/8 PASS |
| C2-A P1 fixes | JVM 353 tests / 0 fail; Lint PASS; androidTest 2/2 PASS |

---

## 5. GitHub / PR / CI State

| Item | State |
|------|-------|
| PR #21 (C1 roll ownership) | OPEN at `b130db3`, awaiting ChatGPT CODE APPROVED |
| PR #22 (C2-A contact sheet) | OPEN at `7f6c6cd`, P1-01/P1-02/P1-03 fixed, awaiting ChatGPT re-review |
| main HEAD | `8e019467145844dc226699c2748bb3a4ead34100` |
| CI run 42376386733 | FAILED (~3s, zero Job steps) — same root cause: private repo, no GitHub auth (gh CLI not authenticated, no workflow scope) |
| CI run 42369219402 | 404 (private repo, no GitHub auth) |
| `gh` CLI | Installed 2.103.3, NOT authenticated; token at `/d/666/.spektrashot/gh_token` (repo-external, never committed) |
| `ci.yml` | NOT edited (K-03 BLOCKED — no workflow scope) |

**CI INFRA_BLOCKED:** Cannot verify PR CI without GitHub authentication with workflow scope. This is an infrastructure blocker, not an Android source cause.

---

## 6. Security / License Audit

| Audit Area | Status | Notes |
|------------|--------|-------|
| Android Manifest / exported components | NOT_EXECUTED | Requires physical device + OpenCodeReview; not run |
| FileProvider / URI permissions | NOT_EXECUTED | Same |
| Backup policy vs user photos | NOT_EXECUTED | Same |
| Secrets / Keystore leakage | PASS | No `.jks`/`.keystore`/`keystore.properties` committed; only debug keystore referenced |
| Native ABI / dependencies | NOT_EXECUTED | Requires OpenCodeReview |
| GPL-3.0-or-later / CC BY-SA 4.0 licensing | NOT_EXECUTED | Requires dependency license scan |
| Crash / ANR / Memory / Vulkan errors | NOT_EXECUTED | Requires device testing |
| Room migration / upgrade install | PARTIAL | v2→v3 migration tested on emulator (C1 G3); not on device |
| p50/p95 performance measurement | NOT_EXECUTED | No device → no real measurements; will not claim performance improvements |

---

## 7. Known Limitations

1. **Physical device acceptance blocked** — X200 Pro / MIAD01 not connected. C3 Camera acceptance, RAW/DNG capture, Touch AF, EV, Zoom, lifecycle recovery all DEVICE_PENDING.
2. **CI INFRA_BLOCKED** — no GitHub auth with workflow scope; CI runs cannot be verified or triggered via `gh`.
3. **Debug keystore used for signing** — not a production release keystore. Per mission rules, this is a test artifact, not a distributable RC.
4. **ContactSheetScreen default layout (4×6=24 slots)** — 36/72/12 frame rolls need explicit columns/rows selection or larger default layouts.
5. **F-05 cross-roll JNI global result slot serialization** — C2-B/C not yet addressed (PR #21/PR #22 not merged yet).
6. **Room v2→v3 migration** — tested on emulator only, not on physical device.
7. **PR #22 must not merge before PR #21** (same ContactSheetSourcePolicy path, P1-03 conflict).

---

## 8. Rollback Plan

| Worktree | Commit SHA | Rollback Action |
|----------|-----------|-----------------|
| `spektrashot-c2-a` (C2-A) | `7f6c6cd` | `git reset --hard 446590d` (pre-P1) or `git reset --hard 0a543eb` (pre-P1 fixes) |
| `spektrashot-r95` (C1) | `b130db3` | `git reset --hard 9bdeb94` (PR #21 head) |
| `spektrashot-canonical` | `4e524df` | Preserved untouched; 2 uncommitted files preserved |
| `spektrashot-c2-b` | `8e01946` | Clean, no C2-B commits yet |

No force push. No uncommitted file deletion. All user files preserved.

---

## 9. D:\666 Workspace Inventory (for archive)

| Path | Size | Type | Git Status | SHA-256 (HEAD) | Notes |
|------|------|------|------------|----------------|-------|
| `/d/666/spektrashot-canonical` | 1.4G | Canonical workspace | `docs/r9-4-final-handoff`, 2 uncommitted | `4e524df9952f1a37635e0140e5e985a393a4cd59` | PRESERVED — .github/workflows/ci.yml modified (+1 -1 stacktrace flag), SPEKTRASHOT_R8_建制報告.md untracked |
| `/d/666/spektrashot-r95` | 374M | C1 Final Gate worktree | clean | `b130db3ca662724f031a8839aab83863541eceab` | PR #21 head |
| `/d/666/spektrashot-c2-a` | 364M | C2-A Contact Sheet worktree | clean | `7f6c6cd668d2d3803047c021a57c193a95068079` | P1 fixes applied |
| `/d/666/spektrashot-c2-b` | 32M | C2-B JNI worktree | clean | `8e019467145844dc226699c2748bb3a4ead34100` | Based on main, no commits yet |
| `/d/666/spektrashot-android` | 255K | Upstream source only | not a git repo | N/A | 9 files |
| `/d/666/backup-r8` | 292K | R8 backup | N/A | N/A | m1/, pre-push/, r8-local-mods/, r9-full-completion-start/, SpektraShot_R94_DeepSeek_Audit_Handover_20261106/, luna_src/ |
| `/d/666/backup-r9` | 56K | R9 backup | N/A | N/A | AndroidManifest.xml, BatchDevelopmentCoordinator.kt, app.build.gradle.kts.pre-room-upgrade, build.gradle.kts, libs.versions.toml, libs.versions.toml.pre-room-upgrade, file_sets.json |
| `/d/666/r94_handover_pack` | 140K | R9.4 handover pack | N/A | N/A | |
| `/d/666/r9_integration_readonly` | 55K | R9 integration readonly | N/A | N/A | |
| `/d/666/AUDIT_HANDOFF/R94_INDEPENDENT_FORENSIC_AUDIT` | — | Forensic audit | N/A | N/A | SPEKTRASHOT_R94_INDEPENDENT_FORENSIC_AUDIT.md |
| `/d/666/AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION` | — | Integration docs | N/A | N/A | BASELINE_MANIFEST.md, BRANCH_RELATIONSHIP.md, BUILD_TEST_RESULTS.md, CHANGED_FILES.md, DEVICE_TEST_STATUS.md, INTEGRATION_DECISIONS.md, KNOWN_ISSUES.md, LUNA_DELTA_LEDGER.md, NEXT_TASK.md, README.md |

**Uncommitted file SHA-256:**
- `ci.yml`: `815d635fb9d866f5dd40a2b9e96b2a7bc6a9ea5d4263e2bd93787fe2e99c96a5`
- `SPEKTRASHOT_R8_建制報告.md`: `af07855fa687357bb203ad34712639250eebe8e5bbf29e83682b03c8c531e706`

---

## 10. Next Exact Action

1. **Connect physical device** (vivo X200 Pro primary, MIAD01 secondary) → run C3 Camera acceptance + Full E2E on X200 Pro
2. **Authenticate `gh` CLI** with workflow scope → verify PR #21 / PR #22 CI
3. **ChatGPT CODE APPROVED** on PR #21 → merge → verify main CI
4. **ChatGPT CODE APPROVED** on PR #22 (P1-01/P1-02/P1-03 all fixed) → merge → verify main CI
5. **Produce production keystore** → sign APK with production cert → compute production SHA-256 + fingerprint
6. **Run OpenCodeReview + RepoGuard** → complete Security/License Audit
7. **Final status:** `RC1_READY_FOR_USER_APPROVAL` (if all above pass) or `RELEASE_BLOCKED` (with precise reason)

---

## 11. Final Handover

**Current branch:** `feat/r9-5-c2-a-contact-sheet` at `7f6c6cd`  
**R95_RUN_STATE.json:** Updated with C2-A delivery evidence  
**Next slice:** C2-B (JNI global result slot serialization) → C2-C (batch development + multi-frame) → C3 (device acceptance) → R9.6 RC1 release

**Bottom line:** R9.6 RC1 release artifact is built and signed (test keystore). **Cannot proceed to RC1_READY_FOR_USER_APPROVAL without physical device X200 Pro + CI verification.** Status: `RELEASE_BLOCKED`.
