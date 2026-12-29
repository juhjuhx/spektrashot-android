# SpektraShot — Spectral Aperture

Original vector mark for SpektraShot, designed to look like an optical instrument rather than a generic camera sticker. The six-blade aperture represents capture; the three discontinuous amber, coral and jade wavelength segments represent film response. Graphite `#151B20` and warm ivory `#E8DFCA` are the primary palette.

- `spektrashot-icon.svg`: standalone brand mark; rounded square crop of the common 108-unit artwork.
- Android: `app/src/main/res/drawable/ic_launcher_foreground.xml` / background / monochrome; existing `mipmap/ic_launcher.xml` and round variant keep their resource IDs. API 33+ uses the themed monochrome variant. All essential marks are within radius 30 of (54,54) on a 108×108 viewport, inside the 66-unit adaptive safe zone. No background mask is baked into the Android layers.
- App identifier, signing, data storage, camera and rendering code are unchanged. No added third-party icon pack, font or artwork. New mark is original, under the repository's app-source terms.
- Source artwork uses basic editable paths; no raster icon dependency. For verification, test regular and round launcher masks and Android themed icons at small sizes. The hosted CI must compile resources; an actual phone home-screen check remains a separate acceptance step.
