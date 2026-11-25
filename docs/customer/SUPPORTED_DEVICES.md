# SpektraShot — Supported Devices (R9.8.0-rc)

## Verified

- **Android emulator** (API 34, x86_64, two emulated cameras, SwiftShader GPU):
  full customer path verified — launch → camera → capture → develop → darkroom
  → export → restart → reconcile. This is an emulator, not a physical device.

## Minimum requirements

- Android 11 (API 30) or newer; arm64-v8a.
- A camera exposing CameraX/Camera2. Film-simulation rendering works on any
  device with the FAST ColorMatrix fallback.

## Device-pending hardware (DEVICE_PENDING)

The following have **not** been validated on physical hardware and are NOT
claimed as supported:

- X200 Pro, MIAD01 (owner's named acceptance targets).
- Camera2 RAW/DNG capture and true manual ISO / shutter / focus on real sensors.
- OEM Extensions capability detection on vendor ROMs.
- High-memory ART-OOM behavior under sustained 72-frame / multi-page workloads.
- Vulkan compute performance (UNMEASURED — no percentage claims are made).

If your device reports `manualSensor=true` in the app's diagnostics, manual
controls are likely available; the app never labels an unverified capability as
"supported".
