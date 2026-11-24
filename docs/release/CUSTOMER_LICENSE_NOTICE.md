# SpektraShot — Customer License Notice

> **Status:** COMMITTED (V20-05, 0cd2f8b); identity fields refreshed at V20-10 packaging. This notice accompanies every
> distributed copy of the SpektraShot APK. It explains what you receive, what
> the licenses require, and what is **not** granted. It is a plain-language
> summary; the authoritative terms are the full license texts (root `LICENSE`,
> `THIRD_PARTY_NOTICES.md`) and `SBOM.cdx.json`.

---

## 1. What you receive

SpektraShot is a local-first digital film camera application. The APK you
received incorporates third-party code and data. In particular it includes the
SpektraLab spectral rendering engine (GPL-3.0-or-later), libjpeg-turbo, Volk,
embedded fonts, and a catalogue of spectral film/paper profiles.

**The compiled application is distributed under the GNU General Public License,
version 3 or later (GPL-3.0-or-later).** The full text is in the root `LICENSE`
file and accompanies the Corresponding Source Package.

---

## 2. Your GPL rights (GPL-3.0-or-later)

You are free to:

- **Use** the software for any purpose, including commercial use.
- **Study and modify** the source code.
- **Redistribute** verbatim copies of the source and binaries.
- **Redistribute modified versions**, provided you:
  - mark the changes,
  - convey the whole modified work under GPL-3.0-or-later, and
  - provide the Corresponding Source to recipients (GPL-3.0 §5–6).

There is **no warranty** (GPL-3.0 §11, §15). See `LICENSE` for the full terms.

---

## 3. Your right to the source (Corresponding Source)

You are entitled to the **Corresponding Source** for every GPL-covered
component in the APK, in the preferred form for modification, plus the build
scripts and instructions. That source package is delivered to you alongside
this notice (the "Corresponding Source Package").

The private GitHub repository `juhjuhx/spektrashot-android` is **not** the
Corresponding Source and is not a substitute for it. If you did not receive a
source package, contact the distributor to obtain it — receiving the APK alone
is not the complete GPL-3.0 conveyance. In `docs/release/SOURCE_PROVENANCE.md`
you will find the mapping of each upstream project to the source and commit it
came from.

---

## 4. Separate CC BY-SA 4.0 attribution (spectral data)

The film and paper spectral profiles are third-party data by **Andrea Volpato**
and the **spektrafilm** project (https://github.com/andreavolpato/spektrafilm),
licensed under **Creative Commons Attribution-ShareAlike 4.0 International
(CC BY-SA 4.0)**. They are licensed separately from the GPL code and are **not**
relicensed to GPL by being bundled.

If you redistribute or build upon those profiles you must:

- give appropriate credit to **Andrea Volpato / spektrafilm**,
- provide a link to https://github.com/andreavolpato/spektrafilm,
- indicate if changes were made,
- license your contributions to the profiles under **CC BY-SA 4.0**.

The per-profile license notices are retained inside the profile JSON files and
in `THIRD_PARTY_NOTICES.md` §3 and §11.

---

## 5. Other notices

- **libjpeg-turbo**: IJG / Modified BSD / zlib license.
- **Volk**: MIT license (© 2018-2026 Arseny Kapoulkine).
- **stb**: MIT or public domain (dual).
- **Liberation Sans fonts**: SIL Open Font License 1.1.
- **DejaVu Sans Mono**: Bitstream Vera / DejaVu permissive license.
- **Apache-2.0 components** (AndroidX, Kotlin coroutines, Coil, CameraX, Room,
  WorkManager, and other app scaffolding): Apache License 2.0.

All notices, licenses, and the full component inventory are in
`THIRD_PARTY_NOTICES.md` and `SBOM.cdx.json`. Font, permissive-library and
Apache license texts accompany the Corresponding Source Package.

---

## 6. What is NOT granted

- **No closed-source exclusivity over GPL derivatives.** Paying for
  SpektraShot does not give you, and the distributor does not grant, any
  exclusive or closed-source right over the GPL-3.0-or-later components or over
  any derivative work of them. Those rights are governed solely by GPL-3.0.
  Any paid tier is for convenience, support, or branding only; it cannot remove
  your GPL rights or obligations.
- **No relicensing of CC BY-SA data.** The spektrafilm profiles cannot be
  sublicensed into a proprietary or exclusive license; they remain CC BY-SA 4.0.
- **No trademark rights.** Names such as Kodak, Fujifilm, Ilford, CineStill
  and similar are trademarks of their respective owners and are used only to
  describe which film stock a profile models. No endorsement is implied.
- **No permission to remove notices.** You may not strip license notices,
  attribution, or the Corresponding Source obligation from copies you convey.
- **No warranty or support commitment** beyond any separate written agreement.

---

## 7. Privacy / local-first

SpektraShot is local-first: it does not request `INTERNET` permission and does
not perform analytics, cloud sync, or remote rendering. Your photos remain on
your device. This section describes product behavior, not a license term.

---

## 8. Questions

For a missing source package or a license question, contact the distributor of
the APK you received. Keep this notice with the software.
