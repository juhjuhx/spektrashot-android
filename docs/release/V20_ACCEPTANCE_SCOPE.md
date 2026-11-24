# SpektraShot V20 — Product Acceptance Scope

> Mission: `SPEKTRASHOT_COMMERCIAL_RELEASE_CLOSURE`
> Owner directive: 2026-11-24 "SpektraShot V20 — Commercial Release Closure & Autonomous Engineering"
> This document is the authoritative acceptance boundary for V20. It is deliberately conservative: anything not listed here as an in-scope deliverable is out of scope, and every external gate remains a gate until independently lifted.

## 1. Product goal (North Star)

Turn the existing SpektraShot R9.8 engineering preview into a **maintainable, formally-signed, legally-distributable Android digital-film camera product** that can be handed to a customer for acceptance. "Formally signed" and "legally distributable" are explicit targets, but they are **gated**: without a production key the outcome is `SIGNING_PENDING`, not a signed release.

## 2. In-scope product (what the customer actually gets)

The existing application, unchanged in architecture:

- Kotlin + Jetpack Compose UI, `MainActivity` shell with lifecycle/navigation/permissions/intents.
- Camera: CameraX/Camera2, manual controls (ISO / shutter / focus / EV), logical vs physical camera identity.
- Film Roll: atomic frame commit, selected-roll isolation, orphan reconciliation, original-never-overwritten.
- Contact Sheet: full-roll multi-page output, deterministic page filenames, retry atomicity.
- SpektraLab / darkroom: C++20 + Vulkan engine, JNI transaction lock, session ownership, memory admission.
- Export: full-roll export/recovery via `.partial` + atomic rename, sidecar metadata, render status isolation.
- Room v4 persistence, WorkManager batch development.
- Material 3 adaptive layout.

Numerical baselines (from V19, not re-derived here): JVM **1068/1068** (0 failed / 0 error / 0 skipped), instrumentation **128 passed / 0 failed / 7 skipped** (7 ProcessDeath tests need a separate harness), native library 20,700,752 B with 4/4 symbols.

## 3. P0 deliverables (must be attempted this cycle)

| ID | Deliverable | Done means |
|----|-------------|-----------|
| V20-01 | This acceptance scope | File exists; gates named; no scope expansion |
| V20-02 | Release signing architecture | Debug / Internal-QA / RC / Production separated; no key or secret in Git; missing key => `SIGNING_PENDING` + unsigned RC; executable sign + verify scripts; cert fingerprint receipt |
| V20-03 | Version / build identity unification | One version source; BuildConfig / filename / RELEASE_MANIFEST / UI About agree; versionCode monotonic; production applicationId unchanged |
| V20-04 | Security boundary (RG-08 / RG-09) | `file_paths.xml` no `"."` roots; `allowBackup=false`; BROWSABLE import bounded to untrusted-input limits; no INTERNET permission |
| V20-05 | Licensing / SBOM | LICENSE, THIRD_PARTY_NOTICES, SBOM.cdx.json, SOURCE_PROVENANCE, Corresponding Source instructions, BUILD_INSTRUCTIONS, CUSTOMER_LICENSE_NOTICE; every packaged component accounted for or `LICENSE_PENDING` |
| V20-06 | Local CI / Actions closure | Local CI evidence source; path probing, identity, signature separation, nonzero exit, negative suite 9/9; workflow patch produced if scope lacking; Actions NOT re-run |
| V20-07 | Product flow acceptance | Launch→Camera→Capture→Roll→Develop→Darkroom→Export→Restart→Recover on available emulator, or explicit failure record |
| V20-08 | PR provenance | Every legacy PR categorized with evidence; no unique-content PR closed without integration |
| V20-09 | Integrate PRs into main | Shortest traceable strategy, real independent review on exact SHA, normal GitHub merge, merge receipt; no bypass of protection |
| V20-10 | Commercial candidate package | Exact RC tree from owner §16; APK name reflects actual signature state; no key/photo/user DB in package |
| V20-11 | D:/666 physical consolidation | Usable canonical repo, active/preserved worktrees separated, dirty content preserved with SHA-256, rollback map valid, no photos lost |
| V20-12 | Post-migration build acceptance | Full local gate passes from consolidated path; scripts free of stale absolute paths |

