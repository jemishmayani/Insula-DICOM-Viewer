<p align="center">
  <img src="docs/assets/insula-logo-256.png" width="128" alt="Insula DICOM Viewer logo: three stacked image slices showing an axial brain">
</p>

<h1 align="center">Insula DICOM Viewer</h1>

<p align="center">Free, open-source DICOM viewer for Android, Windows, macOS, and Linux. Your images stay on your device.</p>

<p align="center">

[![Build and test](https://github.com/jemishmayani/Insula-DICOM-Viewer/actions/workflows/ci.yml/badge.svg)](https://github.com/jemishmayani/Insula-DICOM-Viewer/actions/workflows/ci.yml) [![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE) ![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B-3ddc84.svg) ![Targets Android 16](https://img.shields.io/badge/targets-Android%2016%20(API%2036)-3ddc84.svg) ![Windows, macOS, Linux](https://img.shields.io/badge/desktop-Windows%20%7C%20macOS%20%7C%20Linux-2196f3.svg)

</p>


A fast, private DICOM viewer for Android phones and tablets and for Windows, macOS, and Linux computers: open studies from files, patient CDs, and hospital PACS; read them with measurement tools; reconstruct them in MPR and 3D; and share anonymized copies.

> **Not a medical device.** Insula is for reference, teaching, and patient use. It is not cleared for primary diagnosis. See [Intended use and limitations](docs/INTENDED_USE.md).

- Android 7.0 (API 24) and newer; Windows 10 and 11, macOS 12 and newer (Apple silicon and Intel), and 64-bit Linux
- The phone and computer apps share one core: the same decoders, measurements, MPR, 3D, and file formats. Study sets and settings files move between them
- No Gradle, no third-party libraries in the apps, no ads, no analytics
- Images stay in private app storage; nothing leaves the device unless you share it or connect to a server

## Brand assets

The logo (SVG, with and without its teal background) and the GitHub social preview are in [`docs/assets`](docs/assets).

## Documentation

| Document | For |
|---|---|
| [User guide](docs/USER_GUIDE.md) | Everyone: every screen and tool |
| [Intended use and limitations](docs/INTENDED_USE.md) | Clinicians, institutions, reviewers |
| [Privacy policy](docs/PRIVACY.md) | Users and app stores |
| [DICOM conformance statement](docs/DICOM_CONFORMANCE.md) | Hospital IT and PACS administrators |
| [Verification and validation](docs/VALIDATION.md) | Anyone assessing quality |
| [Architecture](docs/ARCHITECTURE.md) | Developers |
| [Google Play and Android compliance](docs/PLAY_COMPLIANCE.md) | Maintainer: API 36, edge-to-edge, predictive back, Android 17 readiness |
| [Releasing](docs/RELEASING.md) | Maintainer: builds, signing, Google Play checklist |
| [Changelog](CHANGELOG.md) · [Security](SECURITY.md) · [Third-party notices](THIRD_PARTY_NOTICES.md) | |

## Features

**Library**
- Import DICOM files, ZIP archives, whole folders (patient CDs, USB drives), direct download links, and studies from PACS
- Study cards with patient, age/sex, description, source institution, date, size, and modality
- Search (every word must match), date and modality filters, sort, albums (teaching files, follow-ups), and a transfer log with sizes, speeds, errors, filters, and Retry
- Classic PACS (C-FIND, C-GET, C-MOVE, C-STORE, and a receiver) as well as DICOMweb; export to CD or USB with a DICOMDIR
- Send studies and series to a PACS (DICOMweb STOW-RS or C-STORE); readable structured reports, dose reports, and PDFs from patient CDs
- On a computer: fast imports (several files at a time, copied without loading them into memory); progress windows can be minimised, and the Transfers page lists what's running with Show and Cancel

**3D VRT**
- GPU volume rendering (OpenGL ES 3.0 on phones; OpenGL 3.3 on computers when the graphics card passes a one-time test, otherwise all processor cores) with automatic tissue separation for contrast CT: bone, vessels and chambers, calcium, soft tissue, lungs, skin. "Vessels only" shows vessels without bone
- Manual refinement: per-tissue colour, opacity, and range; pick, cut, clip, undo; presets; VRT, MIP, MinIP, Surface
- Sessions and captures saved into the study as DICOM; 36-view rotation series; STL export for 3D printing; quick slabs and an oblique cut; quality chosen for the phone, with a CPU mode for older phones

**Viewer**
- MPR in the viewer (the original beside its other two planes, A/C/S plane buttons per viewport) and Advanced MPR (oblique, slabs, curved)
- Layout panel with image tiles, viewport grids, study grids, presets, and saved default layouts per study type; automatic prior comparison
- PET/CT fusion, DSA magic mask and side-by-side, DICOM video (computers with ffmpeg), 3D keyframe videos
- Mixed series split into stacks (localizers, orientations, echoes, b-values); PET SUV; time–intensity curves; display filters
- Spine and rib labels (Beta, CT), triangulation, free rotation, scale bar, clean view, DICOM overlays, manual and ultrasound calibration, your own window presets
- Smart tools by study type: recognizes spine, CVJ, brain, cardiac CTA, CTA, CTPA, trauma, neck, chest, and abdomen studies and offers suited window presets, MPR planes, MIP/MinIP slabs, 3D, and measurement shortcuts (ADI, BDI, Chamberlain, McGregor, canal diameter, Cobb, midline shift, hematoma ABC/2) with reference values for guidance
- Window presets strip with the brightness tool; Study quality report (spacing, gaps, resolution, compression, dose settings, measured noise)
- Smooth scrolling (background decoding, direction-aware prefetch; never skips a slice in cine), flick to glide, a scrub bar, and long-press presets
- One-tap quick bar; side-by-side comparison with prior studies and linked scrolling across studies
- Remembered window settings per series; a synthetic demo study and welcome screen for first use
- Window/level with CT presets, zoom, pan, rotate, flip, invert
- One to four viewports with linked scrolling and cross-reference lines (on a computer, up to 4 × 4)
- On a computer: tools grouped in a PACS-style toolbar with a menu on each group; series cards you can drag onto any viewport; drag viewport headers to swap; triangulation (click a point, every series of the scan jumps to it); magnifier, actual-pixel zoom, 1 cm grid; scout lines for the current, first, and last slices
- Cine loop from 1 to 60 fps
- Orientation markers and a clear WL/WW and SE/IM overlay
- Teacher mode that hides patient identity on screen and in exports

**Measurement and annotation**
- Length, angle, Cobb angle, ellipse and rectangle ROI (area, mean, SD, min, max; HU for CT), pixel value, labelled arrows
- On a computer also: circle and freehand ROI, curve length, ratio of two lengths and cardiothoracic ratio (CTR), and text labels (the phone app shows them too)
- Select, reshape, move, duplicate, delete, and undo
- Measurements and key images are saved per image and travel with study sets

**MPR and 3D**
- Three planes with axial on top by default; link or unlink plane rotation; reset to axial, coronal, and sagittal
- 3D VRT (Beta): heart isolation for cardiac CTA, automatic table and mattress removal, lungs kept in small fields of view
- True axial, coronal, and sagittal planes for any acquisition direction, including gantry tilt
- Oblique and double-oblique planes by rotating the crosshair
- Thin, MIP, MinIP, and average slabs (2–80 mm)
- Curved MPR along a drawn path
- 3D MIP and shaded volume rendering (bone, soft tissue, vessels)
- Save reformatted planes as a new DICOM series

**PACS (DICOMweb)**
- One profile per institution: username/password, access token, or no sign-in
- Search one server or all at once, with date shortcuts
- Fast downloads: whole series per request, three series in parallel, connection reuse
- Automatic discovery of the DICOMweb path and clear error explanations
- Passwords and tokens encrypted with the Android Keystore

**Sharing, privacy, and backup**
- Share images (PNG/JPEG), key images as PDF, and anonymized ZIPs
- Export and import settings (PACS passwords optional, passphrase-protected) and study sets
- App lock with device PIN or biometrics, screenshot blocking
- About page with Check for updates (only when you tap it), licences, and links

## Supported formats

| Encoding | Status |
|---|---|
| Uncompressed (implicit/explicit VR, little/big endian) | ✅ |
| Deflated explicit VR | ✅ |
| RLE Lossless | ✅ |
| JPEG Baseline (8-bit) | ✅ platform decoder, with Insula's own as fallback |
| JPEG Extended (12-bit) | ✅ Insula's own decoder |
| JPEG Lossless (process 14, SV1) | ✅ |
| JPEG 2000 lossless and lossy | ✅ via JJ2000 |
| JPEG-LS lossless and near-lossless | ✅ Insula's own decoder |
| HTJ2K (High-Throughput JPEG 2000) lossless and lossy | ✅ JJ2000 with a block decoder ported from OpenJPH |
| MPEG-2, H.264, HEVC video | ✅ phone: built-in decoder; computer: with ffmpeg installed |

Grayscale (8–32 bit, signed and unsigned), RGB, YBR (full, 4:2:2, ICT, RCT), palette color, multi-frame, and enhanced multi-frame CT/MR are supported.

Angiography (XA) and fluoroscopy (RF) runs can be shown as **DSA**: live logarithmic subtraction with the mask from the file (Mask Subtraction Sequence) or any frame you choose, averaged masks, automatic and manual pixel shift, and landmarking. Runs play at their recorded speed, including variable frame rates (Frame Time Vector).

## Install

All downloads are on [Releases](../../releases/latest). Updates install over the old version and keep your studies and settings.

**Android:** download the `.apk`, open it on your phone, and allow installing from that source when asked. Later, use **Settings › About Insula › Check for updates**.

**Windows 10 and 11:** download `…-windows-x64.msi` and open it. It installs for your user account only, so no administrator rights are needed, and adds Start menu and desktop shortcuts. The installer isn't code-signed yet, so Windows SmartScreen may say it protected your PC: choose **More info › Run anyway**. Prefer not to install? Use the `…-portable.zip`: unzip it and run `Insula DICOM Viewer.exe`.

**macOS 12 and newer:** download `…-macos-arm64.dmg` for Apple silicon (M1 and later) or `…-macos-x64.dmg` for Intel Macs, open it, and drag Insula to Applications. The app isn't notarized by Apple yet, so macOS blocks it the first time. On macOS 15 (Sequoia) and newer, try to open it once, then go to **System Settings › Privacy & Security**, scroll down, click **Open Anyway** beside Insula, and confirm with your password. On macOS 12 to 14 you can instead right-click (or Control-click) it, choose **Open**, then **Open** again.

**Linux (64-bit):** on Debian, Ubuntu, and Mint, `sudo apt install ./InsulaDICOMViewer-…-linux-x64.deb`; it appears in the applications menu under Graphics and opens `.dcm` files. On any distribution, the `…-linux-x64.AppImage` is a single file that runs without installing: make it executable (`chmod +x InsulaDICOMViewer-*.AppImage`, or Properties › Allow executing as program) and open it. The `…-portable.tar.gz` is the same app unpacked; run `Insula DICOM Viewer/bin/Insula DICOM Viewer`.

The computer installers include their own Java runtime. If you already have Java 17 or newer, the plain `InsulaDICOMViewer-<version>.jar` runs anywhere with `java -jar`.

On a computer: drop files, folders, or ZIPs onto the window to import them; the mouse wheel scrolls, right-drag sets the window, and **Help › Keyboard and mouse** lists every shortcut. Data lives in your user account (`%APPDATA%\Insula`, `~/Library/Application Support/Insula`, or `~/.local/share/insula`); use your computer's disk encryption to protect it.

## Build from source

### Android

The build uses Ubuntu's packaged Android tools instead of Gradle (tested on Ubuntu 24.04):

```bash
sudo apt install openjdk-21-jdk-headless android-sdk-platform-23 aapt dalvik-exchange apksigner zipalign
./build.sh
# -> out/InsulaDICOMViewer-v<version>.apk
```

### Signing

Without configuration, `build.sh` creates a local debug key (`debug.jks`) on first run and reuses it. To sign with your own key:

```bash
export INSULA_KEYSTORE=/path/to/release.jks
export INSULA_KEYSTORE_PASS='your-password'
export INSULA_KEY_ALIAS=insula
./build.sh
```

Android installs an update over an existing install only when both APKs are signed with the same key. Keep your key safe and **never commit it**; `.gitignore` excludes `*.jks` and `*.keystore`.

### Windows, macOS, and Linux

Needs a JDK 17 or newer and nothing else; no libraries are downloaded. With JDK 22 or newer (25 recommended) the GPU renderer for 3D is included too:

```bash
./desktop/build.sh            # -> desktop/out/InsulaDICOMViewer-<version>.jar
java -jar desktop/out/InsulaDICOMViewer-*.jar
./desktop/package.sh          # installer for the system you're on (.msi, .dmg, or .deb), with a bundled runtime
```

On Windows, run the scripts from Git Bash; `package.sh` also needs the [WiX Toolset 3](https://wixtoolset.org/). GitHub Actions builds the installers for all three systems on every push.

## Tests

The test suite runs the app's real classes on a desktop JVM, with no emulator needed:

```bash
pip install -r tests/requirements.txt
tests/run_tests.sh
```

It checks:
- **Decoders:** every decodable pydicom test file (including JPEG Lossless and JPEG 2000) against pydicom and OpenJPEG, pixel for pixel.
- **MPR:** geometry on synthetic phantoms, including sagittal and tilted acquisitions, oblique planes, slabs, curved paths, and 3D.
- **Saved series:** reformats written as DICOM, read back by pydicom.
- **Backup:** passphrase encryption, annotation storage, and study-set import/export.
- **PACS:** mock servers for multiple institutions, HTTP 406 recovery, and download speed.
- **Import:** about 2,000 files imported by eight threads at once, with duplicates and a non-DICOM file; every image arrives once and byte-identical, and the start-up scan finds the same library.

The desktop app has its own smoke test, which starts it on a virtual screen and drives the library, viewer, measurements, comparison, layouts, drag and drop, triangulation, MPR, 3D, DSA, background tasks, and dialogs, failing on any error. It then scrolls and plays a stack whose images are slow to read, and checks that every slice number belongs to its image and that playing leaves none out:

```bash
./desktop/tests/smoke.sh      # Linux needs xvfb
```

See [tests/README.md](tests/README.md). GitHub Actions runs the build and tests on every push.

## Project layout

```
core/src/com/insula/dicomviewer/   shared by the Android and desktop apps (no Android code)
  Dicom.java                 DICOM Part 10 parser and tag dictionary
  PixelDecoder.java          uncompressed, RLE, JPEG Lossless, JPEG, palette, YBR
  J2k.java                   JPEG 2000 via JJ2000
  Library.java               import, storage, study/series model, frame cache
  Measure.java, Ann.java     measurement maths and annotations
  Volume.java, Vol3D.java    MPR engine, slabs, ray casting; 3D volume
  Seg.java, CpuVrt.java      tissue separation; 3D rendering on the processor
  StudyType.java, Windows.java, StudyQuality.java   Smart tools, presets, quality checks
  DicomWeb.java, Downloader.java   PACS: QIDO-RS search, WADO-RS retrieval
  DicomWriter.java, Anonymizer.java, Backup.java   derived series, de-identified export, study sets
  Store.java, AnnStore.java  albums, transfers, PACS profiles, saved measurements
  Platform.java              what each app provides: settings storage, JPEG decoding, encryption, images
core/src/ucar/jpeg/...       JJ2000 JPEG 2000 decoder (third-party, see below)
src/com/insula/dicomviewer/  Android app: activities, views, GPU 3D, Keystore encryption
AndroidManifest.xml, res/, build.sh   Android manifest, resources, Gradle-free build
desktop/                     Windows, macOS, and Linux app (Java Swing)
  src/                       library, viewer, MPR, 3D, PACS, settings, guide (Desk*.java)
  lib-src/org/json/          JSON-java (public domain)
  build.sh, package.sh       runnable JAR; installers with jpackage
  packaging/                 app icons; tests/: smoke test
tests/                       test suite (runs the shared core on a desktop JVM) and mock PACS servers
docs/                        user, regulatory, technical, and release documentation (GitHub Pages)
LICENSE, NOTICE              GNU GPL v3, copyright, and the JJ2000 additional permission
licenses/                    third-party licence texts
```

## Privacy and security

- Studies are stored in app-private storage, which Android encrypts on modern devices; on computers, in your user account's application data folder (use BitLocker, FileVault, or LUKS). There is no cloud sync, analytics, or tracking.
- PACS passwords and tokens are encrypted: on Android with a hardware-backed Keystore key, on computers with AES-GCM and a random key stored only in your user account's app folder (readable only by you).
- Exported settings files include passwords only if you choose to, protected by a passphrase (PBKDF2 and AES-GCM).
- Anonymized exports follow the DICOM PS3.15 Basic Profile: identifiers and private tags removed, new UIDs, dates moved back by a random offset. They do not remove text burned into the pixels, apart from the area outside the scan on uncompressed ultrasound images.

Full details: [Privacy policy](docs/PRIVACY.md). Please report security issues privately; see [SECURITY.md](SECURITY.md). **Never attach real patient images to issues.**

## Third-party code

JPEG 2000 decoding uses **JJ2000** (from [Unidata/jj2000](https://github.com/Unidata/jj2000)), included in `core/src/ucar/jpeg/` without the display and command-line classes. Its copyright notice is in [licenses/JJ2000-COPYRIGHT.txt](licenses/JJ2000-COPYRIGHT.txt) and in the app's About screen. The desktop app also includes **JSON-java** (public domain), and its installers bundle an **OpenJDK** runtime (GPL v2 with the Classpath Exception). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Releases

Signed APKs and the Windows, macOS, and Linux installers are published on the [Releases](../../releases) page. Maintainers: see [docs/RELEASING.md](docs/RELEASING.md) for signing, tagging, and the Google Play checklist.

## License

Copyright (C) 2026 Dr. Jemish Mayani.

Insula is free software: you can redistribute it and/or modify it under the terms of the [GNU General Public License](LICENSE) as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. It is distributed **without any warranty**.

Under GPL section 7, you are additionally permitted to combine Insula with the bundled JJ2000 JPEG 2000 decoder, which has its own licence. See [NOTICE](NOTICE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Contributing

Insula is maintained by one person and isn't accepting pull requests yet. Bug reports and feature ideas are welcome as [issues](../../issues). Never attach real patient images.
