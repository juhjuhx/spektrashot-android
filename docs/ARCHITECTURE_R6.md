# SpektraShot R6 Architecture

## Overview
SpektraShot is a film-simulation camera app for Android built with Kotlin, Jetpack Compose, CameraX, C++20, NDK/CMake, and Vulkan Compute. It integrates the SpektraLab spectral film engine through JNI bindings to the SpektraLab C ABI.

## Layers

### Presentation Layer (Compose/Material 3)
- Camera preview via CameraX Viewfinder/PreviewView
- Capture UI (shutter, film chips, paper chips, flash, settings)
- Darkroom result screen (film/paper/detail tabs, original comparison, save)
- Diagnostics screen (native engine Vulkan probe, JSON export, render self-test)

### Application Layer (Kotlin)
- `SpektraShotViewModel` — UI state, presets, processing, errors
- `RenderCoordinator` — FAST / SPECTRAL_PREVIEW / SPECTRAL_FULL orchestration, debounce, cancellation
- `SpectralEngine` — native library lifecycle, Vulkan probe
- `SpectralSession` — per-render session management
- `CameraManager` — CameraX interop, capture, save, raw capability probe

### Native Layer (C++20 / Vulkan / JNI)
- `libspektrafilm_engine.so` — SpektraLab C ABI wrapper
- JNI bindings in `app/src/main/cpp/spektralab/jni/spektralab_jni.cpp`
- Vulkan compute pipeline for spectral stages (exposure, development, grain, halation, glare, print, scan)
- libjpeg-turbo for JPEG encode/decode

## Device Tiers
- Tier A: Vulkan-capable, compute limits sufficient for full spectral render
- Tier B: Vulkan-capable, limited to spectral preview resolution
- Tier C: No Vulkan, FAST-only fallback

## Quality Tiers
- FAST: OpenGL/ColorMatrix quick preview
- SPECTRAL_PREVIEW: low-resolution Vulkan spectral render
- SPECTRAL_FULL: full-resolution Vulkan spectral render

## Threading
- CameraX preview on main/CameraX coroutine scope
- Spectral render on background worker with generation ID cancellation
- Native Vulkan calls on dedicated render thread; no main-thread blocking
