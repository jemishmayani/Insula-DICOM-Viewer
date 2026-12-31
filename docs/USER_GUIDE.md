# User guide

*Insula DICOM Viewer 1.25.0*

The same information is in the app under **Settings › Guide**, with search. Long-press any icon in the app to see its name.

> Insula is for reference, teaching, and patient use, not primary diagnosis. See [Intended use](INTENDED_USE.md).

**Contents:** [Getting started](#1-getting-started) · [Home screen](#2-home-screen) · [Viewer](#3-viewer) · [Measuring and annotating](#4-measuring-and-annotating) · [MPR and 3D](#5-mpr-and-3d) · [3D VRT](#3d-vrt) · [PACS](#6-pacs-dicomweb) · [Sharing and privacy](#7-sharing-and-privacy) · [Settings and backup](#8-settings-and-backup) · [Troubleshooting](#9-troubleshooting)

---

## 1. Getting started

1. Download the latest APK from [Releases](https://github.com/jemishmayani/Insula-DICOM-Viewer/releases) and open it. Allow installing from that source if Android asks.
2. On first launch, the welcome screen explains what Insula does. Tick the box confirming that it isn't for primary diagnosis.
3. Choose **Explore with a demo study** to try every tool on a synthetic CT head phantom (a prior and a current study, no real patient), or **Import my own studies**.

Later, an empty home screen offers the same choices: Import studies, Search a hospital PACS, or Try the demo study.

Requires Android 7.0 or newer. Tablets and landscape orientation are supported.

## 2. Home screen

### Top bar

| Icon | Action |
|---|---|
| Search | Filter studies by patient name, ID, description, accession number, modality, date, or series description |
| Server | PACS: search hospital servers and download studies (section 6) |
| Gear | Settings, Guide, backup, and About (section 8) |

### Tabs

- **Studies:** your library. Each card shows the patient with age/sex, description, source institution (for PACS downloads), date, size, and a modality badge. Tap to open; long-press for details, albums, export, or delete. **Sort** orders by newest, oldest, patient name, modality, or size.
- **Albums:** collections you make, such as teaching files or one patient's follow-ups. A study can be in several albums. Long-press a study to add it; long-press an album to rename, delete, or export it.
- **Transfers:** a log of imports, PACS downloads, and exports, with sizes, speeds, and the reason for any failure.

### Importing (the + button)

| Source | Use it for |
|---|---|
| File(s) | DICOM files, ZIP archives, and Insula study sets |
| Folder | A copied patient CD, a USB drive, or any folder. Subfolders are scanned and non-DICOM files skipped |
| Download link | A direct link to a DICOM file or ZIP (not a web page) |
| DICOM query | Search and download from a PACS |

You can also share DICOM or ZIP files to Insula from other apps. Duplicates, identified by SOP Instance UID, are skipped.

## 3. Viewer

### Layout of the screen

- **Top bar:** Back, patient name with age/sex (tap it for study details), **Share**, and **Tools menu**.
- **Viewport:** the image, with the **series name** (tap to change series) at the top left and the **pencil** (measure and annotate) at the top right.
- **Corners:** WL and WW (window level and width), SE (series number), and IM (image number of total). The slice location and thickness appear above WL.
- **Edges:** orientation letters (A anterior, P posterior, R right, L left, H head, F feet). They follow rotation and flipping.
- **Quick bar:** one tap each for Scroll, Window, Measure, Presets, Play, DSA (angiography and fluoroscopy runs), Compare, Layout, Link and Align (with two or more viewports), Reset, and More (the full tools menu).
- **Thumbnail strip:** the study's series with image counts. Tap to show a series in the selected viewport; long-press for MPR, DICOM tags, or anonymized export.
- **Scrub bar:** the thin line along the right edge. Drag it to jump anywhere in the series.

A tips card appears the first time you open the viewer.

### Gestures

| Gesture | Effect |
|---|---|
| Pinch | Zoom |
| Two-finger drag | Pan |
| Double tap | Fit the image to the viewport |
| One-finger drag | Follows the selected tool: scroll, window, or measure |
| Flick (Scroll tool) | Keeps scrolling and slows down on its own; touch to stop |
| Drag along the right edge | Jumps through the series |
| Long-press (Scroll, Window, or Pan tool) | Window presets |

Slices load in the background, so scrolling never pauses for a slow image: the previous slice stays, with its own number, until the next is ready, and the app reads ahead in the direction you're scrolling. When a slice takes longer, **Loading image** and its number appear. Playing waits for a slow image instead of leaving it out.

If your phone or computer is set to remove or reduce animations, Insula moves things at once.

### Tools menu

| Item | What it does |
|---|---|
| Scroll / Brightness / Measure | Chooses what a one-finger drag does. Brightness: left/right changes contrast (width), up/down changes brightness (level) |
| Link | Keeps viewports at the same position while scrolling, when their series share a frame of reference |
| Play and Loop speed | Plays the series as a movie. Back and Next step one frame. The arrow beside Play sets the speed (2 to 60 frames per second) and the mode: Loop, or Rock (forwards then backwards). With **Recorded speed** on, runs that record their timing play as recorded, including variable frame rates |
| Layouts | 1, 2 stacked, 2 side by side, 3 stacked, 3 in a row, or 2 × 2. Empty viewports fill with the next series |
| Presets, Invert, Rotate, Flip H, Flip V | Image adjustments for the selected viewport |
| Annotations / Measures | Show or hide arrows and labels, or measurements |
| Cross-references | Dashed lines showing where other viewports' slices cut this image |
| Teacher mode | Hides the patient's name and IDs on screen and in exports |
| MPR (3 planes) | Opens reconstruction for the selected series |
| DICOM tags | Lists every attribute of the current image, with search |
| Reset | Resets zoom, pan, rotation, flips, inversion, and window |

**Remembered window settings.** When you change brightness or contrast (Window tool or a preset), the setting is saved for that series and used the next time you open it. **Reset** forgets it. Turn this off in Settings › Viewer.

**Window presets:** Brain (W 80 / L 40), Subdural (215/75), Stroke (40/40), Temporal bone (2800/600), Lung (1500/−600), Mediastinum (350/50), Abdomen (400/40), Liver (150/60), Bone (1800/400), Angio (600/300), plus the file's default and full range. When the image file stores more than one window, or a contrast curve (VOI LUT, common on X-ray, angiography and mammography), **From the file** beside the presets lists them; the corner shows the curve in use.

### DSA: subtraction angiography

For angiography (XA) and fluoroscopy (RF) runs, **DSA** in the quick bar shows each frame minus a **mask** frame taken before the contrast arrived, so bone and soft tissue disappear and only the contrast-filled vessels remain. Runs whose file asks for subtracted viewing open subtracted. A row of controls appears above the quick bar:

| Control | What it does |
|---|---|
| Subtracted | Switches between subtracted and native images |
| Mask label | The mask in use: the frames the file names, or frame 1 |
| Use this frame | Makes the frame on screen the mask (pick one just before the contrast arrives) |
| Add to mask | Averages the mask over the frames up to the one on screen, which reduces noise |
| Auto shift | Lines the mask up with the frame on screen, to remove the bright and dark edges that patient movement leaves |
| Drag shift, arrows | Move the mask by hand: drag on the image, or a quarter pixel per tap |
| Landmark | Blends 25%, 50%, or 75% of the anatomy back in, to see where the vessels are |
| Log | Subtracts logarithms of the X-ray intensity, as angiography systems do, so vessel contrast is the same over bone and soft tissue. On when the file stores intensities (Pixel Intensity Relationship LIN) |
| Reset | Back to the file's mask, no shift, no landmark |

Each run keeps its own mask and shift while the viewer is open. The window starts centred on zero (vessels dark on grey); measurements and key images stay with the original frames. On a computer the same controls sit above the window presets, with keys Shift+S (subtraction), Shift+M (this frame as mask), Shift+A (add to mask), and Alt+arrows (move the mask).

### Smart tools for the study type

Insula recognizes the kind of study from its descriptions (for example CT cervical spine, CT brain, coronary CTA). **Smart**, the first button in the quick bar, shows the recognized type and opens tools suited to it: window presets, MPR planes, MIP and MinIP slabs, measurements, and 3D. Measurement shortcuts such as ADI, BDI, midline shift, and hematoma volume show where to measure and, afterwards, a commonly cited reference value (for guidance only).

With the **Window** tool, a row of presets appears above the quick bar. **Study quality** (Tools menu or Smart) reports slice spacing, gaps, resolution, compression, dose settings, and noise, with verdicts for MPR and 3D.

### Comparing with a prior study

Tap **Compare** in the quick bar. Insula lists the other studies of the same patient (same Patient ID) and shows the chosen one side by side, with the series that best matches the current one (same modality, plane, and description). Its header shows the study date in amber.

Scrolling is linked. Within one study, positions match exactly. Across studies, the stacks are first lined up by their centres; if the anatomy doesn't match, scroll either side to the same level and tap **Align**. From then on, both scroll together from there.

## 4. Measuring and annotating

Tap the **pencil** on a viewport. The tools appear as a rail directly below it, and the pencil turns into a ✓ that closes them.

| Tool | How to use it | Shows |
|---|---|---|
| Select and edit | Tap a measurement; drag a white handle to reshape it, or drag the measurement to move it | — |
| Length | Drag between two points | mm or cm (pixels if uncalibrated) |
| Angle | Drag the first arm from its end to the vertex, then drag or tap the second arm | Degrees |
| Cobb angle | Drag along one endplate, then along the other | Degrees between the lines |
| Ellipse / Rectangle ROI | Drag to draw | Area, mean, SD, min, max, pixel count (HU for CT) |
| Pixel value | Tap or drag | HU for CT, stored value, or RGB |
| Arrow with label | Drag from the point of interest outward, then type a label | Your text |
| Eraser | Tap a measurement | Removes it |
| Undo | — | Reverses the last change on this image |
| Key image | — | Marks the current image; export key images as PDF from Share |
| Clear marks on this image | — | Removes all marks on the image (Undo restores them) |

When a measurement is selected, a bar shows its value with **Edit label** (arrows only), **Duplicate**, **Delete**, and **Deselect**. In any drawing tool, touching an existing handle edits that measurement instead of starting a new one.

**Scale.** The scale label at the bottom says where the scale comes from. On X-rays that give only the detector's pixel size, lengths and areas are marked **(at detector)**: the body part is magnified on the detector, so true sizes are smaller. When the file gives the magnification, Insula corrects for it and the label says **magnif. corrected**. Ultrasound images with panes at different scales get no scale, so measurements show pixels. On ultrasound each region has its own scale: a line on a Doppler trace gives time and velocity, not mm.

Measurements and key images on stored series are **saved automatically** and included in study sets. Measurements on MPR planes last until the planes change.

### MPR in the viewer (1.14)

**MPR** on the toolbar shows the original series beside its other two planes, in the viewer itself. Its arrow offers two views instead (the original and one plane, or the two other planes) and a single plane for the active viewport. Each reformattable viewport has small **A**, **C**, and **S** buttons at the top left that switch its plane (the yellow dot marks the plane the series was acquired in). Reference lines, triangulation (Tri), scale bars, measurements in mm, and spine labels work across the planes. **Adv. MPR** opens the full MPR window with oblique planes, slabs (MIP, MinIP, average), curved MPR, and 3D.

### Layout panel

**Layout** has three grids: **Image** (consecutive images of one series side by side, scrolled together), **Series** (viewports showing different series), and **Study** (this study beside the patient's other studies, each with its best-matching series). Presets sit below, with **Save as default** (this modality and study type open like this from now on) and **Reload default**.

### Spine and rib labels (Beta)

On CT, **More › Spine and rib labels › Label vertebrae and ribs** finds and names the vertebrae, and traces the ribs. A small neural network, which learned from public CT scans with expert labels, recognizes each vertebra by how it and its surroundings look; all vertebrae are then counted together, one level after the other. It runs on your phone or computer, and no image leaves it.

Three kinds of label show how sure the count is:

- **T7**: sure. On public test scans none of these names was wrong, but on another scan one can be.
- **T7?**: likely, but check it. About 6 in 7 of these were right.
- **V3**: a vertebra whose level couldn't be told, with its place from the top.

Labels appear beside the vertebral bodies and where ribs cross the image at least 4 cm from the midline ("Rib 8R", "Rib 8L"), on axial, coronal, sagittal, and MPR images. Unusual anatomy is where the count goes wrong most: 11 or 13 pairs of ribs, six lumbar vertebrae, or a transitional vertebra can move every name below or above it by one, and a name without a "?" can be wrong too. **How the numbering was made** says how the count was reached and warns when it suspects such a spine (ribs on L1, none on T12 though T11 has one, or a count that finds 11 or 13 thoracic or six lumbar vertebrae; the names in doubt then carry a "?"); **Move every label up / down one level** corrects it. The sacrum is not labelled. These labels are assistive and not validated; count the levels yourself before reporting one.

## 5. MPR and 3D

> **3D VRT is in beta.** Automatic tissue separation can be wrong; check results and correct them with Tissues, Pick, and Cut. Not for diagnosis.

Open from the viewer's Tools menu (**MPR (3 planes)**) or by long-pressing a thumbnail. The series must be a single stack of at least 3 slices with position data.

**Views:** axial (red), coronal (green), sagittal (yellow), and a fourth view showing 3D or a curved reformat. Planes are true patient-space planes, whatever direction the series was acquired in.

| Tool | Use |
|---|---|
| Crosshair | Drag near the center to move through the volume. Drag a colored line where its dot is to tilt the other two planes (oblique); do it in two views for double-oblique |
| Scroll | Swipe to page through a plane |
| Window | Brightness and contrast, linked across planes (can be turned off). In 3D it changes which densities are visible |
| Pan | Moves the image |
| Draw a curve | Tap points along a vessel, canal, or dental arch; the fourth view shows it straightened. Swipe it to shift the curve sideways |
| Measure | The same tools as the viewer |
| 3D view options | Opens the menu |
| Maximize | Shows the selected view alone |

**Menu:** layout (4 views, 3 planes, single); slab mode (Thin, MIP, MinIP, Average) and thickness (2–80 mm); 3D mode (MIP, Bone, Soft tissue, Vessels); crosshair lines; linked window; presets; clear curve; **Save planes as a new series**; and **Reset orientation**.

**Saving reformats:** choose a plane and a spacing (1, 2, 3, or 5 mm). The whole volume is reformatted with the current slab settings and stored as a DICOM series in the same study.

### 3D VRT

A separate mode for volume rendering with tissue separation, like the 3D tools on CT consoles. Open it with **3D** in the viewer's quick bar, **3D VRT** in a thumbnail's long-press menu, or **Open in 3D VRT** in MPR. The series needs at least 10 slices.

**What happens when it opens.** The series is resampled into a 3D volume, and contrast CT is separated automatically into tissue classes: skin and fat, organs and soft tissue, vessels and heart chambers, bone, lungs, and calcium (plus an empty Selection class for your own groupings). Thresholds come from the scan's own histogram; a message shows what was detected, for example the blood-pool density. Bone is identified by its dense outer layer and what that layer encloses, so an aorta pressed against the spine stays a vessel. In head and neck CT angiograms, where the vessels are too small a share of the scan to show in the histogram, Insula looks for them directly, and the inside of the skull counts as a cavity rather than bone marrow, so the circle of Willis and the venous sinuses stay vessels; the carotid arteries inside the skull base usually go with bone. On head MRI, Insula finds the brain inside the dark skull, so the scalp and face are skin, the brain is organ, and only structures inside the skull brighter than the brain (arteries and sinuses after gadolinium) are vessels; MR angiograms show every vessel. Other MR scans (skull-stripped, body, limbs) and other modalities use simple intensity bands.

**Check the result.** Automatic separation distinguishes tissue types, not individual organs, and can mislabel structures, for example veins with undiluted contrast (which can look like bone) or unusual anatomy. Correct it with the tools below.

| Tool | Use |
|---|---|
| Drag / pinch / two fingers / double-tap | Rotate / zoom / move / front view |
| Presets | Coronary CTA, vessels only, bones, all tissues, lungs and airways, vessel MIP, skin surface |
| Tissues | Per class: show or hide, colour (tap the swatch), opacity, and density range. Rerun the automatic separation with your own vessel and bone thresholds |
| Pick | Tap a structure: hide it, show only it, or move it to another class |
| Cut | Draw an outline: remove inside, keep only inside, or move visible tissue inside to a class. It cuts through the full depth from the current direction |
| Clip | Remove slabs from each side |
| Views, Spin | Standard directions; continuous rotation |
| Display | VRT, MIP, MinIP, or Surface; MIP window; lighting; background; quality |
| Undo | Steps back through picks and cuts |

**Example: coronary arteries.** Choose the Coronary CTA preset. Pick the heart chambers (in Vessels) and choose Hide this structure, or Move to Selection and hide Selection in Tissues. Cut away ribs or sternum if they block the view, then rotate.

**Saving and continuing.** The save icon opens **Sessions**. A saved session stores the view settings and your edited tissue map inside the study, as the series "Insula 3D VRT states", so it's included in study-set exports (including anonymized ones) and can be reopened later. When you open 3D on a series with saved sessions, Insula offers to continue one.

**Captures.** The camera icon saves or shares a PNG, adds the image to the study as a DICOM image ("Insula 3D VRT captures"), or adds a **36-view rotation series** you can scroll in the viewer.

**Quality and limited mode.** Insula chooses a quality level for your phone, shown at the top left of the 3D view:

| Level | When | Effect |
|---|---|---|
| High | GPU, lots of memory, 6+ cores | Up to 320 voxels on the longest side |
| Standard | GPU, typical phones | About 256 voxels |
| Low | Low-memory phones | About 192 voxels; small vessels are softer |
| Basic (CPU) | No OpenGL ES 3.0 | Drawn by the processor at reduced resolution: the picture is coarser while you turn it and sharpens after you let go |

If the GPU runs out of memory, Insula drops a level automatically. You can choose a level in Display › Quality; higher than recommended may be slow or fail.

**On a computer,** 3D uses the graphics card when it has OpenGL 3.3 and passes a one-time test (run in a separate process, so a faulty driver can't crash Insula); otherwise the processor draws the same picture on all its cores. Turn it on or off in 3D › Display › Graphics card or Settings › MPR and 3D, which also shows the card in use or why it isn't.

**No contrast:** on CT without contrast, vessels have the same density as muscle, so they can't be separated; Insula leaves the vessel class empty and dense tissue is shown as bone.

### Fusion, DSA, video (1.17)

**PET/CT fusion.** More › Fusion (phone: More › Image › Fusion) lists the PET, SPECT, or other series of the study. The chosen series is drawn in colour over the viewport, on any plane, including MPR. Set the opacity, colours, and window (SUV 0–5 by default); the probe shows the SUV under the cursor. Only series that share the frame of reference (taken in the same scanner session) are listed; Insula doesn't register images from different sessions.

**DSA.** **Magic mask** picks the mask frame for you: a frame before the contrast arrives, the one with the least movement, lined up with the frame shown. **Side by side** shows the native and subtracted runs next to each other, scrolling and playing together.

**DICOM video.** MPEG-2, H.264, and HEVC videos play on a computer with ffmpeg installed (Windows: winget install ffmpeg; Mac: brew install ffmpeg; Linux: the package manager), and on phones through the phone's own video decoder (Beta).

**3D videos.** In 3D, Capture › Video: add this view as a keyframe, turn or zoom, add more, then Save video. With one keyframe, the video turns once around the patient.

### PET, curves, and filters (1.15)

**SUV.** On PET images with the patient's weight and the injected dose, corrected for attenuation and decay, the pixel probe shows SUV (body weight) and regions show SUVmax and SUVmean. Check the weight and dose in the DICOM tags if a value looks wrong.

**Time–intensity curve.** Draw an ellipse, circle, rectangle, or freehand region on a run of frames (angiography, ultrasound, cine) or on a dynamic stack, then ROI › Time–intensity curve (phone: More). It shows the mean in the region over time, the peak, time to peak, and the area under the curve; copy or save the values as CSV.

**Display filters.** Window › Display filter (phone: More): smooth, sharpen, or edge enhance. They change only what you see; measurements and exports use the original pixels.

**Mixed series.** A series that mixes localizers, orientations, echoes, or b-values appears as separate stacks (for example "T2 · Echo 1" and "T2 · Echo 2"). The files are unchanged.

## 6. PACS (DICOMweb)

Insula connects to PACS servers that offer **DICOMweb**. Ask your hospital's IT team for the **DICOMweb (QIDO-RS/WADO-RS) base URL**, and whether it works from outside the hospital network.

### Profiles

Add one profile per institution with the gear icon on the PACS screen:

- **Name and institution**, for example "City Hospital".
- **DICOMweb address**, for example `https://pacs.example.org/dicom-web` or, for Orthanc, `http://host:8042/dicom-web`.
- **Sign-in:** username and password, access token, **hospital sign-in (OAuth)**, or none. Passwords, tokens and sign-ins are encrypted on the phone and the computer.
- **Certificates** (optional): the hospital's **CA certificate**, if its servers use certificates from its own certificate authority, and a **client certificate** (a .p12 or .pfx file with its password), if the server asks the app to identify itself. Ask the IT team for both.
- **Test connection** checks the details. If the address isn't a DICOMweb root, it tries common paths and fills in the one that works.

Tap the profile card to switch servers or choose **All profiles** to search every server at once.

### Hospital sign-in (OAuth)

Choose **Hospital sign-in (OAuth)** when the hospital signs you in on its own page (single sign-on, often with a code on your phone). Ask the IT team for:

- the **sign-in server (issuer)** address, for example `https://login.hospital.org/realms/pacs`;
- the **client ID** they registered for Insula, as a public client with PKCE (no client secret);
- the **scope**, if they want one other than `openid profile offline_access`.

Tap **Sign in**. Your browser opens the hospital's sign-in page; sign in there, and you come back to Insula, which shows the account you signed in with. Insula never sees your password. It keeps the hospital's refresh token encrypted and renews access on its own; when the hospital ends the sign-in, searches ask you to sign in again. **Sign out** forgets it. A settings file carries the sign-in server and client ID but not the sign-in itself: each phone or computer signs in on its own.

The IT team registers these return addresses for the client: `com.insula.dicomviewer:/oauth2redirect` (phone), and `http://127.0.0.1/callback` with any port (computer, RFC 8252 loopback; some sign-in servers write it as `http://127.0.0.1:*/callback`).

### Searching and downloading

Search by patient name (a trailing `*` is added automatically), patient ID, date or date range (shortcuts: Today, Yesterday, Last 7 days, Last 30 days), and modality. Tap a result to download it. Whole series are fetched in single requests, several at once, and the progress shows images, size, and speed.


### Classic PACS (DIMSE) (1.17)

Many hospital PACS speak classic DICOM rather than DICOMweb. Add a PACS server with the address **dicom://PACS_AE@host:port**, for example dicom://PACS@10.1.2.3:104 (ask your PACS administrator for the AE title and port). Insula's AE title is INSULA; change it with ?calling=MYAE. The administrator must usually add Insula's AE title on the PACS.

Downloads use C-GET when the PACS supports it (nothing else to set up). Otherwise add **&retrieve=move&rxport=11112** and register this computer on the PACS (its AE title, address, and that port). On the computer, **Settings › PACS › Receive images** keeps a receiver running, so the PACS or a modality can also send studies to Insula at any time. Fill in **Accept images only from** with the AE titles or IP addresses of your PACS and modalities, so other computers on the network can't send you images. Plain classic DICOM isn't encrypted: use it only on the hospital network.

**DICOM over TLS:** write the address with **dicoms://**, for example dicoms://PACS@pacs.hospital.org:2762 (2762 is used when no port is given). Add the hospital's CA certificate, and a client certificate if the PACS requires one, in the profile's Certificates section. Insula checks that the PACS's certificate is valid and is for the name in the address, and uses TLS 1.2 or 1.3. With C-MOVE over TLS, the PACS sends the images back over TLS too, to a receiver that Insula starts for the download with the client certificate as its own; it can't share a port with the plain receiver in Settings.

### CD and USB

**Export to CD or USB** (study menu in the library) writes a standard DICOM file-set: a DICOMDIR and the images in a DICOM folder, which other viewers and PACS read directly. Its window lists the USB sticks and disc drives that are plugged in (or choose any folder), and lets you pick **Images only** or **Images with Insula viewer** (Windows app: adds a copy of Insula with START.BAT and autorun.inf, so the disc opens on a Windows PC without installing anything; that copy keeps nothing on the PC it runs on). Options: **Remove patient names and IDs** (de-identifies every image as for an anonymized ZIP; text burned into the pixels stays, except outside the scan area of uncompressed ultrasound), the disc name, a README, and opening the folder when done. A bar shows the size against a CD, a DVD, and the free space. Burn the folder's contents to the top level of a disc, or copy them to a USB stick. On the phone, the same file-set comes as a ZIP to unzip onto the stick.

## 7. Sharing and privacy

| Action | Where |
|---|---|
| Share the current image; save as PNG or JPEG | Viewer › Share |
| Key images as a PDF | Viewer › Share |
| Anonymized ZIP of a series or study | Viewer › Share, or long-press a study |
| Study set (studies with measurements, optionally anonymized) | Long-press a study or album, or Settings |

**Anonymization** follows the DICOM PS3.15 Basic Application Level Confidentiality Profile. It removes names, IDs, birth dates, addresses, accession numbers, institution and physician names, comments, report text, and private tags; gives each export new UIDs; and moves all dates back by the same random number of days, so the time between scans stays right. Patient sex, age, size, and weight are kept, and descriptions are kept only if they contain no name, ID, or date. On uncompressed ultrasound images it blacks out the area outside the scan. It **does not remove other text burned into the pixels**. Check images before sharing.

**Privacy settings:** app lock (device PIN or biometrics), screenshot blocking, hiding patient details in exports, and Teacher mode. See the [Privacy policy](PRIVACY.md).


**Password-protected ZIP.** Anonymized exports ask for an optional password. With one, the ZIP is encrypted with AES-256 (opens in Windows File Explorer, 7-Zip, and macOS). Send the password separately from the file.

**Opening studies from other programs (computer).** Hospital or reporting systems can open a study with `Insula --study <Study Instance UID>`, `--accession <number>` (optionally with `--patient <ID>`), or a link such as `insula://open?accession=A123`. If Insula is already open, the request goes to that window.

## 8. Settings and backup

| Group | Settings |
|---|---|
| Viewer | Default loop speed (1–60 fps), Remember window settings, Teacher mode |
| Privacy and security | App lock, Block screenshots (on by default), Hide patient details in exports |
| PACS | PACS profiles |
| Backup and transfer | Export/import settings; export/import study sets |
| Help and legal | Guide; About Insula |
| Storage | Library size; Delete all studies |

- **Settings file (.json):** preferences, albums, and PACS profiles, for moving to a new phone. PACS passwords are included only if you protect them with a passphrase.
- **Study set (.zip):** DICOM files with their measurements, key images, and albums. Importing a set also creates an album with its name. Study sets open in any DICOM viewer; the extra data is used by Insula.

The card at the top of Settings shows the version and your library: studies, series, files, storage used, measurements, PACS profiles, and albums.

The in-app **Guide** (Settings › Guide) groups every tool into collapsible sections. Tap a section to open it, or use Expand all. Searching opens the sections with matches and shows only matching tools.

### About Insula

Open **Settings › About Insula**. It shows the version and has **Check for updates**, the medical-use disclaimer, links (in-app guide, online user guide, source code, all releases, report a problem, privacy policy), the full licence texts (GNU GPL v3, the NOTICE with the JJ2000 permission, and JJ2000's licence), and developer contact details. **Copy app and device info** copies your version, Android version, and phone model for bug reports.

### Updating the app

Insula isn't updated automatically. In **About Insula**, tap **Check for updates**; the app contacts GitHub only then. If a newer version exists, tap **Download and install**. Insula installs the download only if its SHA-256 checksum, published with the release, matches; otherwise it says why and offers the release page. Install it over the current version. Your studies, measurements, and settings are kept, because releases are signed with the same key. You can also download any version from [Releases](https://github.com/jemishmayani/Insula-DICOM-Viewer/releases).

## 9. Troubleshooting

| Message or problem | What to do |
|---|---|
| "This object has no image" | It's a report or other non-image object. Open DICOM tags to read it |
| PACS: HTTP 406 or "returned a web page" | The address is probably the PACS website. Use Test connection, or ask IT for the DICOMweb URL |
| PACS: HTTP 401 or 403 | Check the username and password or token. With hospital sign-in, open the profile and tap Sign in again |
| PACS: "certificate isn't trusted" | The hospital uses its own certificate authority: add its CA certificate to the profile |
| PACS: "refused this app's certificate" or "closed the secure connection" | The server wants a client certificate it trusts: add the .p12 or .pfx file from IT, with its password |
| PACS: "certificate is for … which doesn't match" | Use the server name printed on the certificate in the profile's address |
| PACS: "Can't find the server" or timeouts | The server may only be reachable on the hospital network or VPN |
| MPR: "Slices have different orientations" | The series mixes a localizer with the stack; choose a single stack |
| MPR: "reconstructed at reduced resolution" | The series was too large for the phone's memory; detail is reduced |
| MPR: "The slices weren't evenly spaced" | Insula placed the slices at their true positions. If it also warns about a large gap (for example a missing slice), that part is filled in from its neighbours: don't measure there |
| MPR: "Some slices share a position" | The series holds several phases or repeated scans; pick a series with one phase |
| "Incomplete image: the file ends early" | The file was cut short when it was copied or sent. The missing part shows black; get the file again |
| Spine labels with "?", or V1, V2… | The app isn't sure of the level ("?") or can't tell it (V). Count the levels yourself, or move the labels up or down |
| Computer: a second Insula window doesn't open | Insula runs once per user. Opening a file or link sends it to the window already open, and brings that window to the front |
| Computer: something failed without a message | About Insula › Error log shows what failed (no patient details); attach it to a problem report |
| Computer (Linux): everything is tiny, or too big, on a high-resolution screen | Insula follows the desktop's scaling (KDE Plasma, GNOME, Hyprland, Xft.dpi, GDK_SCALE). Java on Linux can only scale by whole numbers, so 150% and 175% show at 200% and 125% at 100%. To choose yourself: Settings › Viewer › Interface size (100%, 200%, 300%), then restart. About › This copy shows the size in use and where it came from |
| An update won't install over the old version | The APK is signed with a different key (for example a test build). Use the APK from Releases, or uninstall first (this deletes the library) |
| Check for updates: "GitHub is limiting requests" | GitHub allows about 60 checks an hour per network. Try later, or open All releases in About |

## 10. On a computer (Windows, macOS, Linux)

The computer app has the same tools as the phone app, arranged for a mouse and keyboard. Install it from [Releases](https://github.com/jemishmayani/Insula-DICOM-Viewer/releases/latest) (see the README for the SmartScreen and Gatekeeper prompts). **Help › Guide to every tool** (F1) describes every button, and **Help › Keyboard and mouse** lists every shortcut.

**Library window.** Studies, Albums, and Transfers are on the left. Import files, ZIPs, study sets, a folder, CD, or USB drive, a download link, or a PACS from the Import button or the File menu, or drop them anywhere on the window. Double-clicking a `.dcm` file in your file manager opens it in Insula. Select several studies with Ctrl or Shift and right-click to add them to an album, export them, or delete them.

**Long imports and downloads.** The progress window's **Minimise** keeps the task running as a small pill at the bottom of the window; click the pill to see it again. **Transfers** (in the progress window, or on the left of the library) lists everything running now, with Show and Cancel, above the log of finished transfers.

**Viewer window.** Each study opens in its own window. The series panel is on the left, the toolbar on top, window presets along the bottom.

- **Series panel:** the patient and study at the top (click for details), then a card for each series with its number and name, a thumbnail, modality, image count, and numbered badges for the viewports showing it. Click a card to show it in the selected viewport, or **drag it onto any viewport**. Drag a viewport's header bar onto another viewport to swap the two. **Panel** in the toolbar hides the panel.
- **Toolbar:** grouped like a PACS viewer. *View:* Panel, Layout (pick up to 4 × 4 viewports on a grid), Movie. *Mouse tools:* Stack (scroll), WL (window), Zoom, Pan, Tri (triangulation). *Marks:* Measure, ROI, Annotate. *Image:* Rotate, Sync (scroll viewports together), Scout (reference lines). *Study:* Smart, DSA, Compare, MPR/3D. Then Tools (every tool at once), Reset, Export, and More. The small arrow next to a button opens its menu; the button itself keeps the tool you used last. In narrow windows the labels hide and the icons stay.
- **Triangulation (T):** click or drag on an image, and every other viewport showing the same scan jumps to the slice through that point and marks it with a green ring, for example from an axial series to a sagittal one.
- **Measuring:** Measure has length, curve length, point to line, ratio of two lengths, cardiothoracic ratio (CTR), angle, Cobb angle, and hematoma volume; ROI has ellipse, circle, rectangle, freehand, and pixel value; Annotate has arrows, text, select, and eraser. Zoom's menu has a magnifier (G), actual pixels, and 2× and 4×; More has a 1 cm grid.

| Mouse | Does |
|---|---|
| Wheel | Next or previous image (Shift: 5 at a time) |
| Right-drag | Window: sideways for contrast, up or down for brightness |
| Middle-drag | Pan |
| Ctrl+wheel (Cmd on a Mac) | Zoom at the pointer |
| Double-click | Fit the image |
| Left button | The tool chosen in the toolbar (Stack, which scrolls, by default) |
| Right-click without moving | Presets, invert, rotate, flip, key image, copy, save, DICOM tags |

Useful keys: Up and Down for images, Left and Right for series, Space to play, 1 to 9 for presets (0 for the file's window), T triangulation, L length, A angle, E ellipse, O circle, H freehand, U curve length, G magnifier, K key image, Ctrl+1 to 9 to select a viewport, Ctrl+Z undo, Delete to remove the selected measurement, Ctrl+C to copy the image, Esc to cancel.

**Settings** (the gear in the library, or File › Settings) has sections on the left: Viewer, MPR and 3D, Privacy (Teacher mode, which applies at once, and hiding patient details in exports), PACS, Backup and transfer, Storage, Help, and About (what's new, details of this copy, the privacy policy, intended use, every safety notice, and licences). Settings stay open while you use the windows opened from them (PACS servers, the guide, study sets, transfers), and the library and viewers stay usable meanwhile.

**Exporting.** Export in the toolbar copies the image to paste into a document or message, saves it as PNG or JPEG, makes a PDF of key images, or exports anonymized series and study sets. Study sets and settings files are the same as on the phone, so you can move studies with their measurements between phone and computer.

**MPR and 3D VRT** open in their own windows with the same controls as on the phone. On a computer, 3D is drawn by the processor on all its cores: you see a quick image while you drag and a sharp one when you let go. Display › Quality chooses High, Standard, or Low.

**Your data** is in your user account's application data folder (Settings › Storage › Show the data folder). Protect it with disk encryption, and delete it yourself if you uninstall the app.

