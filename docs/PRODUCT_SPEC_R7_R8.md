# SpektraShot R7/R8 Product Specification

## Overview
SpektraShot is a native Android spectral film camera app using CameraX + SpektraLab Vulkan engine.
Unlike LUT cameras, it performs real physical film emulation (exposure, development, grain, halation, print).

## Core Pipeline
CameraX → JPEG → FilmStock/Exposure → Spectral Development → Negative/Reversal → Paper/Print → Scan → SPECTRAL Preview/Full Export → JPEG+ICC+Metadata → MediaStore

## Film Stocks
Portra 400, Portra 160, Gold 200, Ektar 100, Fuji C200, Fuji Pro 400H, Ilford HP5+, Kodak Tri-X 400, Kodak T-Max 100, Ektachrome, Velvia

## Paper Stocks
Color Paper, B&W Paper, Motion Picture Print Stock, Direct Slide Scan

## Darkroom Controls
### Film: FilmStock, FilmExposure, Push/Pull, FilmFormat, Development, DIR Couplers
### Print: PaperStock, PrintExposure, M/Y Filtration, Preflash, ScanMode
### Detail: Grain, Halation, Glare, Advanced Film Effects
## R7 Functional Complete Criteria
User can: Open → Preview → Select Film → Capture → Darkroom → SPECTRAL → Adjust → Compare → Export JPEG → Save Recipe → Return to Camera
## R8 Features
Film Roll, Film Format/Edge, Advanced Effects, RAW/DNG, Camera Skins
