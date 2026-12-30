# R6 Camera References — Dazz / FIMO / AGC public info + pinned open source

- Task: **D00** (R5-r4 packet, read-only research; docs only)
- Baseline: `main` @ `1f64c1fb4a58934359982eb1874119d94b5ea0bb` (vc55)
- Machine-readable twin: [`R6_CAMERA_REFERENCES.json`](R6_CAMERA_REFERENCES.json) — schema `spektrashot.r6-camera-references/v1`
- Status: **public listings + FIMO/AGC (via PR #88 static report) + 14 pinned open-source repositories recorded**. The clean-room study of the owner-supplied Dazz-family APK is delegated to the research assistant in **issue #90** (owner direction 2026-12-30) and is marked `PENDING_REPORT`. **R5 is not blocked by D00.**
- Scope note: R6 ideas are recorded for the later R6 queue (L01/L02/N01/E01/F01/P01/P02); they are **not** part of the R5 queue and nothing here changes R5 tasks.

## 1. Rights & evidence policy

| Class | Rule |
|---|---|
| Proprietary apps (Dazz, FIMO) | Store listings and static research reports are **product-level claims only**, never evidence of internal architecture. No proprietary code, assets, keys, weights, filters, LUTs, noise textures, fonts, film names or frames may be extracted, decrypted, copied or committed. |
| Open source (pinned) | Commit-pinned **pattern references only**. GPL-3.0 projects are never copied into the app; permissive projects need NOTICE/license text if code is ported. `Photo-All-Android` is CC BY-NC 4.0 (reference only, no reuse). |
| Owner-supplied APK | Private input; never committed or redistributed. Analysis (if any) is clean-room, summarized without proprietary data. Currently delegated to issue #90. |
| Experiments | Owner-controlled black-box protocol **BB-1** on owner-owned scenes/images only (Section 6). No private photos or third-party assets in the repo. |

Confidence vocabulary: **OBSERVED** (seen in a public listing / static report / pinned repository), **INFERRED** (logical conclusion, not verified), **UNKNOWN** (not established).

## 2. Evidence index (23 entries)

| ID | Subject | Version / pin | Source | License | Confidence | Feeds |
|---|---|---|---|---|---|---|
| REF-DAZZ-IOS-APPSTORE | Dazz Cam (iOS App Store) | 2.18.2 (2026-12-11), id 1422471180, bundle `dazz.camera.vintagecamera` | apps.apple.com listing via iTunes lookup API | Proprietary | OBSERVED | F01, P01, P02, L02 |
| REF-DAZZ-ANDROID-PLAY | Dazz Cam (Google Play) | version UNKNOWN in HTML; updated 2026-12-25; `com.dazz.cam.vintage.camera` | Play listing HTML | Proprietary | OBSERVED (listing) / INFERRED (same publisher as iOS) | F01 |
| REF-DAZZ-SAMPLE-OMO-ROLL | Owner-supplied `OMO Roll (Dazzil Cam).apk` — not verified as DAZZ PTE. LTD. official app | sha256 `61e64b23…a0a7d`, 51.0 MB | owner chat blob | owner-supplied, clean-room only | **UNKNOWN — PENDING issue #90** | F01, P01, P02, L02 |
| REF-FIMO-3143 | FIMO 3.14.3 (`com.fimo.camera`) | 3.14.3 (vc 32165); PR #88 head `6a9fba24…` | PR #88 static report | Proprietary | OBSERVED (via report) | L02 |
| REF-AGC-84 | AGC 8.4 community GCam pack + 老火鸡.zip | AGC.8.zip sha256 `0205d233…e83` | PR #88 static report | UNKNOWN (community) | OBSERVED (via report) | N01, U02, L02 |
| REF-OSS-PHOTONCAMERA | bjzhou/PhotonCamera | `5418dc99…` | GitHub tree | Apache-2.0 | OBSERVED | L01, L02, N01, U02, P02, E01 |
| REF-OSS-ARGENTROOM | zy839971925-zyy/Argentroom | `babaff86…` | GitHub tree | GPL-3.0 | OBSERVED | E01, L02 |
| REF-OSS-FILCAMERA | c52e/filcamera | `9a9f5aa4…` | GitHub tree | GPL-3.0 | OBSERVED | L02 |
| REF-OSS-RAWR | adityawarmanfw/rawr | `80e39487…` | GitHub tree | GPL-3.0 | OBSERVED | U02, N01, E01 |
| REF-OSS-KIRO | w3274344689-create/Kiro | `3917c093…` | GitHub tree | MIT | OBSERVED | L01, P02 |
| REF-OSS-EMULSION | mowerol/emulsion | `b823880c…` | GitHub tree | GPL-3.0 | OBSERVED | F01, N01 |
| REF-OSS-SPEKTRAFILM | andreavolpato/spektrafilm (ex agx-emulsion) | `3bb2c2d2…` | GitHub tree | GPL-3.0 | OBSERVED | F01 |
| REF-OSS-LUMEN-CAMERA | jeshiomurmu/lumen-camera | `aedb85a2…` | GitHub tree | Apache-2.0 | OBSERVED | U02 |
| REF-OSS-NEGS | noahhaasis/negs | `1eeef541…` | GitHub tree | GPL-3.0 | OBSERVED | P02 |
| REF-OSS-PHOTO-ALL | YZH2006517/Photo-All-Android | `25d227fe…` | GitHub tree | CC BY-NC 4.0 (API NOASSERTION) — reference only | OBSERVED | L01, L02 |
| REF-OSS-LIBULTRAHDR | google/libultrahdr | `e9d95e2d…` | GitHub tree | MIT + Apache-2.0 | OBSERVED | E01 |
| REF-OSS-VKDT | hanatos/vkdt | `8d0900f0…` | GitHub tree | BSD-2-Clause | OBSERVED | P01, P02 |
| REF-OSS-SPEKTRALAB | JamesQiu2005/SpektraLab | `ad097a7c…` | GitHub tree | GPL-3.0 | OBSERVED | F01 (license check) |
| REF-OSS-SPEKTRAFILM-ANDROID | thetechgeekko/Spektrafilm-android | `e70771cf…` | GitHub tree | GPL-3.0 | OBSERVED | F01 |
| REF-SPEC-CAMERA2-NOISEPROFILE | Camera2 `SENSOR_NOISE_PROFILE` / DNG NoiseProfile | Android API docs / DNG spec | public docs | public | OBSERVED | N01 |
| REF-SPEC-CAMERAX-VIEWPORT | CameraX ViewPort / ImageCapture crop | CameraX 1.6.2 | docs + resolved AARs (A01 oracle) | public | OBSERVED | A02 |
| REF-SPEC-ULTRAHDR | Android Ultra HDR (gain map) | Android 14+ | public docs | public | OBSERVED | E01 |
| SELF-STATE-1F64C1F | SpektraShot gaps at main vc55 | `1f64c1f` | PR #88 §5 + repo inspection | project | OBSERVED | U01, P01, F01 |

Full pinned SHAs, observations, adopt/avoid/test/dependency lists are in the JSON.

## 3. Comparison

### 3.1 Dazz (public listings only — product claims, not architecture)

- **iOS**: *Dazz Cam - Vintage Camera*, DAZZ PTE. LTD., 2.18.2 (2026-12-11), iOS 16.0+, released 2018-08-17, avg 4.75 from 121,313 ratings, free with IAP/Dazz Pro.
  Public formats: film 135 / 120 / toy / slide / half-frame / instant / 3D / disposable; digital compact / CCD; video 8mm / 16mm / VHS / DCR / movie / slide projector.
  Public features: save negative & reprocess (selected cameras), double exposure, timer, flash, import, colour temperature/tint, focal lengths, exposure compensation, ISO & shutter speed, stabilisation, grid, fisheye / starburst / colour flash / prism / ND lenses.
- **Android Play**: *Dazz Cam - Vintage Camera*, `com.dazz.cam.vintage.camera`, developer site `dazzcam.ltd`, link label "DAZZ CAM PTE. LTD.", About "DAZZ PTE. LTD.", updated 2026-12-25; description tracks the iOS feature set. Version string is **UNKNOWN** in the fetched HTML. Same-publisher status with iOS is **INFERRED** from the matching legal name only.
- **Owner-supplied sample**: file name "OMO Roll (Dazzil Cam).apk"; third-party descriptions call OMO Roll an Android film/CCD camera app; it is **not established** as an official DAZZ app. Clean-room study is with the research assistant (**issue #90**); no analysis duplicated here. Outcome to be folded into D00/F01/P01/P02/L02 when reported.
- **What SpektraShot takes from Dazz**: only a parity checklist — format breadth, double exposure, negative save/reprocess, per-lens accessories, pack preview assets, Pro-style gating — evaluated by black-box protocol BB-1 (Section 6), not by copying.

### 3.2 FIMO 3.14.3 (from PR #88 static report)

- Flutter app, Camera2 via `otaliastudios` CameraView, OrangeFilter SDK 4.5.
- Film packs are **self-contained bundles**: per-film metadata `data` (name / price / number / material / ISO / color / colorTpt / picture / vendor / place / year / desc / animatic / cover / scene), `preview/topPoster.webp`, `of/uiinfo.conf` declaring an effect chain (2:3 / 3:2), and an encrypted `<Film>.zip` holding LUT PNG, film-grain noise PNGs, `aberration.oflua`, `Vignette.oflua`, `TimeStamp`/`Frame` overlays. 8 film packs.
- **Preview/realtime assets are separate from final-render assets**; scene tags drive browse/filter.
- **Adopt as structure** (not assets): per-film pack manifest (metadata + effect + preview), declared effect-chain order `LUT → grain → aberration → vignette → frame/timestamp`, preview/final asset separation, scene tags. **Avoid**: decrypting or reusing any `.oflua`, LUT PNG, noise PNG, fonts, frames, film brand names or logos.

### 3.3 AGC 8.4 (from PR #88 static report)

- AGC.8.zip = 1 `.agc` XML (70 styles, 259 libpatcher params, 147 vary across styles), 6 noise-model `.c` files in DNG NoiseProfile S/O form per plane (R, Gr, Gb, B), 513 logs (15-frame RAW10 4000×3000, Merge Method 3), `Patch_0` live libpatcher. `老火鸡.zip` is an empty directory skeleton (2,938 B, 8 entries).
- **Adopt topology only**: declarative style/preset layer over semantic parameters; per-device/per-lens tuning groups; noise model S/O as the shape of `CaptureTuning` / `RawNoiseProfile` (R6 N01). **Avoid**: runtime memory patches, copied numeric values/profile coefficients/log content, device identifiers.

### 3.4 Pinned open source (pattern references, 14 repos)

| Repository @ pinned SHA | License | What SpektraShot takes | Guardrail | Lands in |
|---|---|---|---|---|
| PhotonCamera `5418dc99` | Apache-2.0 | CubeLutParser/LutConverter/BakedLutExporter/FilmSimulationLutGenerator; RawTuningConfiguration JSONC (common→lenses); RawLumaDenoiseCurve; RawZslFrameCache; RawColorGainmap; MotionPhotoWriter; tools/photon_denoise | No vendoring; NOTICE if ported; no gcam config import | L01, L02, N01, U02, P02, E01 |
| Argentroom `babaff86` | GPL-3.0 | 125 presets; Fast vs Exact; export formats JPEG(UHDR)/PNG8/16-bit PNG-TIFF/32F TIFF/scene-linear 32F; MediaStore pending + SHA-256; docs/FILM_LAB_VALIDATION.md | GPL reference only | E01, L02 |
| filcamera `9a9f5aa4` | GPL-3.0 | PreviewLutStore / lut3d_cache: preview LUT cache separate from final; CalibratedWhiteBalance | GPL reference only | L02 |
| rawr `80e39487` | GPL-3.0 | BurstLimits.h, FrozenBurst; DenoiseProfile.h (S/O); WhiteBalanceMath; DngGainMapOpcode; GainMapFitStage | GPL reference only | U02, N01, E01 |
| Kiro `3917c093` | MIT | tests/gpu_vulkan_lut_di.cpp GPU-vs-CPU LUT difference image; desktop_preview_host; raw_metadata_link | NOTICE if code reused | L01, P02 |
| emulsion `b823880c` | GPL-3.0 | docs/SPECTRAL_FILM.md two lattices A (light→exposure) and B (density→print/scan) + spatial structure | GPL reference only | F01, N01 |
| spektrafilm `3bb2c2d2` | GPL-3.0 | physical film model: halation, stochastic grain, pre-flashing, couplers | GPL reference only | F01 |
| lumen-camera `aedb85a2` | Apache-2.0 | HDR+ style burst merge reimplementation | No HDR+ claim; NOTICE if ported | U02 |
| negs `1eeef541` | GPL-3.0 | GPU renderer validated against 64-bit reference | GPL reference only | P02 |
| Photo-All-Android `25d227fe` | CC BY-NC 4.0 (API NOASSERTION) | UX checklist only: LUT import, LUT editor, preset QR, 16-bit edit, film database | No reuse (non-commercial) | L01, L02 |
| libultrahdr `e9d95e2d` | MIT + Apache-2.0 | Ultra HDR gain-map container encode/decode | No fake gain map from 8-bit JPEG; notices | E01 |
| vkdt `8d0900f0` | BSD-2-Clause | node-GPU pipeline architecture & perf practice | No vendoring | P01, P02 |
| SpektraLab `ad097a7c` | GPL-3.0 | integrated engine notice review | compliance only | F01 / Z01 / Z06 |
| Spektrafilm-android `e70771cf` | GPL-3.0 | upstream Android lineage attribution | no code copy | F01 |

### 3.5 SpektraShot gaps at main `1f64c1f` (vc55)

No `.cube` LUT import · export JPEG only, no true 16-bit format · no vignette / CA / creative display-LUT recipe layer · no RAW noise profile or multi-frame burst policy · no user preset import / film-pack manifest · partial film-stock metadata, no machine-readable upstream coverage matrix. → drives R6 tasks, not R5.

## 4. Adoption matrix (idea → evidence → task)

| # | Idea | Evidence | Lands in | Priority |
|---|---|---|---|---|
| 1 | Self-contained film pack (metadata + effect chain + preview assets), declared order LUT→grain→aberration→vignette→frame | REF-FIMO-3143 | L02, L01 | P1 |
| 2 | Preview/final asset separation; FAST pointwise preview cache keyed like the final LUT | REF-OSS-FILCAMERA, REF-FIMO-3143 | L02 | P1 |
| 3 | 3D `.cube` only (17/33/65), strict validation, red-fastest, trilinear CPU+GPU, DISPLAY_SRGB_V1, strength 0–1, SHA-256 store | REF-OSS-PHOTONCAMERA, REF-OSS-KIRO | L01, L02 | P1 |
| 4 | Format ladder, no fake 16-bit: JPEG q95 default, PNG8, PNG16/TIFF16 only from true float intermediate | REF-OSS-ARGENTROOM, REF-OSS-LIBULTRAHDR | E01 | P1 |
| 5 | Gain-map (Ultra HDR) container only with verified high-bit intermediate | REF-OSS-LIBULTRAHDR | E01 | P2 |
| 6 | Frozen, bounded burst policy: ±8 px alignment, reject saturation/motion/low overlap, mean static vs reference moving | REF-OSS-RAWR, REF-OSS-LUMEN-CAMERA | U02 | P2 |
| 7 | Per-device/per-lens CaptureTuning with S/O noise profile (UNKNOWN if unreported), NR OFF default | REF-AGC-84, REF-OSS-RAWR, REF-SPEC-CAMERA2-NOISEPROFILE | N01 | P2 |
| 8 | Physical film split: exposure lattice → density lattice → print/scan; grain & halation in density domain | REF-OSS-EMULSION, REF-OSS-SPEKTRAFILM | F01, N01 | P1 |
| 9 | Stage-timing trace tied to operationId/source digest/recipe + peak memory, 5 warmup + 20 samples, no target claim before measurement | REF-OSS-VKDT | P01, P02 | P1 |
| 10 | Single-pass render optimisation validated against a reference path | REF-OSS-NEGS | P02 | P2 |
| 11 | Product parity checklist only (formats, double exposure, negative save/reprocess, per-lens accessories) | REF-DAZZ-IOS-APPSTORE, REF-DAZZ-ANDROID-PLAY | F01, P01, L02 | P3 |
| 12 | Dazz-family sample clean-room findings | REF-DAZZ-SAMPLE-OMO-ROLL | F01, P01, P02, L02 | P3 — **PENDING_REPORT (#90)** |
| 13 | A02: capture full sensor, CropSpec single crop authority, no blind ViewPort on ImageCapture, GPU preview-only | REF-SPEC-CAMERAX-VIEWPORT | A02 (current R5) | P1 |

## 5. R5 / R6 boundary

- Only row 13 touches the current R5 packet (it confirms the A02 direction already written in `tasks/A02.md`).
- Rows 1–12 are R6 candidates: they must not be implemented inside R5 slices; they are recorded so R6 tasks (L01, L02, N01, E01, F01, P01, P02) start from one evidence base.

## 6. Black-box experiment protocol BB-1 — **NOT_RUN / DEVICE_PENDING**

- Status: **NOT_RUN** — no physical device attached to this session; results must not be claimed. Required devices: Vivo X200 Pro, Motorola MIAD01.
- Scenes: colour chart, grey card, skin close-up, backlight, low light, flash; plus one identical owner-owned image for import comparison.
- Method: match exposure, white balance and lens (focal length) between apps; record device / OS / app version; for each scene capture in-app preview, exported file, format / MIME / size / colour space, and interaction steps (roll, re-process, double exposure); latency via screen recording; memory only via public tools.
- Outputs: owner-owned only; **no private photos or third-party assets committed**.
- Dazz-family sample: **skipped by owner direction** — the clean-room study is with the research assistant (issue #90); any numeric target from it must be re-measured on our devices.

## 7. Pending inputs

| ID | Owner | Reachable after | Folded into |
|---|---|---|---|
| PENDING-DAZZ-SAMPLE | 科研助理 (issue #90, task D00-DAZZ) | issue #90 report | D00, F01, P01, P02, L02 |
