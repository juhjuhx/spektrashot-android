# Rendering Pipeline

## Pipeline Stages
1. Decode input image (JPEG/DNG)
2. Input colour conversion
3. Profile load/prepare
4. Solve (spectral solve)
5. Vulkan init
6. Shader/pipeline creation
7. Buffer allocation
8. Upload
9. Film exposure
10. Development/couplers
11. Grain/Halation
12. Print
13. Scan
14. Readback
15. JPEG encode
16. MediaStore publish

## Quality Tiers
- FAST: ColorMatrix/LUT approximation
- SPECTRAL_PREVIEW: Vulkan spectral render at preview resolution
- SPECTRAL_FULL: Vulkan spectral render at full source resolution

## Cancellation
Each render carries a generation ID. Sliding or switching invalidates older renders so stale results never overwrite newer ones.
