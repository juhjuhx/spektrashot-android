# TRANSPORT_RECEIPT — R9.9-A2 Delivery Package

**Product branch:** feat/r08-a2-camera-route-controller  
**HEAD:** 656d808  
**Base main:** 0063cc432abde3c23e3e603203eb7a4cdd957b69  
**PR:** https://github.com/juhjuhx/spektrashot-android/pull/41  
**Date:** 2026-12-11  
**Delivered to:** ChatGPT independent acceptance

## Package contents

| Item | Path (in this ZIP) |
|---|---|
| BUILD_GOAL | BUILD_GOAL.md |
| SOURCE_TREE | SOURCE_TREE.txt |
| SHA256SUMS | SHA256SUMS.txt |
| QA APK | qa/app-internalQa.apk |
| QA manifest | manifests/INTERNAL_QA_MANIFEST.json |
| Release manifest | manifests/RELEASE_MANIFEST.json |
| CI receipt | artifacts/ci-receipt-20261211-231137.json |
| CI log | artifacts/ci-local-20261211-231137.log |
| Delivery acceptance doc | docs/release/V21_DELIVERY_ACCEPTANCE.md |

## Artifact digests

```
70db7ba99a759e6bc57946ac0602c391c3aceb04dc6c0e495acfc351bc45d01c  debug/app-debug.apk
cf5e98728a65fafcaa9e97c41858db9b5a3f303dcb5c2b5387003a083f773722  qa/app-internalQa.apk
b8303d30b06c50b7fb8e5c62263da1da3af25b5a9f2538221c74645bd0937613  release/app-release-unsigned.apk
```

## Verification status

- Local CI 7 gates: ALL PASSED (NDK, Room, APK, JVM, Lint, Native, Tooling)
- JVM tests: 1271 tests, 0 failures, 0 errors
- CameraRouteControllerTest: 31 tests, 0 failures
- QA APK: signed, verified, structure valid, package com.spektrashoot.app.internalqa
- Release APK: unsigned (SIGNING_PENDING — no external production key supplied)
- Source commit: 0063cc432abde3c23e3e603203eb7a4cdd957b69 (merged main)

## Receiver instructions

1. Verify QA APK SHA-256 = cf5e98728a65fafcaa9e97c41858db9b5a3f303dcb5c2b5387003a083f773722
2. Review PR #41 HEAD = 656d808
3. Confirm acceptance → SHA-fixed merge to main
4. Release APK requires external production signing key before production ship

## Next milestone

R9.9-A2 → A2.2 → R9.9-B → R9.9-C → R10 → Release
