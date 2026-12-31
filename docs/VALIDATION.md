# Verification and validation report

*Insula DICOM Viewer 1.24.0. Last updated 25 December 2026.*

This report summarizes automated **software verification**: whether the software does what it was designed to do. It is **not clinical validation**, and it does not establish fitness for diagnostic use (see [INTENDED_USE.md](INTENDED_USE.md)).

All results below come from `tests/run_tests.sh`, which runs the app's own classes on a desktop Java VM against independent reference software. GitHub Actions runs the suite on every push; the first full run (run 36522745128, commit 6a30d56) passed in 86 seconds, 50 of them in the tests.

## 1. Image decoding

**Method.** Every pydicom test file, plus additional JPEG Lossless, RLE, JPEG 2000, and HTJ2K files from pydicom-data and five HTJ2K files made with OpenJPH (`tests/data/htj2k`), is decoded by Insula and by pydicom, which uses pylibjpeg-libjpeg and pylibjpeg-openjpeg (OpenJPEG) for compressed data. Decoded pixel values are compared one by one.

**Acceptance.** Uncompressed and lossless data must match exactly. Lossy JPEG 2000 may differ by at most 2 levels, because conforming decoders round 9/7 wavelet results differently. Lossy JPEG may differ by at most 4 levels, because decoders compute the inverse DCT and colour conversion differently.

**Result: pass.** 56 of 56 comparable files match the reference, in both runs (with the platform's JPEG decoder, and with Insula's own).

| Encoding | Files | Result |
|---|---|---|
| Uncompressed: implicit, explicit, big endian, deflated; 1–32 bits; signed and unsigned; palette color; YBR 4:2:2 | 22 | Pixel-identical |
| RLE Lossless: 8-, 16-, 32-bit, grayscale and color | 10 | Pixel-identical |
| JPEG Lossless (Process 14, SV1): 8- and 16-bit | 3 | Pixel-identical |
| JPEG 2000 lossless: including tiled, 16-bit, signed, RCT color, and a JP2-wrapped codestream | 10 | Pixel-identical |
| JPEG 2000 lossy (9/7) | 6 | Within 1–2 levels |
| HTJ2K lossless (.201, .202): signed 16-bit CT, odd size with 32×32 blocks and precincts, 64×64 tiles with tile-parts (RPCL), 8-bit RGB with the colour transform, pydicom-data's 640×480 RGB | 5 | Pixel-identical |
| HTJ2K lossy (.203): signed 16-bit CT, pydicom-data's RGB | 2 | Within 1–2 levels |
| JPEG Baseline (Process 1), 8-bit grayscale and YBR color, through the desktop app's decoder (Java ImageIO) | 4 | Within 3 levels (normal rounding differences between JPEG decoders) |
| JPEG Extended (Process 4), 12-bit grayscale, Insula's own decoder | 1 | Within 1 level |
| **Total** | **56** | **56 pass** |

