# Third-party notices

Insula's own code is licensed under the GNU GPL v3 or later (see [LICENSE](LICENSE)). The components below keep their own licences. The additional permission in [NOTICE](NOTICE) allows Insula to be distributed combined with JJ2000.

## JJ2000 (JPEG 2000 decoder)

- Source: https://github.com/Unidata/jj2000 (package `ucar.jpeg.jj2000`)
- Included in `core/src/ucar/jpeg/` (used by both the Android and desktop apps). The display (`disp/`), command-line (`Decoder`, `CmdLnDecoder`, `SimpleAppletDecoder`), and `JJ2KDecoder`/`JJ2KEncoder` wrapper classes are omitted. Files were converted from ISO-8859-1 to UTF-8. Changes for HTJ2K (since 1.19): the header decoder accepts the HTJ2K capabilities (Rsiz bit 14, CAP and CPF markers) and code-block styles; the packet decoder, bitstream reader and entropy decoder route HT code-blocks to `HtBlock` (below). Code is otherwise unmodified.
- Used by `core/src/com/insula/dicomviewer/J2k.java` to decode JPEG 2000 frames in DICOM files.
- License: the JJ2000 copyright notice, reproduced in full in [licenses/JJ2000-COPYRIGHT.txt](licenses/JJ2000-COPYRIGHT.txt). It must be included in all copies or derivative works. It grants rights for use in products claiming conformance to the JPEG 2000 standard, and it notes that use may be subject to third-party patents.

## OpenJPH (HTJ2K block decoder)

- Source: https://github.com/aous72/OpenJPH (`src/core/coding/ojph_block_decoder32.cpp`, `ojph_block_common.cpp` and the VLC tables `table0.h`/`table1.h`, which come from ITU-T T.814).
- Ported to Java as `core/src/ucar/jpeg/jj2000/j2k/entropy/decoder/HtBlock.java`, which decodes HTJ2K (High-Throughput JPEG 2000) code-blocks for transfer syntaxes 1.2.840.10008.1.2.4.201/.202/.203.
- License: BSD 2-Clause, © 2019 Aous Naman, Kakadu Software Pty Ltd and the University of New South Wales; reproduced in [licenses/OpenJPH-LICENSE.txt](licenses/OpenJPH-LICENSE.txt) and at the top of `HtBlock.java`. The BSD licence is compatible with the GPL.
- The OpenJPH command-line encoder was also used, outside the app, to make the HTJ2K test files in `tests/data/htj2k/`.

## VerSe (training data of the vertebra network)

- Source: https://github.com/anjany/verse. A. Sekuboyina et al., *VerSe: A Vertebrae labelling and segmentation benchmark for multi-detector CT images*, Medical Image Analysis 2021; M. T. Löffler et al., *A Vertebral Segmentation Dataset with Fracture Grading*, Radiology: Artificial Intelligence 2020; H. Liebl et al., *A computed tomography vertebral segmentation dataset with anatomical variations and multi-vendor scanner data*, Scientific Data 2021.
- Used by `tools/spine-net/` to train the network that recognizes vertebrae for the spine labels. The app includes only the trained weights, `core/res/spine_net.bin`; no scan or label is in the app or in this repository.
- License of the scans and labels: Creative Commons Attribution-ShareAlike 4.0 (https://creativecommons.org/licenses/by-sa/4.0/). Changes: the scans were averaged onto a 3 mm grid, and the expert centroids turned into a heat map and level map to train on. Where the weights count as adapted from them, they are offered under the GNU GPL v3, which CC BY-SA 4.0 names as a compatible licence.

## JSON-java (org.json), desktop app

- Source: https://github.com/stleary/JSON-java, tag 20250517, included unmodified in `desktop/lib-src/org/json/`.
- The Android app uses Android's built-in copy instead.
- License: public domain (see `desktop/lib-src/org/json/LICENSE`, also shown in the desktop app's About window).

## Inter typeface, desktop app

- Source: https://github.com/rsms/inter, release 4.1 (`extras/ttf/Inter-Regular.ttf` and `Inter-Bold.ttf`), included unmodified in `desktop/fonts/`.
- Copyright (c) 2016 The Inter Project Authors.
- License: SIL Open Font License 1.1, with no Reserved Font Name (see [licenses/Inter-OFL.txt](licenses/Inter-OFL.txt), also shown in the desktop app's About window). The fonts may be bundled with and sold as part of software; they may not be sold on their own, and the licence must travel with them.

## OpenJDK runtime, desktop installers

- The Windows, macOS, and Linux installers made by `desktop/package.sh` include a reduced Java runtime from the JDK used to build them (Eclipse Temurin OpenJDK in GitHub Actions), so users don't need to install Java. The plain JAR includes no runtime.
- License: GNU GPL v2 with the Classpath Exception, plus the notices of its own components. The full texts ship inside each installed app, in `runtime/legal/` (Windows and Linux: `<install folder>/runtime/legal` or `lib/runtime/legal`; macOS: `Insula DICOM Viewer.app/Contents/runtime/Contents/Home/legal`).
- Source: https://github.com/adoptium/jdk21u (Temurin) and https://openjdk.org.

## Test-only dependencies (not shipped in the app)

- [pydicom](https://github.com/pydicom/pydicom) and its test data, [pylibjpeg](https://github.com/pydicom/pylibjpeg) plugins (OpenJPEG, libjpeg), and NumPy, used as reference decoders.
- [JSON-java (org.json)](https://github.com/stleary/JSON-java), downloaded by `tests/run_tests.sh` because Android's copy is a stub on a desktop JVM.
