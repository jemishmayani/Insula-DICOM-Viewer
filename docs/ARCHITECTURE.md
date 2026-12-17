# Architecture

*Insula DICOM Viewer 1.22.2*

Insula is written in plain Java with no Gradle and no third-party UI libraries. Its only bundled dependency is the JJ2000 JPEG 2000 decoder, extended with an HTJ2K block decoder ported from OpenJPH (the desktop app adds JSON-java). All UI is built in code.

It has two apps on one core:

| Folder | What | Built by |
|---|---|---|
| `core/src` | Imaging, data, PACS, measurements, MPR and 3D engines; no Android or Swing code | both builds |
| `src` | Android app: activities, views, GPU 3D (OpenGL ES), Keystore | `build.sh` (APK) |
| `desktop/src` | Windows, macOS, and Linux app: Java Swing windows, CPU 3D | `desktop/build.sh` (JAR), `desktop/package.sh` (installers) |

The core reaches the platform only through `Platform` (settings storage as a `KV`, baseline JPEG decoding, encryption of PACS secrets, and making thumbnail images). `AndroidPlatform` implements it with SharedPreferences, BitmapFactory, the Keystore, and Bitmaps; `DeskPlatform` with JSON files, ImageIO, AES-GCM with a per-user key file, and BufferedImages; the tests use `TestPlatform`. Both apps use the same file formats, so study sets, settings files, and 3D sessions move between phone and computer.

### Desktop app

| Class | Role |
|---|---|
| `DeskMain` | Entry point; opens files passed by the system (double-click, Open with) |
| `DeskLibrary` | Main window: studies, albums, transfers, import (files, folders, ZIPs, links, drag and drop) |
| `DeskViewer`, `DeskView` | Study window and one viewport (port of ViewerActivity and DicomView), mouse and keyboard |
| `DeskMpr`, `DeskVrt` | MPR and 3D VRT windows (ports of MprActivity and VrtActivity; 3D drawn by `CpuVrt` on all cores) |
| `DeskPacs`, `DeskSettings`, `DeskGuide`, `DeskAbout` | PACS client, settings, guide and shortcuts, About |
| `DeskActions`, `DeskPdf` | Import, export, tags, study quality; a minimal PDF writer for key images |
| `DeskUi`, `DeskIcons` | Dark theme and components; the app's icons, generated from `Icons.java` by `desktop/tools/gen_icons.py` |

Desktop data lives in `%APPDATA%\Insula`, `~/Library/Application Support/Insula`, or `$XDG_DATA_HOME/insula` (override with `-Dinsula.data`), with the same `library/` layout as on Android and the preferences as JSON files.

## Layers

```
 UI ─────────────────────────────────────────────────────────────────────────
   MainActivity        home: studies, albums, transfers, import
   ViewerActivity      viewports, thumbnails, tools menu, cine, sync, export
   MprActivity         MPR / curved MPR / 3D views, save reformats
   PacsActivity        profiles, search, path discovery
   SettingsActivity    settings;  GuideActivity  in-app guide
   DicomView           one viewport: rendering, gestures, overlays, measurements
   MeasureBar          tool rail and selection bar;  Ui, Icons  components, icons
   SwipePager          home-screen pages (Studies, Albums, Transfers) that follow a swipe
   StudyType, Windows  study-type recognition, quick-tool profiles, window presets
   StudyQuality, SmartUi   series quality report; hematoma and quality dialogs
 Imaging ────────────────────────────────────────────────────────────────────
   Dicom               PS3.10 parser (VRs, sequences, fragments), dictionary
   PixelDecoder        uncompressed, RLE, JPEG Lossless, JPEG (Android), palette, YBR
   J2k  →  ucar.jpeg.jj2000.*    JPEG 2000 and HTJ2K frames (HT code-blocks: entropy.decoder.HtBlock, ported from OpenJPH)
   RawImage            decoded frame + calibration; windowing to ARGB
   GrayLut             Modality LUT, VOI LUT, sigmoid and Presentation LUT curves
   Volume              patient-space volume: resampling, slabs, curved, ray casting
   Seg                 3D tissue separation, table removal, heart isolation, manual edits
   DicomWriter         Explicit VR LE writer for derived series
 Data ───────────────────────────────────────────────────────────────────────
   Library             import, study/series model, slice ordering, frame cache
   AnnStore            measurements, annotations, key images (by SOP UID + frame)
   Store               albums, transfers, PACS profiles, study sources
   Vault               Android Keystore AES-GCM for PACS secrets
   Backup              settings files, study sets;  Anonymizer  de-identification
   Downloader          WADO-RS retrieval;  ShareProvider  file sharing
   OAuth               hospital sign-in: OIDC discovery, PKCE, loopback/app redirect, token renewal
   Tls                 hospital CA and client certificates, DICOM over TLS, server name check
```

## Key design decisions

- **Plain Java, no Gradle.** The app builds with Ubuntu's packaged tools (`aapt`, `javac`, `dalvik-exchange`, `apksigner`). This keeps the build small and reproducible, but limits the compile API to Android 6 (API 23). Moving to API 36 for Google Play requires Google's SDK; see [RELEASING.md](RELEASING.md).
- **Patient-space geometry.** Slices are ordered along the image-plane normal. MPR builds a voxel-to-patient affine from Image Position and Orientation, so any acquisition direction and gantry tilt reconstructs correctly.
- **Stable identifiers.** Annotations and key images are keyed by `SOPInstanceUID#frame`, so they survive re-import and study-set transfer. Anonymization gives new UIDs and moves the keys of an anonymized study set to match.
- **Local-first privacy.** Everything lives in app-private storage with cloud backup disabled. Network access happens only for PACS profiles and user-supplied links.
- **Daemon background threads.** All executors use daemon threads (`Library.daemon`) so background work never keeps a process alive.

## Storage layout (app-private)

| Path | Contents |
|---|---|
| `files/library/*.dcm` | Imported DICOM instances, one file per SOP Instance UID |
| `files/annotations.json` | Measurements, annotations, and key images |
| `shared_prefs/insula.xml` | Preferences |
| `shared_prefs/insula_store.xml` | Albums, transfers, PACS profiles (secrets encrypted), study sources |
| `cache/exports/` | Files being shared or saved, served by `ShareProvider` |

## Threading

The UI thread renders frames synchronously from an LRU frame cache holding about a quarter of the heap. A background executor prefetches ±4 neighboring slices and another generates thumbnails. Volume resampling and 3D ray casting are split across CPU cores. PACS downloads use 3 series workers, or 4 instance workers on fallback, plus a progress thread.

## Testing

`tests/` runs the shared core on a desktop JVM against reference implementations and mock servers. Android-only APIs (BitmapFactory, UI) aren't exercised there. `desktop/tests/smoke.sh` starts the desktop app on a virtual screen and drives its windows. See [VALIDATION.md](VALIDATION.md).
