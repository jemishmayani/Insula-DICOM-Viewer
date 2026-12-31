# Tests

`run_tests.sh` compiles the app with `../build.sh` if needed, then runs its real classes on a desktop JVM against reference implementations and mock servers. No emulator or device is needed.

```bash
pip install -r tests/requirements.txt
tests/run_tests.sh
```

The first run downloads pydicom's test data and the org.json sources, so it needs network access. Output goes to `tests/.work/`, which is ignored by git.

| Suite | What it checks |
|---|---|
| Smooth motion | Timing shared by the phone and desktop apps: movements start and end exactly on their values and take no time when the system asks for less motion; playing keeps the speed set over time and waits for a slow image instead of skipping it; a flick never passes more than one slice per screen refresh; 3D while turning shows every picture it finishes and ends on a full-quality one; quick MPR pictures keep the full picture's geometry. `desktop/tests/smoke.sh` also runs `DeskMotionTest`, which scrolls and plays images that take 60 ms each to read and compares the slice number with the image after every repaint. |
| Numbers, units, sides and names | `MeaningTest`: made-up files with known answers (`Phantoms`). Lengths, angles, Doppler traces, units, PET SUV, slabs, tilted stacks, fusion, pixel encodings, names in other scripts, lost downloads, and time curves must give the known value or say why not. |
| Decoders vs pydicom/OpenJPEG | Every decodable pydicom test file, pixel for pixel, plus HTJ2K files made with OpenJPH (`tests/data/htj2k`: signed 16-bit CT lossless, odd size with 32×32 blocks, tiles with RPCL, lossy, RGB). Lossless must match exactly; lossy JPEG 2000 and HTJ2K may differ by 2 levels. JPEG baseline goes through Java ImageIO (as in the desktop app) and may differ by 4 levels; on phones Android's BitmapFactory decodes it. |
| MPR geometry | Phantoms with known sizes: true planes from axial, sagittal, and gantry-tilted acquisitions; oblique planes; MIP/MinIP/average slabs; curved MPR; 3D MIP and volume rendering. PNG renders are written to `tests/.work/`. |
| DICOM writer | A saved oblique MIP reformat is re-read by the app and by pydicom, and its geometry tags locate the phantom correctly. |
| Backup | Passphrase encryption (a wrong passphrase is rejected); annotation store export, merge, dedupe, and delete; study-set ZIP import; anonymized copies keep their measurements (keys follow the new UIDs). |
| Anonymized export | DICOM PS3.15 Annex E check on files with names, IDs, dates, UIDs, private tags, overlays, and comments in Explicit and Implicit VR, big endian, and deflated: no identifier is left anywhere in the bytes; dummy name and ID; new UIDs that stay consistent within one export (study, series, references, even inside unknown Implicit VR sequences) and differ between exports; dates shifted with intervals kept; birth date removed; descriptions with a name removed; de-identification attributes recorded; pixels unchanged; ultrasound area outside the scan region blacked out; Insula 3D state block kept with its references remapped; ZIP export end to end. |
| Smooth viewing | Windowing output identical to the reference at 512² and 3000²; drag previews sample the full result; MPR drag previews keep size and spacing and are faster; 8 threads loading one slice share one decode; a fast scroll through 30 uncached slices decodes only the slice shown; background loading and direction-aware prefetch. |
| Demo and comparison | Demo prior and current studies (no duplicates when recreated); Compare finds the patient's other study and its matching series; linked scrolling lands on the same anatomy across studies despite a 6 mm shift; parallel MPR build puts the lesion and skull where they were drawn. |
| 3D VRT: tissue separation | A synthetic coronary CTA phantom with known truth: contrast detection, bone, vessels, lungs, soft tissue, fat, the aorta touching the spine, a thin coronary, and calcified plaque; picking, moving, hiding, cutting, undo; half-float HU upload; session JSON round trip; heart isolation (chambers, coronaries, myocardium kept; bone, lungs, chest wall hidden; undo); a small field of view with scanner padding cutting the lungs; CT table and mattress removal; a curved cradle on a foam pad and touching the skin, removed with the body and thin internal vessels kept. |
| 3D VRT: GPU shader | Runs `res/raw/vrt_frag.glsl` on Mesa (moderngl, EGL) and compares five scenes pixel by pixel with the Java renderer. Skips if no OpenGL context is available. |
| 3D VRT: sessions and captures | Sessions saved into a study as DICOM, listed, reopened exactly, opened at another quality level, kept by anonymization, deleted; captures reopened pixel-exact. |
| Study types and quality | 15 study descriptions recognized correctly; profiles contain the requested tools; MR studies get no CT windows or 3D skull; every preset and shortcut exists; point-to-line geometry; Study Quality on the demo (spacing, verdicts, noise estimate within 0.2 HU of the phantom). |
| Update checker | Version comparison (including v1.10 vs 1.9.9 and pre-release tags) and picking the APK from GitHub's release data, with a fallback to the releases page. |
| Safety limits and audit fixes | Oversized images, deflate bombs and deep sequences are refused without running out of memory; ultrasound panes with different scales give no scale; X-ray spacing at the detector is labelled; Japanese, Korean and Chinese character sets match pydicom; PET SUV with an injection time but no date; grouping without UIDs; settings files survive damage. |
| PACS: two institutions | Password and token sign-in against two mock servers; a wrong password gives a clear 401. |
| PACS: HTTP 406 | Finds DICOMweb behind a portal and at the dcm4chee path, falls back to plain JSON, retries without optional search parameters after a 400, and explains an unknown host. |
| PACS: download speed | 180 images at 120 ms latency, old one-by-one approach vs the new downloader. Also tests the per-image fallback and the streaming multipart parser with 1–9 byte reads. |
| DICOM over TLS | `make_tls_certs.sh` makes a throwaway CA and certificates; `mock_dimse.py` (pynetdicom) runs in TLS mode and requires a client certificate. Checks C-ECHO, C-FIND, C-GET, C-MOVE back over TLS and C-STORE through dicoms:// profiles; the messages for a missing client certificate or CA, a certificate from another CA, a server certificate for another name, and plain/TLS mix-ups; Insula's own TLS receiver; PEM and DER CA files, wrong .p12 passwords, and host name rules (wildcards, IP addresses). |
| Hospital sign-in | `mock_oauth.py` is a sign-in server with PKCE, refresh token rotation, short-lived tokens and revocation, and a DICOMweb server that needs its tokens. Checks the loopback sign-in, renewal after a 401 and before expiry, the saved rotated token, a restart, the hospital ending the sign-in, a refused sign-in, a wrong state or verifier, settings files, and the same over HTTPS with the test CA and a client certificate (and without them). |

