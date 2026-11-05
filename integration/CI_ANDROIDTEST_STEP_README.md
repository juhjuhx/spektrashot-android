# CI Android Instrumentation Compile Step — BLOCKED_BY_PERMISSION

**Status: NOT PUSHED. Remote HEAD `.github/workflows/ci.yml` is UNCHANGED.**

## Verified gap (fresh read-only evidence, 2026-11-05)
- PR12 head `8ebeb94` ci.yml (1837B) **has** `./gradlew :app:compileDebugAndroidTestKotlin --no-daemon`
  (step: "Compile Android Instrumentation Tests", right after JVM Tests).
- PR15 head `18f5628` / main `31b6c2b3d` ci.yml (1714B) **does NOT have it** → instrumentation
  test sources are never compiled in mainline CI. Real gap, not fixed by any other step.
- Token `gho_` scopes = `gist, read:org, repo` — **no `workflow`** → GitHub API rejects
  `.github/workflows/*` writes with 404. Do not bypass via hardcoded token or unsafe URL.

## Delivered local artifacts (in this branch, NOT the live workflow)
- `integration/ci_androidtest_step.yml` — full corrected workflow (base = remote PR15 ci.yml,
  unchanged elsewhere) with the 3-line step inserted after "JVM Tests".
- `integration/ci_androidtest_step.patch` — unified diff against `a/.github/workflows/ci.yml`.

## Exact web-UI steps for the human (unblocks §9)
1. Open https://github.com/juhjuhx/spektrashot-android/edit/main/.github/workflows/ci.yml
   (or on this integration branch after the Draft PR is opened).
2. Find:
   ```yaml
         - name: JVM Tests
           run: ./gradlew :app:testDebugUnitTest --no-daemon

         - name: Lint
   ```
3. Insert between them:
   ```yaml
         - name: Compile Android Instrumentation Tests
           run: ./gradlew :app:compileDebugAndroidTestKotlin --no-daemon

   ```
4. Commit directly to the branch (or via a `workflow`-scoped PAT).
5. Re-run CI; confirm the new step appears as `completed success`.
6. Only then may this item be reported as CI-verified. Until then it stays
   **BLOCKED_BY_PERMISSION / NOT_RUN**.

## What is NOT claimed
- The workflow was NOT updated on any remote branch.
- `compileDebugAndroidTestKotlin` is executed locally in the verification matrix (T4),
  but a local compile is NOT the same as a CI step present on the remote HEAD.
- All other CI steps retained: JVM Tests, Lint, Native CMake Build, Assemble Debug APK,
  APK SHA-256, Artifact Upload.
