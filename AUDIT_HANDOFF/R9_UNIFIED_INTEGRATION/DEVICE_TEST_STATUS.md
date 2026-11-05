# DEVICE_TEST_STATUS — 2026-11-05T20:51:00+08:00

| Device / check | Status | Reason |
| --- | --- | --- |
| vivo X200 Pro | **DEVICE_PENDING / NOT_RUN** | No physical device attached to this Windows host; no HAL evidence for `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION`, Ultra HDR gain maps, OEM Extensions. |
| MOONDROP MIAD01 | **DEVICE_PENDING / NOT_RUN** | Same. |
| Emulator | **NOT_RUN** | No emulator session in this integration. |
| `FilmRollJourneyInstrumentedTest` | **RUN_PENDING** | `compileDebugAndroidTestKotlin` PASS locally; never executed on a device. |
| INT-01 durability under real process death | **DEVICE_PENDING** | 9 fault vectors are JVM-simulated (`copyFaultHook`); real `am kill` / power-loss not exercised. |
| INT-03 RGB curves on real 50MP export | **DEVICE_PENDING** | Pure-Kotlin fixed-vector + preview parity verified; no device-tonemapped large image. |

Per m08000 §11 and AGENTS.md §2.1: framework compilation must NOT be claimed as camera
functionality complete. All camera/RAW/tone capabilities remain unvalidated on real hardware.
Mainline continues to fail closed / downgrade honestly for unsupported capabilities.

Prepared (not executed): `docs/R9_3_ALPHA_ACCEPTANCE.md` §7 adb acceptance scripts.