## On virtual phones

`tests/device/build.sh` builds a test copy of the phone app with `DeviceCheck`, and `tests/device/run.sh` runs it on a connected virtual phone: it opens every screen with made-up scans, checks what they show, takes pictures into `out/device`, then sends random taps. On GitHub: Actions › *Virtual phone*. Use a virtual phone only: it changes the app's settings and adds and deletes studies.

## Spine label accuracy

The spine labels recognize vertebrae with a small network ([tools/spine-net](../tools/spine-net/README.md)), so their accuracy can only be measured on real scans with expert labels.

- **On GitHub:** Actions › *Spine label accuracy (VerSe)*. `job=labels` with `part=test` runs the labels on the VerSe test sets, `part=same35` on the 35 scans used since 1.21.0. The report is on the run's page and uploaded as `spine-label-report`. The scans must have been kept by a `job=fetch` run in the last days (GitHub drops caches that aren't used for a week).
- **On a computer:** `tests/run_spine_validation.sh verse [N]` downloads N scans per set and does the same (`SPINE_VERSE_SETS` picks the sets, `SPINE_VERSE_LOCAL` uses an unpacked copy, `SPINE_VERSE_MINUTES` caps the download time, `SPINE_DETAILS=1` adds each scan's levels).
- **Synthetic scans:** `tests/run_spine_validation.sh phantoms` builds 15 CT scans with known vertebrae (`python/spine_phantom.py`) and checks what comes after the network: names, ribs, notes on unusual counts. The vertebrae are given, because the network doesn't know synthetic scans.
- `SpineCountTest` (part of `run_tests.sh`) checks the counting on spines of known anatomy. `SpineNetDump` with `spine_net.py check` compares the network in Java with the one that was trained.