JPEG Baseline is decoded by the platform: Java ImageIO in the desktop app and in these tests, Android's BitmapFactory on phones. The suite decodes every file a second time with the platform decoder switched off, so Insula's own JPEG decoder (used for 12-bit JPEG, and when the platform's fails) handles all 16 baseline and extended files: every one is within 2 levels of the reference, including colour files with and without an Adobe colour-transform marker. Objects without pixel data aren't compared.

**Found and fixed during verification:**
- 16- and 32-bit RLE color was clamped instead of scaled.
- 8-bit data stored as OW in big-endian files was byte-swapped.
- Lossy JPEG 2000 values overshooting the valid range were not clipped.
- A JP2 container with an unknown box failed to decode.

## 2. Multiplanar reconstruction and 3D

**Method.** Synthetic volumes with known geometry: a 40 mm sphere at a known position, an 8 mm rod, and a body cylinder, sampled as real series would be.

| Check | Acceptance | Result |
|---|---|---|
| Sphere diameter in axial, coronal, and sagittal planes (axial acquisition) | 40 ± 3 mm | 41.0 mm in each plane |
| True axial plane from a sagittal acquisition | 40 ± 3.5 mm | 40.0 mm |
| Sagittal plane from a gantry-tilted acquisition | 40 ± 3.5 mm | 40.0 mm |
| 30° oblique plane through the rod | Rod visible along its length | 101/101 rows |
| Thin slice 30 mm from the sphere | Sphere not visible | Maximum 500 (rod only) |
| 30 mm MIP slab | Sphere visible | Maximum 1000 |
| MinIP slab | Air retained | Minimum −1000 |
| Curved MPR along an arc through the sphere | Sphere across ≥ 80% of the path | 37/37 columns |
| 3D MIP projected area | Within 15% of πr² | 1094 vs 1257 mm² |
| Shaded volume rendering | Surfaces rendered | Pass; renders inspected visually |

**Result: pass (12/12).** Cross-reference line geometry was also verified: a sagittal plane intersected an axial image at the predicted column (61.01 vs 61.01).

## 3. Created DICOM objects

A saved oblique MIP reformat is re-read by Insula's parser (pixel-identical) and by pydicom, which recognizes it as CT Image Storage in Explicit VR Little Endian. Using only the file's geometry attributes, the phantom sphere's center maps to a pixel of value 1000, as expected. **Result: pass.**

## 4. Backup, annotations, and study sets

| Check | Result |
|---|---|
| Passphrase encryption hides credentials; the correct passphrase opens them; a wrong one is rejected | Pass |
| Annotation export limited to the chosen images; unfinished measurements excluded | Pass |
| Import restores measurements, labels, and key-image marks without duplicates on re-import | Pass |
| Deleting a series removes its annotations | Pass |
| Study-set ZIP: DICOM imported and manifest detected | Pass |
| Anonymized copies get new SOP UIDs, their measurements move to the new UIDs, and they have no patient name | Pass |

**Result: pass (14/14).**

## 5. PACS (DICOMweb)

Mock servers stand in for real PACS; no real hospital system was used.

| Check | Result |
|---|---|
| Two institutions, one with username/password and one with a bearer token: search and download | Pass |
| Wrong password gives a clear HTTP 401 message | Pass |
| DICOMweb found behind a web portal (`/dicom-web`) and at the dcm4chee path | Pass |
| Server refusing `application/dicom+json` (HTTP 406): fallback to `application/json` | Pass |
| Server rejecting optional search parameters (HTTP 400): retry with filters only | Pass |
| Unknown host explained in plain language | Pass |
| Download of 180 images at 120 ms network latency | 30.6 s one-by-one (v1.4) vs **1.0 s** series-level (v1.5): 31× faster |
| Server without series-level retrieval: parallel per-image fallback | 180 images in 3.4 s |
| Streaming multipart parser with 1–9 byte network reads and delimiter-like payloads | 25/25 parts byte-identical |

**Result: pass.**

## 6. 3D VRT

**Tissue separation** is tested on a synthetic coronary CTA phantom (160 × 140 × 120 voxels at 1 mm, noise σ 12 HU) with known truth: body with fat and muscle, lungs reaching the top of the scan, heart with a contrast-filled chamber, ascending and descending aortas, a coronary artery with a calcified plaque, spine (cortical shell with trabecular bone in the contrast density range), ribs, and sternum. The descending aorta touches the spine through a partial-volume contact along its whole length, the case that defeats simple connectivity-based bone removal.

| Check | Result |
|---|---|
| Contrast detected; vessel threshold between soft tissue and blood pool | 130 HU (blood pool 383, soft tissue 43) |
| Bone, vessels and chambers, lungs, soft tissue, skin and fat labelled correctly | 100% each |
| Aorta touching the spine labelled bone | 0% |
| Spine touching the aorta labelled vessel | 0% |
| Thin coronary artery kept as vessel | 100% |
| Coronary calcification labelled calcium | 100% |

A phantom is cleaner than patients: these results show the method handles those specific hard cases, not that real scans will be separated perfectly. The first version of the method failed three of these checks (lungs reached from the top face, aorta merged with spine through a broad contact, and fat at the threshold); the method was changed accordingly.

**Real scans.** Four public CT volumes from the 3D Slicer sample data (originally from the OsiriX library) were separated and rendered with `tests/java/com/insula/dicomviewer/VrtRealData.java`; they are not in the repository because of their size. Results were inspected visually for each class and preset:

| Scan | Contrast found | Vessels and chambers | Bone | Finding |
|---|---|---|---|---|
| Cardiac CTA (233 × 233 × 195, 2.1 mm) | Yes, blood 413 HU | 530 mL | 1970 mL | Heart, aorta, carotid, subclavian and renal arteries in Vessels; ribs, spine, sternum, shoulder girdle in Bone |
| Abdominal aortic aneurysm CTA (244 × 178 × 241, 1.3 mm) | Yes, blood 383 HU | 474 mL | 707 mL | Aorta, aneurysm, iliac, renal and mesenteric arteries in Vessels; spine, ribs, pelvis in Bone. Short horizontal structures behind the aorta at each vertebral level remain in Vessels (probably lumbar arteries, possibly end plates) |
| Chest CT without contrast | No | 0 mL | 473 mL | Nothing called vessel; previously spongy bone showed as "vessels" |
| Head CT without contrast | No | 0 mL | 614 mL | Same |

Before 1.13 contrast was missed on both CTAs (the blood and spongy-bone peaks overlap in the histogram) and "Vessels only" showed most of the skeleton. Four scans are a small sample: separation on other scanners, contrast phases, and anatomy remains to be checked.

**Head and neck CT angiography** (1.22.1). A second phantom (150 × 170 × 150 voxels at 1 mm, noise σ 15 HU) has a skull with outer and inner tables and diploe, a skull base with the foramen magnum and carotid canals, a clivus, brain, the circle of Willis with its branches and the basilar artery (400 HU, 1.2 to 1.6 mm radius), venous sinuses against the inner table, carotid arteries and a cervical vertebra in the neck. 1.22.0 labelled the whole circle of Willis and every sinus as bone, because the cranium enclosed them like marrow:

| Check | 1.22.0 | 1.22.1 |
|---|---|---|
| Circle of Willis, branches, basilar artery (above the skull base) as vessel | 0% | 100% |
| Venous sinuses against the skull as vessel | 0% | 78% (the layer touching the bone goes to bone) |
| Skull, skull base, clivus as bone | 100% | 100% |
| Brain's outer layer coloured as vessel (a red shell inside the skull) | 0% | 0% |
| Carotids in the neck as vessel; vertebra's spongy bone as bone | 96%; 100% | 96%; 100% |

A real contrast-enhanced head CT (CT_Philips from the public niivue demo images: 0.96 mm, venous phase, blood about 224 HU) was separated by 1.22.0 and 1.22.1. 1.22.0 found no contrast (the vessels are 0.03% of the uniform voxels), so Vessels only was empty and the sinuses and carotids were bone (717 mL). 1.22.1 finds contrast from the carotids, and Vessels only shows the carotid and vertebral arteries in the neck, the superior sagittal, straight, transverse and sigmoid sinuses, the cavernous sinuses, and the larger arteries at the circle of Willis; Bone (896 mL) shows a clean skull. The petrous and cavernous carotid segments stay in bone. The coronary CTA from the 3D Slicer sample data and a head CT without contrast gave exactly the same tissue map as before, voxel for voxel. No arterial-phase head CTA was available, so that phase is checked on the phantom only.

**Head MRI** (1.22.2). Before 1.22.2, MRI was split by two intensity bands only, so there was no skin class, and the brightest structures (fat on T1, cerebrospinal fluid on T2) were vessels. Insula now finds the brain inside the dark skull and dura, which are dark on every MR sequence. Four phantoms (in `VrtTest`) check this: a head on T1 after gadolinium, with bright scalp fat, fatty diploe, enhancing sinus and middle cerebral arteries, a brainstem running down the spinal canal and a thin bright frame round the image; the same head on T2; an MR angiogram with the background removed; and a thigh, whose fatty marrow inside dark cortex must not be taken for a brain:

| Check | 1.22.1 | 1.22.2 |
|---|---|---|
| T1 and T2: brain found inside the skull | No | Yes |
| T1: scalp and neck as skin | 0% | 99% |
| T1: bright scalp fat as vessel | 26% | 0% |
| T1: enhancing sinus and arteries as vessel | 64% | 96% |
| T1: frame round the image as background | 83% | 100% |
| T2: cerebrospinal fluid as vessel | 51 mL | 0 mL |
| MR angiogram: vessels as vessel | 18% | 100% |
| Thigh: intensity bands kept, no skin class | Yes | Yes |

Real scans from the public niivue demo images were separated by 1.22.1 and 1.22.2. On a T1 and a T2 of the same head (0.88 mm), the brain (1458 and 1501 mL) is separated from the scalp and face, Skin surface shows the face, and no vessels are found (before, fat or cerebrospinal fluid filled Vessels only). On a contrast-enhanced T1 of a patient with a vestibular schwannoma (TCIA VS-SEG, 120 DICOM files), Vessels only shows the circle of Willis, the basilar artery and the venous sinuses (22 mL) instead of scalp fat and the frame; the enhancing tumour, the pituitary and the cavernous sinuses are vessels too. A masked time-of-flight angiogram shows all its vessels, including the basilar artery (before, 5 mL went to organ and Vessels only was empty). Seven scans where no brain can be traced (a skull-stripped gadolinium T1, an MNI template, a 2.4 mm proton-density scan, fMRI, perfusion, a monkey T2 and an iguana) gave exactly the same tissue map as before, voxel for voxel, as did three CT scans. No body or limb MRI and no time-of-flight angiogram with its background was available.

**Editing and sessions:** picking a connected structure, moving it between classes, hiding it, and undo (bit-exact restoration); scalpel cuts select the correct side of the volume; sessions round-trip camera, classes, clipping, and parameters; saved tissue maps reopen exactly (239 KB for 10 million voxels), open at other quality levels, and survive anonymized export; captures reopen pixel-exact as DICOM.

**GPU shader.** The phone's GLSL ES 3.00 shader (`res/raw/vrt_frag.glsl`) is run on Mesa's llvmpipe OpenGL implementation and compared pixel by pixel with the Java renderer, which implements the same algorithm and is the fallback on phones without OpenGL ES 3.0:

| Scene | Mean difference (0–255) | Pixels differing by > 16 |
|---|---|---|
| VRT, front | 0.68 | 0.61% |
| VRT, oblique | 0.51 | 0.00% |
| MIP, front | 0.00 | 0.00% |
| Surface, left | 2.05 | 2.21% (edge pixels at the hard surface threshold) |
| VRT, clipped | 0.42 | 0.14% |

**GPU on a computer.** The computer app runs the same shader through the system OpenGL driver (desktop GLSL 3.30). On Mesa llvmpipe it matches the processor renderer to a mean difference of 0.2 on the built-in test volume, and 0.03 ("Vessels only") and 0.24 ("All tissues") on the aneurysm CTA at 600 × 600 pixels. Only the Linux (EGL) path has been run; the Windows (WGL) and macOS (CGL) paths are checked by the one-time test process on the user's computer before use.

## 7. Digital subtraction angiography (DSA)

**Method.** A synthetic X-ray angiography run (XA, 24 frames, 256 × 256, `tests/python/make_dsa_phantom.py`) stores X-ray intensities (Pixel Intensity Relationship LIN) through smooth soft tissue, a sharp-edged bone band and a round bone. From frame 6 two vessels fill with contrast that adds exactly 0.15 to the attenuation at their centre lines; from frame 14 the patient moves 2.5 pixels right and 1.5 pixels up. The file names frames 1–3 as the mask, asks for subtracted viewing, and records a variable frame rate (66.7 ms, then 250 ms).

| Check | Result |
|---|---|
| Mask frames, pixel intensity relationship, viewing mode, and frame times read from the file | Correct |
| Background after logarithmic subtraction (99th percentile, frame 9) | 0 (bone and soft tissue cancel completely) |
| Vessel contrast, expected −150 (0.15 × 1000) | −148.0 |
| Vessel contrast over bone versus soft tissue | 1.3% spread (logarithmic); 37.9% with plain subtraction, which is why angiography systems subtract logarithms |
| A frame used as its own mask | Exactly zero |
| Automatic pixel shift, expected 2.5, −1.5 pixels | 2.50, −1.50 (117 ms); movement artefact falls from 114 to 2.8 (background RMS) |
| Changing the mask, averaging, landmarking, reset; cached frames dropped after every change | Correct |
| Recorded playback speed | 66.7 ms and 250 ms per frame as recorded |

The desktop smoke test opens the same kind of run in the viewer: it opens subtracted, shows the vessels on a zero background, finds the movement with Auto shift, and plays at the recorded speed.

**Result: pass (27/27).** A phantom has no noise, scatter, or veiling glare; real runs subtract less cleanly.

## 8. Import and start-up speed

**Method.** The 96-slice demo study is copied 20 times with new UIDs (1,920 distinct files), with 40 files listed twice and one text file added. They are imported from disk by eight threads at once, the way the computer app imports (`ImportSpeedTest`).

| Check | Result |
|---|---|
| Every image imported exactly once | 1,920 of 1,920 |
| Duplicates recognised, including the same file imported by two threads at once | 40 |
| Non-DICOM file skipped | 1 |
| Library files byte-identical to the originals | Yes |
| Start-up scan (also parallel) finds the same library | 1,920 images |
| Speed on the 2-core test machine, files cached | about 5,000 files/s, against about 2,600 files/s with the previous one-file-at-a-time import |

**Result: pass.** Speed on real disks, network drives, and CDs depends on the drive; machines with more cores gain more.

**Viewer.** The desktop smoke test also checks dragging a series card onto a viewport, swapping viewports by dragging a header, a 3 × 3 layout, triangulation between two viewports (the other viewport moves to the same slice and marks the same point to within 0.6 pixel), the circle, freehand, and curve-length tools, and minimising a background task to the Transfers page.

## 9. Added in 1.14.0

**JPEG-LS.** Insula's own decoder (written from ITU-T T.87) matches pydicom's reference decoders exactly on all five JPEG-LS files in pydicom's test set: 8-bit and 16-bit lossless, near-lossless, and colour in line- and sample-interleaved modes (0 pixels differ). Twelve extra images encoded with CharLS at 8, 12, and 16 bits (lossless and NEAR = 2, smooth and noisy) decoded exactly (lossless) or within NEAR (near-lossless). The decoders step of `tests/run_tests.sh` checks the five reference files on every run.

**Overlays (60xx).** The overlay mask of pydicom's `examples_overlay.dcm` matches pydicom pixel for pixel (`FormatsTest`).

**Ultrasound calibration, reports, PDFs, damaged files.** `FormatsTest` checks: pixel size from the 2D tissue region of the Sequence of Ultrasound Regions (not a Doppler strip); a CT dose report shows the DLP with units; pydicom's test SR reads as text; an encapsulated PDF keeps its bytes; 50 cut-off and randomly corrupted files give errors, not crashes.

**3D model export (STL).** A 9 mm sphere exports as a closed, outward-facing surface enclosing 3004 mm³ (true 3054 mm³, −1.6%); every edge is shared by two triangles in opposite directions. The aortic aneurysm CTA exports in 0.2–1 s (88,000–830,000 triangles).

**Oblique cut.** The GPU and processor renderers agree with a cutting plane (mean difference 0.07 of 255).

**Sending (STOW-RS) and PACS errors.** `PacsSendTest` against a mock server: 25 images in batches, 2 refused and reported; wrong password, server without STOW-RS, and a stopped send keep every file for Retry; 401, 403, 406, 500, and a silent server give the right messages.

**Spine and rib labels (Beta), up to 1.23.1.** The method below was replaced after 1.23.1: see section 14. Checked visually on four CT scans (no ground-truth labels are available for them), at the app's working resolution (2.2–2.7 mm voxels), with full-resolution sagittal images for the level boundaries:

| Scan | Vertebrae | Ribs | Numbering |
|---|---|---|---|
| Non-contrast chest CT, 2.5 mm slices (thoracic inlet to upper abdomen) | 11 (T1–T11) | 14 traced, the longest 290–310 mm (spine to cartilage) | From the carina (found at the bronchi, checked on the axial images) as the T4/T5 disc; the scan's top lies at the lung apices, at T1, which agrees |
| Cardiac CTA (neck to upper abdomen) | 13 (T1–L1) | 17 traced; rib-bearing T1–T12, none on L1 | Last rib-bearing vertebra (T12); the carina (checked on the axial images) falls at the T5/T6 disc, which agrees |
| Abdominal aortic aneurysm CTA | 9 (T9–L5), heights 25–36 mm | 7, on T9–T12 | Last rib-bearing vertebra (T12), unchanged |
| Coronary CTA (user's anonymized study, 0.49 mm pixels, 0.625 mm slices, 148 mm long) | 6 (T5–T10), one per body on full-resolution sagittal images | Partly traced (small field of view) | From the carina, 8 mm below the top of the scan (the scout confirms the scan starts at the carina). 1.20.0 labelled these six bodies as five |

Level boundaries were compared with the discs on full-resolution sagittal images: the labels sit inside the bodies, front to back and top to bottom (before 1.20 they sat in the upper part of each body, and could be pushed in front of it by a contrast-filled vessel). Rib labels appear only where a rib crosses the image at least 4 cm from the midline.

A heart-only crop of the cardiac CTA (220 mm field of view, 120 mm long, as a coronary CTA) gives the same levels as the full scan over that stretch (5 vertebrae, unnumbered: no rib, carina, or sacrum is inside it).

History: in 1.20.0 a vertebra could be missed on a coronary CTA (two levels labelled as one); 1.20.1 measures the discs along the spine's curve and fills such gaps. In 1.19.0 the carina detector could take the lung apices beside the trachea for the bronchi (on both chest scans), and with ribs traced only near the spine the chest CT was numbered from a guessed last rib. Before 1.19, the upper chest merged into one 160 mm "vertebra" and the cardiac CTA was numbered two levels too low.

Limits: four scans is far too few to know the error rate; the short 11th and 12th ribs are sometimes missed; transitional anatomy and extra or missing ribs shift the count; partial spines without ribs, sacrum, or carina are marked "?" or not numbered. Labels are assistive, marked Beta, and can be moved up or down a level.

**Spine labels against known truth** (`tests/run_spine_validation.sh`). Fifteen synthetic trunk CT scans with known vertebrae (cortex, marrow, discs, canal, arches, ribs, sacrum, iliac wings, lungs, trachea and carina, noise): a whole spine; 13 and 11 rib-bearing vertebrae; six lumbar vertebrae (with and without the sacrum); a 25 mm sideways curve; strong kyphosis; a narrow field of view; a lumbar scan cropped to 140 mm across (too narrow to show the ribs); a chest-only scan cut through T2 and T11; T8–L3; T9 to the sacrum; L1 to the sacrum with and without iliac wings. Before these fixes, 7 of the 16 checks passed; now all 16 do (17 with the cropped lumbar scan, added later):

| Case | Before | Now |
|---|---|---|
| T8–L3, and T9 to the sacrum | Numbered 3 to 5 levels too high: two lung edges cut by the search window were taken for the main bronchi just below the carina | Every level right, from the last rib (T12) |
| L1 to the sacrum, with iliac wings | Not numbered (V1–V5): the iliac wings were measured as part of the width of L5 and the sacrum, so the sacrum did not stand out | Every level right, from the sacrum (width now measured on the bone joined to the body only) |
| Six lumbar vertebrae | Two levels named S (L6 taken for the sacrum), no warning | L1–L6 then S, with a note that the vertebra above the sacrum is L6 |
| 11 rib-bearing vertebrae | No warning (a note was given only for more than 12) | Note that 11 rib-bearing vertebrae were found |
| Chest-only scan ending mid-T11 | A partial last level without visible ribs was taken for L1 | Partial levels at the edges of the scan are not used as rib-free; numbered from the carina, every level right |
| Whole spine, curve, kyphosis, narrow field, 13 ribs | Right | Right (the top vertebra, cut by the edge of the scan, is not labelled) |

When a scan reaches neither T1, the carina, nor a lumbar vertebra other than L5 above the sacrum, 11 or 13 pairs of ribs cannot be told from 12: the lumbar names are right (counted up from the sacrum), the thoracic names above them are one level off. This is a limit of the scan, not something the app can detect.

The same script runs on VerSe (public CT scans with expert vertebra labels, CC BY-SA 4.0; Sekuboyina et al. 2021) through the manual GitHub job *Spine label accuracy (VerSe)*, and reports accuracy per level and per case type (transitional anatomy, sideways curve, partial field of view). The scans are downloaded on the job's runner and never stored in the repository.

**Spine labels on VerSe.** 35 scans from the VerSe 2019 and 2020 validation sets (20 per set requested; 5 left out because the CT value at the expert centroids is not bone), 406 labelled vertebrae, at the app's working resolution. A vertebra counts as found when a label lies on its body, and as right when the name matches:

| | Right name | Wrong name | Found, not numbered | Not found | Scans that failed |
|---|---|---|---|---|---|
| Before (1.20.2 code) | 49 (12%) | 131 | 12 | 214 | 11 |
| Now | 55 (14%) | 72 | 98 | 181 | 4 |
| Lumbar levels only (128), before / now | 15 / 20 | 29 / 19 | 7 / 26 | | |

What changed: air in the neck or bowel taken for the carina numbered whole scans 3 to 16 levels off; the carina is now used only with lungs on both sides and ribs beside it, and is overruled when it puts T4/T5 more than 3.5 levels from the rib count. Most VerSe 2019 scans are cropped about 140 mm across the spine, too narrow to show the ribs (which are found 80 mm or more out); the few "ribs" found there numbered scans from a guess, and these scans are now numbered from the sacrum or shown as V1, V2… with a note. On scans with thick slices across the spine or soft bone, the cortex averaged out below the bone threshold and the canal wasn't found (11 scans); when labelling fails on a plain CT the bone is now found again with lower thresholds, and such scans are numbered only from the sacrum. A single iliac wing low in a lumbar scan is no longer taken for the first rib (one scan was 16 levels off).

Still wrong or missing: cervical vertebrae are almost never found (0 of 78 right); neck-and-chest scans are not numbered right (0 of 10 scans); about half of all vertebrae are not found at the app's working resolution (3–4 mm voxels on long scans). Finer voxels found more (63 to 68 right at one or two tiers finer) but helped some scans and hurt others, and need two to four times the memory, so the working resolution is unchanged. These results support keeping the labels marked Beta and checking each level against the images.

**MPR in the viewer.** Reformatted planes report patient positions, so reference lines, triangulation, and spine labels work across them (checked on the aneurysm CTA: axial, coronal, and sagittal reference lines meet at the same point).


## 10. Added in 1.15.0

**Mixed series** (`GroupingTest`, synthetic files from `make_mixed_series.py`): a CT series with a three-plane localizer splits into 20 axial slices and the 3 localizers (and the axial part then builds an MPR volume); a dual-echo MR series into one stack of 12 per echo; DWI into one stack per b-value; an MR spine series with stacks at 0°, 12°, and −15° into three stacks; a dynamic series (8 positions × 5 times) and a plain series stay whole.

**PET SUV** (`FormatsTest`): 70 kg, 370 MBq F-18 injected 60 minutes before the series start, decay-corrected to START: factor matches the hand calculation to 1e-6; 5000 Bq/ml reads SUV 1.38 and 80000 Bq/ml SUVmax 22.11; no SUV without the weight. SUV is not shown on MPR reformats, whose 16-bit volume can clip high activity.

**Time–intensity curve** (`GroupingTest`): a dynamic CT stack (3 positions × 6 times, 4 s apart) gives 6 points at the chosen slice only, 0–20 s from the acquisition times, means 101 → 351, peak at 20 s, trapezoid area exact.

**Display filters** (`FormatsTest`): smoothing cuts noise SD from 10.1 to 2.8; sharpening steepens a step edge; the original pixels are untouched.

**Password-protected ZIP**: written by Insula and opened by pyzipper (an independent implementation that checks each entry's HMAC): compressed, tiny, and random entries come back byte for byte, and a wrong password is rejected.

**Desktop at 2× scaling**: the smoke test passes with the interface scaled 2× (`INSULA_SMOKE_SCALE=2`); the toolbar switches to icons when labels don't fit.

**Second launch hand-off**: with Insula open, `Insula --study …` returns in about 0.1 s and the open window acts on it.


## 11. Added in 1.17.0

**Classic DICOM networking** (`DimseTest` against a pynetdicom 3.0 PACS, `mock_dimse.py`): C-ECHO; a wrong called AE title and a closed port give clear messages; C-FIND by patient ID and by name returns the study with its name, UID, and 155 images, and an empty result without error; C-GET receives all 155 images as valid Part 10 files whose pixels decode; this app's receiver gets all 155 by C-MOVE and answers C-ECHO; an unknown move destination is explained; C-STORE sends all 155 and the PACS holds 155; explicit-to-implicit VR re-encoding keeps the values. Through a `dicom://` profile: connection test, search, download by C-GET (155 into the library) and by C-MOVE.

**CD/USB file-set**: the DICOMDIR is opened by pydicom's FileSet: every record points to an existing file with the same SOP Instance UID, all 155 source files appear exactly once, and names follow ISO 9660 (upper case, at most 8 characters).

**PET/CT fusion** (`FusionTest`, synthetic CT and PET with a 12 mm hot sphere): SUV factor and default window SUV 0–5; the sphere is coloured (hot iron), background uptake (SUV 0.38) stays transparent, the coloured area matches the sphere's cross-section (145 pixels against 113 for the true circle, from the PET's 2 mm pixels), the probe reads SUV 7.57 (expected 7.57), and the overlay follows a coronal MPR plane.

**DSA magic mask** (`DsaTest`, synthetic run with contrast from frame 7 and movement from frame 15): picks frame 1 (before the contrast) and the 2.5 / −1.5 pixel shift for a moved frame, leaving a clean background; no shift for an unmoved frame.

**3D video** (`MovieTest`): the camera path starts and ends exactly on the keyframes, moves smoothly, and is a proper rotation at every frame; one keyframe makes a full turn; ffprobe decodes all 30 frames of the AVI.

**Export to CD or USB, anonymized** (`DicomDirTest`): the same file-set written with "Remove patient names and IDs" has every image named ANONYMOUS and no original patient name in its DICOMDIR.

**DICOM video** (`VideoTest`, H.264 and MPEG-2 made with ffmpeg and wrapped as DICOM): frames 1, 8, and 16 decode with the moving square in the right place (error 0 of 255).

**HTJ2K block decoder.** Besides whole images, every code-block of a signed 16-bit CT slice (58 blocks) was decoded by Insula and by OpenJPH's own C++ block decoder from the same bytes: all identical. Not covered: the optional SigProp and MagRef refinement passes, which OpenJPH's encoder doesn't write (the code is a line-by-line port of OpenJPH's).

**Linux display scaling** (1.20.2): with a test home folder for each desktop, KDE Plasma at 150% (kdeglobals), GNOME at 175% (monitors.xml), and GDK_SCALE=2 all gave Java a 2× interface (checked from Java's own screen transform); QT_SCALE_FACTOR=1.25 and no setting stay at 100%. Found while testing: Java on Linux ignores fractional scales (1.5 runs at 1), so the earlier "1.5× smoke test" on Linux had run at 1×; the smoke test is now documented for whole numbers. Not yet checked on a real KDE, GNOME, or Hyprland screen.

Not yet validated: the Windows link registration and receiver firewall prompts, the Mac app's link handling, and HTJ2K on the phone.


## 12. Added in 1.18.0

**Start-up index** (`IndexTest`): on 196 images (pydicom's test files plus synthetic mixed series, including enhanced multi-frame, JPEG, JPEG 2000, RLE, deflated, and big-endian files), every field of every image read from the index equals reading the file itself; the second start reads no files; a changed file is read again alone; a damaged index is ignored and rebuilt. Loading took 38 ms from files and 9 ms from the index (215 CT images: 58 ms and 8 ms, warm disk cache).

**Phone video input** (`VideoUnitsTest`): H.264, HEVC, and MPEG-2 streams (24 frames, made with ffmpeg) are cut into parameter sets and exactly 24 pictures, losing no bytes. The decoding uses the phone's MediaCodec: confirmed on a OnePlus CPH2661 (Android 16) with the H.264 test video in 1.18.1, after 1.18.0's first attempt failed there.

## 13. Added in 1.23.0

**Safety limits and audit fixes** (`AuditFixesTest`, 41 checks):

- An image declared as 65535 × 65535 is refused before any memory is set aside. A deflated file of about 1 MB that expands to 1.1 GB is refused with a message once it passes the limit (1 GB, or a quarter of the app's memory if less), without running out of memory. Sequences nested deeper than 32 levels are skipped.
- An image whose pixel data stops early opens with the missing part black and is marked as truncated, so the viewer shows a warning.
- X-ray images with only Imager Pixel Spacing get the detector-plane label; with an Estimated Radiographic Magnification Factor the spacing is divided by it and labelled as corrected. Ultrasound files whose regions have different scales give no scale, in Explicit and Implicit VR.
- Spine counts that rest on one landmark carry "?" on every label and on the ribs; from 1.23.1 a carina that agrees no longer removes it (see Spine labels below).
- Text in Japanese (ISO 2022 IR 87 with IR 13 katakana), Korean (IR 149) and Chinese (IR 58) character sets reads exactly as pydicom reads pydicom's own sample files.
- PET SUV with an injection time and no date, compared with the series time, gives one hour of decay; full date-times are compared only when both are present.
- Files without UIDs group by patient, date, series number and modality; studies whose files carry different patient IDs are flagged.
- A settings file damaged on disk is restored from its backup copy and the damaged file is kept aside; the transfer log keeps retry details only for recent entries.

**Spine labels, VerSe re-test (22 December 2026), 1.23.1 and before; see section 14 for the version after it.** The same 35 VerSe scans and 406 vertebrae, at the app's working resolution:

| | Right name (without "?") | Wrong name (without "?") | Found, not numbered | Not found | Scans that failed |
|---|---|---|---|---|---|
| 1.21.0 and 1.22.0 | 55 (55) | 72 (69) | 98 | 181 | 4 |
| 1.23.0 | 52 (22) | 105 (25) | 77 | 172 | 4 |
| 1.23.1 | 55 (0) | 72 (0) | 98 | 181 | 4 |

The 25 wrong names that 1.23.0 showed without a "?" were on three scans. On two the carina agreed with a count that was off, by one level or more; on the third the count came from the sacrum alone. An earlier version of this page said that counts the carina agreed with were right; one of the three such scans (a patient with 13 thoracic vertebrae) was wrong. The rise from 72 to 105 came from the bone rules added in 1.22.1 for head and neck CT angiograms: with these left out of the spine labels, every name is again the same as in 1.21.0. On these scans every name now carries a "?", so the mark no longer separates right names from wrong ones. It is removed only when T1 and T12 lie twelve levels apart or the sacrum lies five vertebrae below the last rib, which happened on synthetic scans only; the synthetic scan with 11 pairs of ribs and a sacrum still shows two thoracic names one level off without a "?", the limit described above.

**Uneven slices** (same test). Thirty CT slices 2 mm apart with one missing are resampled onto 31 evenly spaced planes covering 60 mm, with a note that the spacing was uneven; before, every gap between slices was taken to be the same. A series with two slices at the same position (for example two phases in one series) is refused for MPR with a message instead of a distorted volume.

**Not checked here:** the computer app's GPU 3D code needs Java 22 to compile and was not built in this check (no change to how it renders); the Android changes were built and their permissions read back from the APK, not run on a phone.

## 14. Spine labels recognized by a network (1.24.0)

The spine labels no longer count from ribs, discs, the carina and the sacrum. A small neural network (`SpineNet`, 1.6 million weights, [tools/spine-net](../tools/spine-net/README.md)) finds each vertebra on a 3 mm grid and says how much it looks like each level; all vertebrae are then numbered together. The results below replace the VerSe results of sections 9 and 13, which describe versions up to 1.23.1.

**Why the old count failed.** 19 of the 35 test scans are cropped narrowly around the spine or have thick slices, so the ribs, sacrum or canal the old count rested on aren't in the picture or are blurred at 3 to 4 mm voxels. Nothing in it recognized a vertebra by its own look.

**Data.** VerSe 2019 and 2020 (public CT scans with expert vertebra labels, CC BY-SA 4.0). 181 scans trained the network, 40 others chose the settings of the count and of the "?", and two groups only tested it: the 35 scans used since 1.21.0, and the 109 usable scans of the VerSe test sets, run once after every setting was chosen, and again after the change to the "?" described below. No person is in two of these groups; one test scan (verse550) was left out because it is also in a training set under another name.

**The same 35 scans, 406 vertebrae**, old and new. A vertebra counts as found when a label lies on its body, and as right when the name matches; the numbers in brackets had no "?":

| Region | Vertebrae | Right, 1.23.1 | Right, new | Wrong, 1.23.1 | Wrong, new |
|---|---|---|---|---|---|
| Neck | 78 | 0 | 71 (71) | 6 (0) | 6 (0) |
| Chest | 200 | 35 (0) | 186 (135) | 47 (0) | 14 (0) |
| Lumbar | 128 | 20 (0) | 123 (54) | 19 (0) | 5 (0) |
| All | 406 | 55 (0) | 380 (260) | 72 (0) | 25 (0) |

1.23.1 also left 100 vertebrae unnumbered and did not find 179; the new version leaves none unnumbered and misses one. 33 of the 35 scans are right at every level. The other two are one level off: a person with 13 thoracic vertebrae, and a scan from T8 down that was counted with eleven thoracic vertebrae.

**109 scans that neither trained nor tuned it, 1359 vertebrae:**

| Region | Vertebrae | Right, no "?" | Right with "?" | Wrong, no "?" | Wrong with "?" | Not numbered | Not found |
|---|---|---|---|---|---|---|---|
| Neck | 192 | 189 | 2 | 0 | 0 | 0 | 1 |
| Chest | 724 | 542 | 152 | 0 | 28 | 0 | 2 |
| Lumbar | 443 | 207 | 201 | 0 | 29 | 5 | 1 |
| All | 1359 | 938 | 355 | 0 | 57 | 5 | 4 |

95% of the vertebrae get the right name, and 100 of the 109 scans are right at every level. 86% of the names with a "?" are right (355 of 412).

**The "?" was changed after this test, the names were not.** In the first run, with settings chosen on the 40 scans only, 1143 of the 1161 names without a "?" were right (98.4%). The 18 wrong ones were in two scans, one of a person with six lumbar vertebrae and one with thirteen thoracic; 6 more were in the scan with thirteen among the 35. The app's own notes already doubted all three counts. Since then a count that finds eleven or thirteen thoracic or six lumbar vertebrae carries a "?", from T11 down when it starts at a neck it is certain of and throughout when not. That moved 205 right names of the 109 scans to "?" as well. Because the rule was written knowing these results, "no wrong name without a ?" is not an independent result: 98% is, and wrong names without a "?" must still be expected on other scans.

**What is still wrong.** Nearly every error is a whole scan, or its lower part, one level off. Eight of the 109 scans have wrong names: three of people with six lumbar vertebrae (L6), one with a thirteenth thoracic vertebra (T13), four with the usual number. Right at every level are 15 of the 18 scans with an L6, 1 of the 2 with a T13 and the only one with 11 thoracic vertebrae. Where a scan shows neither the neck nor clear ribs, an extra or missing vertebra can look the same as a count one level off, and the app can't tell. The "?" also appears when ribs are found on L1, or on T11 and not on T12; that puts it on some right counts too, because the short twelfth rib is sometimes missed.

**Limits.** VerSe holds unusual spines on purpose, more than most hospitals see. How the labels do on children, on spines with much metal or tumour, and on scanners unlike those in VerSe was not measured separately. The network does not recognize synthetic scans, so the synthetic scans of section 9 now check only what follows it (names, ribs, notes): 14 of the 15 are named right throughout, and the one with 13 pairs of ribs carries a "?" on every name and a note about the ribs on L1. The sacrum is no longer labelled. Recognizing a whole spine takes about 1 second on four cores of a computer; the time on a phone was not measured.

**Correction to the test.** On tilted scans the test placed the expert centres up to 122 mm beside their vertebrae. Corrected, 1.23.1 scores 55 right, 72 wrong, 100 unnumbered and 179 not found, against 55, 72, 98 and 181 as published.

## 15. Smooth motion (1.24.0)

**Method.** 1.23.1 and 1.24.0 ran the same movements on the same computer (4 cores, no graphics card, virtual screen, 125 mouse events a second) with a synthetic CT of 240 slices at 512 × 512. Every repaint was recorded with the slice number drawn and the image drawn.

| Movement | 1.23.1 | New |
|---|---|---|
| 3D, turned by dragging (processor) | no new picture until the mouse stops | 28 to 36 pictures a second |
| 3D, turning by itself (processor) | 8 pictures a second | 24 pictures a second |
| MPR crosshair, 20 mm MIP | 37 pictures a second, longest halt 59 ms | 107 pictures a second, longest halt 26 ms |
| MPR, window blocked after letting go of a 20 mm MIP | 70 ms | none |
| Scrolling 150 slices that take 60 ms each to read | previous image stays, under the new slice's number | about 27 images on the way, each under its own number |

Scrolling and playing images already in memory ran at the full rate in both versions, with no slice left out.

**Phone app.** Both versions ran one after the other in the same Android 14 emulator (4 cores, everything drawn by the processor, so slower than a phone), with synthetic touches and a CT of 120 slices at 512 × 512.

| Movement | 1.23.1 | New |
|---|---|---|
| Playing at 30 a second | 19 images a second | 28 images a second |
| MPR crosshair, 20 mm MIP | 8 pictures a second | 22 pictures a second |
| 3D, turned by a finger (Basic, processor) | no new picture until the finger stops | 6 to 7 pictures a second |
| 3D, turning by itself (Basic, processor) | 4 pictures a second | 15 pictures a second |
| 3D on the graphics path, thin MPR, brightness, side menu | | about the same |

**Images unchanged.** 74 3D pictures (all presets, volume rendering, MIP, MinIP and surface, from random directions, with cuts and removed tissue) and 12 MPR planes (thin, MIP and average) are bit-for-bit the same as those of 1.23.1.

**Slice numbers.** `DeskMotionTest` compares the number with the image after every repaint, with images that take 60 ms each to read: none differ, playing shows every image in order, and a measurement started before the next image arrives never lands on it. 1.23.1 fails the first and the last of these.

## Not yet verified

- The spine labels on a phone (speed and memory), and on scans from other hospitals than those in VerSe
- Behaviour on physical devices across Android versions, screen sizes, and vendors (manual testing so far)
- Touch-gesture usability
- Interoperability with specific commercial PACS products
- Rendering of JPEG Baseline through Android's BitmapFactory (device-only; the desktop decoder is verified above)
- The desktop app on real Windows and macOS computers and on HiDPI screens: the automated smoke test (desktop/tests) runs on Linux on a virtual screen; Windows and macOS installers are built by CI but not driven automatically
- 3D VRT on real graphics cards in computers (NVIDIA, AMD, Intel, Apple) and the Windows and macOS OpenGL paths: verified on Mesa only; the processor renderer takes over if the one-time GPU test fails
- Performance on low-memory phones with very large series
- Smooth motion on a real phone
- 3D VRT on physical GPUs (Adreno, Mali, PowerVR): shader precision, memory limits, and frame rates. The shader is verified on Mesa only
- Tissue separation on more real patient scans (four checked so far, see section 6)
- Triangulation between series acquired in different planes on real scans (verified on one series shown twice)
- DSA on real angiography runs from different vendors (masks, shifts, and log subtraction are verified on a synthetic run only); the Android DSA controls on physical devices

## Reproducing

```bash
./build.sh
pip install -r tests/requirements.txt
tests/run_tests.sh
```

Reference-software versions are pinned in `tests/requirements.txt`.

## 16. Meaning of numbers, units, and sides (unreleased)

**Method** (`MeaningTest`). Made-up files with known contents are opened, measured, and reformatted by the app's own classes, and the result is compared with the known answer. The same test ran on 1.24.0 and on the changed code. No patient images are used.

| What | Known answer | 1.24.0 | Now |
|---|---|---|---|
| Length on a Doppler trace | time and velocity | 10.8 mm | time and velocity |
| Angle on pixels twice as tall as wide | 45° | 26.6° | 45° |
| 20 mm slab at the end of a scan | 40 HU | -406 HU | 40 HU |
| Hottest voxel in a PET reformat | 60,000 Bq/ml | 32,767, no SUV | 60,000 Bq/ml, SUV |
| SUV of images reconstructed again later | same as before | 3.1 times too high | same |
| Slice shown by linked scrolling, 25° tilt | same level | 42 mm away | same level |
| Curved MPR length, 90 close points | 62.8 mm | 45.0 mm | 62.5 mm |
| Download in which 2 of 5 images are lost | says so | reported as complete | fetches them again, says what is missing |

**Phones** (`tests/device`). A test copy of the app opens the library, viewer, MPR, 3D, and every other screen on virtual phones, measures on made-up scans, turns the screen, saves and deletes, then receives about 800 random taps and swipes. It passed on Android 8, 11 and 15.

**Not checked:** a physical phone, a graphics card for 3D on a computer, and a hospital PACS. Values were checked on made-up files, not on scans from each manufacturer.
