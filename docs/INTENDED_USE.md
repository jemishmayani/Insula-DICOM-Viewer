# Intended use and limitations

*Applies to Insula DICOM Viewer 1.24.0. Last updated 25 December 2026.*

## Product description

Insula DICOM Viewer is free, open-source software for Android phones and tablets and for Windows, macOS, and Linux computers. It displays medical images stored in DICOM format, with basic measurements, annotations, multiplanar reconstruction, and anonymized sharing.

## Intended use

Insula is intended for **reference, education, communication, and personal viewing** of medical images, for example:

- a clinician reviewing images already reported elsewhere, away from a workstation
- teaching, case discussion, and preparing teaching files (with Teacher mode and anonymized export)
- a patient viewing their own images from a CD or download
- checking that a study transferred completely before it is read on a diagnostic system

## Not intended for

- **Primary diagnosis** or any decision that relies solely on images viewed in Insula
- Mammography, or other reading that requires display calibration or regulatory clearance
- Treatment planning, surgical navigation, or dose calculation
- Emergency or time-critical care as the only means of viewing images
- Archiving: Insula is not a PACS and is not a system of record

## Regulatory status

Insula is **not registered, cleared, or certified as a medical device** by any regulator, including CDSCO (India), the US FDA, or under the EU MDR. It is distributed as general-purpose viewing software for the intended use above. Anyone who uses, modifies, or redistributes it for a medical purpose is responsible for meeting the regulations that apply to them.

## Intended users

Healthcare professionals, medical students and educators, and patients viewing their own images. Users are expected to understand that a phone or an ordinary computer is not a diagnostic reading environment.

## Measurement reference values

Measurement shortcuts (for example ADI, BDI, canal diameter, midline shift, and hematoma volume) show commonly cited reference values. These vary between sources, age groups, and techniques, and are shown for guidance only, not as diagnostic thresholds.

## Known limitations

| Area | Limitation |
|---|---|
| Display | Phone, tablet, and ordinary computer screens are not calibrated to the DICOM Grayscale Standard Display Function. Brightness, ambient light, and screen size affect what is visible. |
| Grayscale | Window/level, Modality LUT, VOI LUT (including sigmoid curves) and Presentation LUT are applied. Presentation states are shown as text, not applied to the image. |
| Compression | Lossy JPEG and JPEG 2000 images are shown as stored; lossy compression can hide or create detail. MPEG/H.264 video needs ffmpeg on the computer. |
| Measurements | Distances and areas use Pixel Spacing. On projection radiographs that give only Imager Pixel Spacing, the scale is measured at the detector, so objects appear magnified and measurements over-estimate their true size; such measurements are marked "(at detector)", and the scale label says so. When the file gives the magnification factor (Estimated Radiographic Magnification Factor), Insula corrects for it and says so. Ultrasound images whose regions have different scales get no scale. Uncalibrated images are measured in pixels. |
| Reconstructions | MPR, MIP, curved MPR, and 3D are interpolated from the acquired slices. Series with uneven slice spacing are resampled onto even spacing, and the app says so; a large gap (for example a missing slice) is bridged by interpolation and the app warns about it. Series in which slices share a position are not reformatted. Motion reduces accuracy. Very large series are reduced in resolution to fit in memory, and the app says so. |
| Overlays and reports | DICOM overlay planes (60xx) can be drawn over the image. Segmentation objects are not displayed. Structured reports, dose reports and presentation states are shown as text, not as graphics. |
| Anonymization | Anonymized export follows the DICOM PS3.15 Basic Application Level Confidentiality Profile (see the DICOM conformance statement): identifying attributes and private tags are removed, UIDs are replaced and dates moved back. It does not remove text burned into image pixels (except outside the scan area of uncompressed ultrasound) or identifying features such as a face in a head CT. Always check exported images. |
| Spine and rib labels (Beta) | A small neural network recognizes each vertebra and the app counts them. It learned from public CT scans (VerSe) and may do worse on scans unlike them, for example of children, or with metal, fractures or tumours. On public test scans it had not seen, 95% of vertebrae got the right name; about 1 in 7 of the names with a "?" was wrong, and none of those without one, but a wrong name without a "?" can still occur. The errors are mostly whole scans one level off in people with an extra or missing vertebra or rib. Count the levels yourself before reporting one. |
| Truncated files | Images whose pixel data is shorter than declared are shown with the missing part black and an orange warning on the image. |
| 3D VRT | Automatic tissue separation is rule-based (thresholds and connectivity), not a validated segmentation. It separates tissue types, not organs, and can mislabel structures such as dense contrast in veins, streak artefacts, or unusual anatomy. 3D volumes are resampled (down to about 160–320 voxels on the longest side, depending on the phone), so fine detail is reduced. Renderings are for orientation and communication; measure and assess on the source images. |
| Network | PACS access uses DICOMweb only (QIDO-RS, WADO-RS). Traditional DICOM networking (C-FIND, C-MOVE, C-STORE) is not supported. |

## Warnings shown to users

- A disclaimer on first launch states that the app is not a medical device and must not be used for primary diagnosis.
- About (Settings › Help and legal) repeats the disclaimer, the licence, and the absence of warranty.
- Anonymized exports warn that burned-in text is not removed, and warn again if images declare burned-in annotation.

## Warranty

Insula is provided under the GNU General Public License version 3 or later, **without any warranty**, including the implied warranties of merchantability and fitness for a particular purpose. See [LICENSE](../LICENSE).
