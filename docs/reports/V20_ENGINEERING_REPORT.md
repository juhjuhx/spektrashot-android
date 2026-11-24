# SpektraShot V20 — Engineering Report

**Mission:** SPEKTRASHOT_COMMERCIAL_RELEASE_CLOSURE
**Date:** 2026-11-24 · **Branch:** `feat/r9-8-c4-engineering` · **HEAD:** `51fa692`
**Verdict:** `R9.8_ENGINEERING_PREVIEW_READY / COMMERCIAL_RC (CONDITIONAL)` — DEVICE_ACCEPTANCE_PENDING, SIGNING_PENDING, no independent CODE_APPROVED.

Material basis for this report: actual git topology and commits in the worktree, the local-CI receipt of record, an independent read-only subagent audit of the V20 slice, and an emulator E2E run. GitHub Actions never ran (billing blocked); no physical device was attached; no independent approval was granted.

## 1. Product Identity

| Field | Value |
|---|---|
| Product | SpektraShot — offline Android digital-film camera + darkroom |
| versionName / code | `R9.8.0-rc` / 14 (single source `version.properties`) |
| channel | COMMERCIAL_RC |
| applicationId | `com.spektrashoot.app` (debug `.debug`, internalQa `.internalqa`) |
| source SHA (RC) | `9d93b42abbadebcece92b1a5e55b65c8dd0fdf8f` (APK + Corresponding Source) |
| license | GPL-3.0-or-later; CC BY-SA 4.0 for spektrafilm profiles |

## 2. Delivery Status

- Commercial RC package: `D:/666/SpectraShot/delivery/SpektraShot-Commercial-RC/` — 27 files, SHA256SUMS 26/26 OK, no secrets or photos.
- APK: unsigned `UNSIGNED_SIGNING_READY` / `SIGNING_PENDING` — not a customer-release artifact.
- PR #34: Ready for Review, MERGEABLE, `reviewDecision=""`; merge held.
- External gates: CI BLOCKED_BILLING · DEVICE_PENDING · SELF_REVIEW_ONLY · SIGNING_PENDING.

## 3. Architecture

Kotlin/Compose UI → ViewModel/UseCases → repositories (Room, durable asset store) → `RenderCoordinator` (sole render scheduler) → `SpectralEngine`/JNI → C++20 SpektraLab (Vulkan Compute + FAST fallback). Camera layer uses CameraX + Camera2 interop; `SpektraCameraManager` reports real bound camera IDs. Single-writer rules preserved on `app/build.gradle.kts`, Room schema, JNI and `MainActivity.kt`.

## 4. Frontend

Material 3 adaptive layout; manual control panel with log-scale shutter slider; darkroom with non-destructive re-editing; film-roll/contact-sheet screens. Build identity/version shown from `PackageManager.versionName`. Recent-photo uses the Android system picker (GetContent).

## 5. Backend (device-local)

No cloud/server. Room `spektrashoot_rolls.db` (v4 schema) is authoritative for rolls/photos/frames/contact sheets. `DurableAssetStore` persists originals under `Pictures/SpektraShot/` with an app-internal fallback; `exportRoll/recoverRoll` write `.partial` then atomically rename and reconcile orphans (`deleted` always 0). No INTERNET permission.

## 6. Module Matrix

| Responsibility | Source path | State authority | Test | Device | Known issue / next |
|---|---|---|---|---|---|
| Camera + manual controls | `app/src/main/java/com/spektrashoot/app/camera/` | SpektraCameraManager | 34+ unit tests, emulator E2E | RAW/manual PENDING | physical HAL validation |
| Film roll atomicity | `library/AtomicFrameCommitter.kt`, `FilmRollRepository.kt` | Room | 13+ tests, journey 2/2 | emulator PASS | none P0 |
| Contact sheet | `library/ContactSheetSourcePolicy.kt`, `ContactSheetRepository.kt` | Room | multi-page tests | emulator PASS | 18/22 profile hash refresh |
| Render/JNI | `render/SpectralEngine.kt`, `cpp/spektralab/jni/spektralab_jni.cpp` | JniTransactionLock + session ownership | instrumented 9/9 | emulator PASS | Vulkan UNMEASURED |
| Export/recovery | `library/FilmRollRepository.kt`, `OrphanAssetReconciler.kt` | file+Room | tests + E2E | emulator PASS | none P0 |
| Signing/identity | `app/build.gradle.kts`, `version.properties`, `signing/` | external key env | BuildIdentityV20Test 5/5 | N/A | key supply pending |
| Security boundary | `AndroidManifest.xml`, `res/xml/file_paths.xml` | static config | SecurityBoundaryV20Test 8/8 | share path fixed | none P0 |
| CI | `scripts/ci-local.sh`, `docs/release/ci.yml.ready` | receipt | 6 gates + 9/9 negative | N/A | workflow scope blocked |

## 7. Integration

`main → #31 → #32 → #34 → V20` is linear; V20 commits already contain #31/#32/#34 heads as ancestors. #33 is independent research docs. Legacy #21–#30 are CLOSE_SUPERSEDED (content present in HEAD); #12/#26 need human decisions. Merge plan: single ff-only of main to candidate after CODE_APPROVED (`docs/release/V20_MERGE_PLAN.md`).

## 8. Build and Release

Local gate of record `ci-receipt-20261124-200254.json`: exit 0, JVM 1081/1081, lint/native/APK PASS, debug signed, release unsigned. Reproducible unsigned release build (deterministic SHA at a given source). Actions workflow proposal + patch prepared but unpushable (no workflow scope).

## 9. Security and Licensing

FileProvider roots narrowed to explicit shared dirs including the internal fallbacks found by audit (F-01 fixed); `allowBackup=false` + data-extraction exclusions; BROWSABLE/WRITE_MEDIA_IMAGES/INTERNET removed. GPL-3.0 license file, CycloneDX SBOM (139 components, hashes verified), third-party notices, 4 LICENSE_PENDING assets disclosed; Corresponding Source is a separate archive, not the private repo.

## 10. Local Workspace

`D:/666/SpectraShot/` already consolidated (13 linked worktrees + canonical, backups/manifests/rollback). Unrelated `D:/666` projects untouched. RC package under `delivery/`. No destructive moves made.

## 11. Roadmap

- **Completed:** V20-00..08, V20-10, V20-13, V20-16; audit F-01..F-04 fixes.
- **Current:** V20-09 merge held on external review.
- **Ready:** V20-11/12 workspace verification, V20-17 report, V20-18 next-stage plan.
- **Device pending:** RAW/DNG, manual hardware, X200 Pro/MIAD01.
- **Blocked external:** GitHub Actions (billing), production signing (key), independent review, PR merge (review gate).

## 12. Independent Verdict

A read-only independent audit (subagent) returned `CHANGES_REQUIRED`, no P0. All four findings were fixed and verified (focused test 8/8; full gate 1081/1081). No formal Astra/ChatGPT `CODE_APPROVED` exists — this remains SELF_REVIEW_ONLY. ART-OOM/Vulkan UNMEASURED; CI never ran; device NOT accepted.

## 13. Handoff

See `docs/handoff/CLAUDE_TO_ASTRA_V20.md` for the full Claude→Astra review prompt (owner goal, exact SHAs, P0 evidence, open gaps, and the requested `CODE_APPROVED` / `CHANGES_REQUIRED` / `REVIEW_PARTIAL` decisions with Finding/Source SHA/File:Line/Risk/Fix/Regression format). Next exact action: obtain real independent review; then ff-only merge main → candidate and re-run the gate on main; supply production key for full commercial release.
