# Film Body · interaction and source ledger (#43)

## Research → observable contract

Source review, **not** app/device operation. No timings, gaze, error rates or hands-on counts recorded. No third-party implementation, profiles, LUTs, brand graphics, photos, audio, fonts, symbols or new dependencies imported.

| Pinned source / terms | Observation → independent Compose decision | Check |
|---|---|---|
| [JCA PreviewScreen.kt L71–176](https://github.com/google/jetpack-camera-app/blob/705b84dfb6508ca39fb6a0583e106602c552de91/feature/preview/src/main/java/com/google/jetpackcamera/feature/preview/PreviewScreen.kt#L71-L176) · root LICENSE Apache-2.0 | Distinct session effects and controllers. Bound the preview separately; framing isn't film simulation. | Compare center + corners, not color. |
| [FILCamera architecture](https://github.com/c52e/filcamera/blob/ef4448795e8fd5127b2c9ba8f2c427706a08da77/docs/ARCHITECTURE.md#L35-L42) · same revision `app/src/main/java/io/github/c52e/filcamera/{CameraScreens.kt:126,CameraCoordinator.kt:229}` · [notices](https://github.com/c52e/filcamera/blob/ef4448795e8fd5127b2c9ba8f2c427706a08da77/THIRD_PARTY_NOTICES.md) GPL-3.0-only original code; profiles/derived LUTs CC BY-SA 4.0; ICC/engine vary | Reserved shutter, device EV index, separate editing session → pinned controls, original and derived file distinct. | Open ISO, shoot; reopen original after reprint. |
| [GrapheneOS Camera ImageCapturer.kt](https://github.com/GrapheneOS/Camera/blob/f4802d603d179e1298707bd8003269a659c9fa4e/app/src/main/java/app/grapheneos/camera/capturer/ImageCapturer.kt#L70-L184) · adjacent ImageSaver.kt:211–229, CamConfig.kt:152–172 · MIT, root LICENSE | Save completion separate from shutter feedback; private by default. | Fail write → no new frame or successful export. |
| [M6 manual](https://leica-camera.com/sites/default/files/pm-14014-Leica-M6_Instructions_EN.pdf) pp.22,27–30,35 · reading only | Load, close, wind/release twice, wind to 1; meter then release. Borrow legibility, not a mechanical counter that can advance empty. Previous-roll reprint is not an in-camera task. | Advance from Room only; no compulsory winding gesture. |
| [HIG Materials](https://developer.apple.com/design/human-interface-guidelines/materials) and [Compose defaults](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) · guidance only | Graphite body, dark raised deck, amber stops and off-white release; no full-preview blur. Native Android back/permission, scalable labels, explicit buttons in addition to drag. | Daylight, 200% text, TalkBack, controls ≥48dp; check physical reach. |

## Two layouts, one contract

Compare the same device, fixed tripod scene, same 4:3 lens, exposure and roll. Rangefinder: always-visible EV and release under frame or on the right. Modular back: EV behind an adjustments tray. Prefer rangefinder: one fewer tray action before EV, fixed thumb target, same state owner, no second navigation stack. This is a design hypothesis, not a user test. For both record select roll → first durable negative, adjust exposure → shoot, previous roll → select → reprint. Count actual taps, misses and gaze breaks from consented recordings; record unavailable tasks as N/A. Do not distribute identifiable recordings.

The exploratory dual-deck source at `d352eb2` is not a runnable receipt: its nested layout needed the explicit outer constraints fixed in the rangefinder implementation. Only one deck is shipped. No hands-on comparison, gaze data, or usability winner is claimed. The finder fits an aspect-constrained rectangle outside the controls. Stock uses FIT_CENTER; explicit ratios use PreviewView's centered fill and its metering transform. This cannot prove stream/capture field-of-view equivalence, especially for mismatched sensors or inactive crops. No new image pipeline, processing queue, or speculative exposure/frame count.

## Distribution decisions (review before launch)

| Channel | Decision |
|---|---|
| Play paid download | Play checkout; charging is compatible with GPL, not exclusive ownership. Provide corresponding source for the exact binary, build inputs and redistribution rights. |
| Digital feature unlock | Play Billing by default. Verify territory, enrollment and current exceptions before considering alternatives. No external purchase shortcut. |
| Voluntary creator tip | Only consider P2P treatment if 100% goes to the creator with no badge, access, service or other benefit. Verify recipient and current rules first. |
| Tax-exempt donation | Separate category; verify foundation, tax status, recipient and jurisdiction. Not interchangeable with an individual tip. |

[GPL FAQ](https://www.gnu.org/licenses/gpl-faq.html#DoesTheGPLAllowMoney) · [Play Payments](https://support.google.com/googleplay/android-developer/answer/9858738?hl=en) · [FAQ](https://support.google.com/googleplay/android-developer/answer/10281818?hl=en). No payments, QR, online dependency, listing, or production signing in this change. Settings → About links out only by explicit user action.

## Device acceptance (not executed)

X200 Pro and MIAD01 separately: verify `apksigner verify --print-certs` and APK hash against the #43 receipt. Check package via `apkanalyzer manifest application-id`; only install the separate internal QA ID, never uninstall, clear data or replace another signer. Use `adb -s SERIAL install -r QA.apk` only after confirming identity. Record OS, display, lens ID, rotation, build SHA, timestamp and permissions locally. No personal photos.

1. Photograph a five-mark chart (four corners inset 5% + center). Capture before/after screen and image at stock, 4:3, 3:2, square and 16:9, portrait/landscape, split window, ISO open/closed and each lens. Record per-mark normalized x/y deltas and clipping; check focus tap coordinate. Don't infer sensor coverage from the border.
2. Deny/regrant camera; test unsupported lens/EV, JPEG pending vs RAW verdict. Load A, adjust EV by stop and drag, shoot rapidly, reopen latest and compare photo ID/frame/original hash. Browse B, return to A; only explicit load changes target. Rotate and restart. Test storage exhaustion safely in an isolated fixture.
3. Finish early and full. Double-enqueue; interrupt/restart process during work; verify one WorkManager chain, no skipped or overwritten frames. Check sparse pages, failure and retry. Open sheet page 2 → darkroom → back. Verify original hash before/after export, cancel/failure cannot report saved. Compare FAST, degraded and full separately.
4. Repeat same scene on baseline and candidate. Log steps, first usable shutter, dropped frames (Perfetto), memory (`dumpsys meminfo`), daylight contrast, one-hand reach, system haptics off, TalkBack focus order and 200% text. For E20 separately log first result, total duration, peak PSS, quality path, all source/output IDs and missing/duplicates without downsampling. Store evidence outside Git.
