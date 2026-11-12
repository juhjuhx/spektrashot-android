# SpektraShot R9.7 Engineering Preview — Delivery Report

## RELEASE_TARGET
R9.7_ENGINEERING_PREVIEW

## APK
- Path: D:/666/spektrashot-integration/app/build/outputs/apk/debug/app-debug.apk
- SHA-256: ea0d471c343e93041a7e5bf0387cc3862f4d267230e7626cb4ec2a29ae513dec
- SHA-verified: YES
- Size: 84,625,452 bytes
- Signature: debug-key v2 (INTERNAL_TEST_ONLY — NOT production)
- versionName: R9.4.0-alpha
- versionCode: 14
- Integration HEAD: 9239126
- Branch: feat/r9-7-integration-gate
- Artifact Transfer: ARTIFACT_TRANSFER_PENDING — local path only, no cross-device transfer configured

## Build Gate
- JVM Tests: 357/357 PASS
- Lint: BUILD SUCCESSFUL (0 errors, 86 warnings pre-existing)
- APK Build: BUILD SUCCESSFUL

## Defect Status
| Defect | Status | PR | HEAD |
|--------|--------|----|----|
| F-01 Atomic Frame Commit | IMPLEMENTED_UNVERIFIED | #21 | 7a0e053 |
| F-02/F-04 Roll Ownership | IMPLEMENTED_UNVERIFIED | #21 | 7a0e053 |
| F-03 Contact Sheet Truncation | IMPLEMENTED_UNVERIFIED | #22+#29 | d936979/83b497f |
| F-05 JNI Global Slot Race | IMPLEMENTED_UNVERIFIED | #23 | ea06d3d |
| OOM MemoryBudget | IMPLEMENTED_UNVERIFIED | #28 | eff0d56 |
| Material 3 UI | IMPLEMENTED_UNVERIFIED | #25 | 0d1478c |
| CropSpec | IMPLEMENTED_UNVERIFIED | #25 | 0d1478c |
| DSH Harness | IMPLEMENTED_UNVERIFIED | #26 | 7949686 |
| Integration Gate | CODE_DONE | #30 | 9239126 |
| Vulkan Perf | PERF_UNMEASURED | — | — |

## DEVICE
DEVICE_PENDING — no X200 Pro / MIAD01 connected

## CI
CI_ROOT_CAUSE_UNVERIFIED — gh CLI has NO workflow scope (K-03), 3 runs fail ~3s/0 steps (GitHub Actions billing)

## PRs
| PR | Status | Review |
|----|--------|--------|
| #21 C1 | OPEN | no review |
| #22 C2-A | OPEN | no review |
| #23 JNI | OPEN | no review |
| #25 UI M3 | OPEN | no review |
| #26 DSH | OPEN | no review |
| #28 OOM | OPEN | no review |
| #29 F-03 | OPEN | no review |
| #30 Integration | OPEN | no review |
| #12 LUNA | DRAFT | do not touch |

## Merge Status
DO_NOT_MERGE — all 8 PRs awaiting ChatGPT CODE APPROVED

## Next Steps
1. ChatGPT reviews all 8 PRs → CODE APPROVED
2. Merge in dependency order: #21 → #22 → #23 → #25 → #26 → #28 → #29 → #30
3. Verify main CI green
4. TASK 08 Vulkan perf (DEVICE_PENDING)
5. Level B device acceptance (X200 Pro / MIAD01)