## 4. P1 deliverables (after P0, if not blocked)

V20-13 single-source project status; V20-14 cohesion/coupling fixes with tests; V20-15 OpenCodeReview on final diff; V20-16 Claude→Astra handoff prompt; V20-17 13-section engineering report + delivery index; V20-18 next-stage TODO.

## 5. Explicit non-goals

- Linux server, cloud backend, login/accounts, remote rendering, large Rust rewrite.
- No multi-module forced rewrite, no new heavy framework, no new INTERNET permission, analytics, or cloud sync.
- No public store publishing or AAB upload.
- No changing the production `applicationId` without owner confirmation.
- No claiming unmeasured performance numbers (Vulkan / ART-OOM / native speed remain unmeasured).
- No redoing V13–V19 work; their receipts remain historical evidence.

## 6. Hard invariants (from owner directive + AGENTS.md)

1. Never fabricate `CODE_APPROVED` or any formal review.
2. Never bypass branch protection; never force-push.
3. Never mark CI as PASS when GitHub Actions has not run — it is `BLOCKED_BILLING`.
4. Never use an unauthorized production signing key; no key/password/token in Git or receipts.
5. Never delete user photographs or uncommitted work; no `reset --hard`, no `clean -fdx`, no force-delete worktree.
6. Never claim unmeasured performance.
7. Never edit `.github/workflows/ci.yml` without workflow scope; produce `CI_WORKFLOW_READY.patch` instead.
8. Never send the private repo to an unauthorized external LLM.
9. Local CI is the evidence source; skip is not pass; negative-path suite must fail closed for the expected reason.
10. Single-writer on `app/build.gradle.kts`, manifest, `file_paths.xml`, Room schema, JNI — coordinate, do not concurrently edit.

## 7. External gates — cannot be lifted by engineering in this cycle

| Gate | State | Why | Lift condition |
|------|-------|-----|----------------|
| GitHub Actions | `BLOCKED_BILLING` | Billing-rejected; workflow scope unavailable | Owner repairs billing / grants scope; then real run |
| Physical device | `DEVICE_PENDING` | No X200 Pro / MIAD01 attached | Attach hardware; run Level B acceptance |
| Independent review | `SELF_REVIEW_ONLY` | ChatGPT/Astra not available in harness this cycle | Astra reviews exact SHA via `CLAUDE_TO_ASTRA_V20.md` |
| Production signing | `SIGNING_PENDING` | No production key provided | Owner supplies key via external secure config |
| PR merge | `AUTHORIZED_SUBJECT_TO_REVIEW_AND_CHECKS` | Owner authorized merging, but required review/checks must be real | Review + checks satisfied, no protection bypass |

RAW capture, manual-sensor hardware behavior, high-memory/ART-OOM paths, and Vulkan performance are **unverified** on hardware and must be called out in the customer `KNOWN_LIMITATIONS.md`.

## 8. Minimum customer path (emulator, when available)

Launch → Camera opens → Capture succeeds → frame lands in selected Roll → Develop renders → Darkroom opens/adjusts → Export writes a valid JPEG (SOI/EOI, decodes) → App restart → Roll/export recover. Any step failing is recorded with logcat evidence; it is not silently skipped.

## 9. Definition of done for the cycle

Every P0 task has a status in `.agent-state/V20_TASK_LEDGER.json` (`CODE_VERIFIED` only with real evidence, `BLOCKED_EXTERNAL` otherwise). A Commercial RC package exists with an honest verdict of `CONDITIONAL_RC` / `SIGNING_PENDING` — **never** `COMMERCIAL_RELEASE_ACCEPTED` while any gate above is open. The final report lists real SHAs, real receipts, real remaining gaps, and the Claude→Astra handoff prompt.
