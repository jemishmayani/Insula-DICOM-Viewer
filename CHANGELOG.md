# Changelog

## Unreleased

Fixes from a check of every feature against made-up scans with known answers.

Numbers, units, and sides that could mislead:

- **Ultrasound:** a length drawn on a Doppler trace gave millimetres. It now gives time and velocity, each region of the image uses its own scale, and images with two depths side by side can be measured in mm
- **Subtracted angiograms and curves:** lengths taken at the detector now say "(at detector)" here too, as they already did on plain X-rays
- **Images with tall or wide pixels** are shown and measured in their true shape: angles and point-to-line distances were wrong on them
- **X-rays show R, L, H and F** when the file gives Patient Orientation. Before, they showed no side at all
- **"HU" appears only on values in Hounsfield units.** Iodine maps, screen captures, and other CT images were labelled HU. Maps with small values, such as fractions, show their decimals instead of 0.00
- **PET:** reformats no longer cut values off at 32,767 and keep SUV; SUV is right when a scan was reconstructed again later, and isn't shown without attenuation or decay correction; GE (g/ml) and Philips scale factors are read
- **MR maps and other scaled images** keep their values in MPR; diffusion maps came out as 0
- **Thick slabs at the ends of a scan** no longer mix in empty space (a 20 mm slab of 40 HU read -406)
- **Linked scrolling of tilted stacks** follows the middle of the slice; at 25° of tilt it was up to 42 mm off
- **Fusion colour** is removed when a scan from another session is opened under it
- **Compare** no longer treats two people with the same ID and different birth dates as one patient
- **Curved MPR** has the right length along paths with close points
- **Time–intensity curves** on angiograms give the time when contrast is darkest, not brightest

Features that didn't work:

- **Phone, 3D:** a session could not be saved until one existed, because the list was hidden behind its message
- **PACS downloads that lose images** ask for them again, and say so when the study is still incomplete. Before, the download was reported as complete. A search that reaches the limit of 100 studies says so
- **Download links that move from http to https** are followed; annotations in a downloaded study set are kept
- **More files open correctly:** pixel data stored with a high bit or overlays inside it, packed 12-bit images, segmented palettes, extended offset tables, JPEG 2000 images split over several fragments, and lossless JPEG in YBR
- **Names in Hindi, Arabic, Chinese and other scripts** stay readable in saved reformats, and in key-image PDFs on a computer. They turned into question marks
- **Discs and exports** say how many files were left out, and compressed (deflated) files go on the disc instead of being skipped
- **Notes on images without an identifier** stay with them after a restart
- **3D work that runs out of memory** says so instead of staying busy
- **Receiving images (computer):** a change to the name, port, or allowed senders counts at once, not after switching the receiver off and on

Tests: `MeaningTest` (phantoms with known answers) and `tests/device`, which opens every screen of the phone app on virtual phones

## 1.24.0
- **Smoother movement.** Turning a 3D volume without a graphics card used to stand still until the mouse stopped; it now follows the drag. MPR with thick slabs follows the crosshair without halts, letting go no longer freezes the window, and 3D spin keeps a steady speed. Zoom, fit, panels, sheets and messages move instead of jumping, a flicked stack slows down evenly, and playing follows the screen's own rhythm at the speed set
- **The slice number always belongs to the image on the screen.** While a slow image was being read, the previous image stayed on the screen under the new slice's number, and a measurement could start on it. The image, its number, its labels and its measurements now change together. Fast scrolling keeps showing images on the way, and playing waits for a slow image instead of leaving it out
- Movement is shown at once, without animation, when the phone or computer is set to reduce or remove animations
- Pixel values, 3D pictures and MPR planes are unchanged: compared bit for bit with 1.23.1
- Tests: new motion tests for the shared timing code and, with images that are slow to read, for the desktop viewer
- **Spine labels name most vertebrae right.** The labels no longer count from ribs, discs and the sacrum, which many scans don't show clearly. A small neural network now recognizes each vertebra by its look, and all are counted together. On the 35 VerSe scans used since 1.21.0, right names rose from 55 to 380 of 406 and wrong ones fell from 72 to 25; on 109 other scans it had never seen, 95% are right. It runs inside the app, with no connection
- **The "?" means something again.** On those 144 scans every wrong name carries one, as do about 3 in 10 of the right ones; on other scans a wrong name without a "?" is still possible. A vertebra whose level can't be told is shown as V1, V2… Most errors left are whole scans one level off, often in people with an extra or missing vertebra: count the levels yourself before reporting one
- The sacrum is no longer labelled
- The network was trained on the public VerSe CT scans (CC BY-SA 4.0), credited in the notices; the app grows by about 1.4 MB
- Tests: the VerSe job placed expert labels beside the vertebrae on tilted scans, which is corrected; it can now train the network and test it on scans kept apart. New test of the counting on spines of known anatomy

## 1.23.1
- **Spine labels: only a landmark that settles the exact level removes the "?".** On 35 VerSe scans, 1.23.0 still showed 25 wrong names without one: the tracheal carina agrees with a count one level off, and a count up from the sacrum alone has nothing to check it. Now only T1 and T12 found twelve levels apart, or the sacrum five vertebrae below the last rib, remove it. On those scans every name now carries a "?", right or wrong
- **Spine labels: fixed a loss of accuracy from 1.22.1.** The rules that keep head and neck vessels apart from bone in 3D also ran before the spine labels, and raised the wrong names on the VerSe scans from 72 to 105. The labels find bone as they did in 1.22.0 again; the 3D view keeps the new rules
- Tests: the VerSe job accepts "L6?" as L6, and reports right and wrong names with and without a "?"

## 1.23.0

Fixes from a review of the whole app.

- **Spine labels are marked uncertain unless two landmarks agree.** On the VerSe test scans, counts that rested on a single landmark gave more wrong names than right ones. Labels now show without a "?" only when the carina agrees with the rib count, T1 and T12 are both found, or the sacrum fits the last rib; otherwise every vertebra and rib label carries a "?" and How the numbering was made says which landmark was used
- **X-ray measurements say when they are at the detector.** Images that give only Imager Pixel Spacing were measured as if at the patient, so lengths were too large by the magnification. These lengths and areas are now marked "(at detector)" and the scale label says so; when the file gives the magnification factor, Insula corrects for it. Ultrasound images whose panes have different scales no longer take the first pane's scale for the whole image
- **MPR and 3D place uneven slices at their true positions.** A missing slice or uneven spacing used to stretch everything past the gap. The series is now resampled onto even spacing and Insula says so, warns when a large gap is filled in, and refuses series in which slices share a position (several phases in one series) with a message. MPR, 3D and spine labels share one volume per series instead of building their own
- **Incomplete files are marked.** An image whose pixel data stops early shows the missing part black with an orange warning, instead of looking complete
- **Fusion lists only series from the same scanner session** (same frame of reference), since Insula doesn't register images
- **PET SUV with an injection time but no date** compares times of day; before, such files gave no SUV
- **Anonymized export removes attributes it doesn't know.** The full DICOM data dictionary (about 5,000 attributes) is now built in, and public attributes outside it, including those read as UN in Implicit VR files, are removed instead of copied. Anonymized study sets also clear their own name, album names and annotation text. Settings files can no longer turn app lock or screenshot blocking off when imported, and passwords are dropped when a profile is imported for a different server. Settings files with passwords use a stronger key derivation (600,000 rounds)
- **Nothing left behind.** Temporary export copies are deleted when the export finishes, and leftovers at the next start. Delete all studies also removes annotations, the transfer log, received files and cached images. The Insula viewer on a patient disc keeps nothing on the computer it runs on. Settings and annotation files keep a backup copy and recover from it if damaged
- **Phone: screenshot blocking is on by default**, including in dialogs that show patient details. Exports chosen with Save as are no longer lost when the screen rotates or the app is closed, PDF export no longer freezes the screen, and closing a screen mid-task no longer crashes the app. A separate Play build (`./build.sh --play`) leaves out self-update
- **Computer: one copy at a time.** Opening a second Insula sends files and links to the window already open and brings it to the front. Links can no longer open arbitrary files by path. Errors that had no message go to an error log (About Insula › Error log; no patient details). Long reads no longer freeze the window, a failed background task no longer leaves a progress window open, and MPR and 3D windows close with their study. New Windows installs keep data in the local, not roaming, profile
- **Receiving images (computer):** **Accept images only from** limits the receiver to listed AE titles or IP addresses; it takes at most 8 connections at a time and refuses oversized messages. More storage classes and transfer syntaxes (deflated, video) are accepted, retrieves of large studies wait up to 30 minutes instead of timing out, and received temporary files are always deleted
- **Character sets:** Japanese (ISO 2022 IR 87 and 159, with katakana), Korean (IR 149), Chinese (IR 58), Thai and more Latin sets are read; checked against pydicom's sample files
- **Hostile or damaged files are refused safely.** Very large images, deflated files that expand to gigabytes, deeply nested sequences and oversized ZIP entries or downloads are refused with a message instead of running out of memory
- **Updates:** the signed checksum list must name the version being installed, so an older signed list can't be replayed for a newer download
- **Hospital sign-in:** signing out also removes the stored token, and a sign-in started on the phone survives the app being closed by the browser
- **Library:** files without UIDs are grouped by patient, date and series instead of all landing in one study; a study whose files carry different patient IDs says so; series with the same number sort by time; thumbnails that fail are retried
- New tests: `AuditFixesTest` (41 checks of the above). The VerSe spine job counts scans that fail in its report instead of failing the whole run
- Documents: intended use, privacy policy, conformance statement, validation, user guide and Play notes updated to match; the Play notes no longer claim an automatic API 36 compile check, which doesn't exist

## 1.22.2
- **3D VRT: head MRI separates into scalp, brain and vessels.** Before, MRI was split only by brightness: the scalp, face and brain were all one class, so All tissues showed a solid head and Skin surface showed nothing, and bright fat (T1), cerebrospinal fluid (T2) and the frame some scanners draw round the image were coloured as vessels. Insula now finds the brain inside the dark skull on any head MRI sequence, so the scalp and face are Skin, the brain is Organ, and only structures inside the skull that are brighter than the brain are Vessels: arteries, sinuses and enhancing tissue after gadolinium, none on T1 without contrast or on T2. MR angiograms with the background removed show every vessel. Skull-stripped scans, thick-slice scans where the skull cannot be traced, and body and limb MRI separate exactly as before, by intensity bands. CT is unchanged
- New tests: head MRI phantoms (T1 with gadolinium, with a frame round the image; T2), an MR angiogram, and a thigh MRI that must not be taken for a head

## 1.22.1
- **3D VRT: head and neck CT angiograms separate properly.** Before, the arteries of the head and the venous sinuses fill too little of the scan to show in its histogram, so contrast was missed and every vessel was coloured as bone: Vessels only showed nothing, and Bones showed the vessels. Insula now looks for contrast-filled vessels directly (long, uniform, blood-dense structures wrapped in soft tissue), and treats the inside of the skull as a body cavity rather than bone marrow, so the circle of Willis, its branches, the basilar artery, the venous sinuses lying against the skull and the neck arteries stay vessels, while the skull, skull base and spine stay bone. The carotid arteries inside the bony canals of the skull base still go with bone. Chest and abdominal CTAs, and CT without contrast, separate exactly as before
- New test: a head and neck CTA phantom (skull with diploe, skull base and clivus, circle of Willis, basilar artery, sinuses against the inner table, carotids, a cervical vertebra)
- **Computer app: one consistent design.** Menus, tabs, fields, drop-downs, spin boxes, tables, sliders, scroll bars, file choosers and dialogs now share the app's own colours, corners and spacing instead of the stock Java look. The file chooser no longer shows a Java class name under Files of Type, disabled buttons are easier to read, the last three stock message boxes use the app's own dialogs, and notes in the 3D side panel no longer run past its edge. Image display and overlays are unchanged
- **Computer app: the same type on every computer.** The Inter typeface (SIL Open Font License 1.1) now ships inside the app, so text looks the same on Windows, macOS and Linux; its licence shows in About and in THIRD_PARTY_NOTICES.md
- Tests: the DICOM over TLS test waits a moment for its port to be free again after stopping a receiver, so it no longer fails now and then with "Address already in use"

## 1.22.0
- **Hospital sign-in (OAuth 2.0 / OpenID Connect) for DICOMweb PACS.** Choose Hospital sign-in in a PACS profile, enter the sign-in server and client ID from the hospital's IT team, and tap Sign in: the hospital's own page opens in the browser (single sign-on and two-factor stay with the hospital), and Insula gets access with PKCE, without ever seeing the password. Access renews on its own with the refresh token, which is kept encrypted; if the hospital ends the sign-in, searches say so and ask you to sign in again. The computer receives the answer on 127.0.0.1, the phone through `com.insula.dicomviewer:/oauth2redirect`
- **DICOM over TLS (dicoms://) for classic PACS**, with the hospital's own CA certificate and a client certificate (.p12/.pfx) when the PACS asks for one. Search, C-GET, C-MOVE (the PACS sends back over TLS to a secure receiver Insula starts for the download) and sending all work over TLS 1.2 or 1.3, and the PACS's certificate must match the name in the address. Port 2762 is used when none is given
- **Certificates for DICOMweb too:** the same CA and client certificate settings apply to https:// PACS and sign-in servers
- Plain-language messages for certificate problems: not trusted, expired, for another name, client certificate refused or missing, wrong password, server not speaking TLS on that port
- Settings files carry the sign-in server, client ID and certificates (the certificate and its password only with a passphrase), but not the sign-in, which each device makes itself
- **Updates must be signed.** The app now pins the update signing key: Check for updates installs a download only when the release's SHA256SUMS.txt is signed with it (see docs/UPDATE_SIGNING.md)
- New tests: a mock hospital sign-in server (PKCE, token rotation, expiry, revocation, HTTPS with client certificate), and DICOM over TLS against pynetdicom, with throwaway certificates made by `tests/make_tls_certs.sh`

## 1.21.0
- **Anonymized exports now follow the DICOM PS3.15 Basic Profile.** Names, IDs, birth dates, addresses, accession numbers, institution and physician names, comments, report text and private tags are removed; each export gets new UIDs, and all dates move back by the same random number of days, so the time between scans stays right. Sex, age, size and weight are kept, and descriptions only if they hold no name, ID or date. On uncompressed ultrasound the area outside the scan is blacked out. Measurements and 3D settings in an anonymized study set still point at the right images. Text burned into other images stays
- **Display curves from the file.** X-ray, angiography and mammography images that carry their brightness and contrast as a lookup table or a sigmoid curve now show the way the scanner meant (Modality LUT, VOI LUT, VOI LUT Function, Presentation LUT). A new **From the file** choice beside the window presets lists every window and curve stored in the image, and the corner shows which one is in use
- **Updates are checked before they install.** Check for updates now installs a download only when its SHA-256 checksum, published with the release, names it exactly and matches; otherwise it explains why and offers the release page. Downloads must come over https from GitHub. Copies older than 1.21.0 use their old updater for this one update
- **Spine labels: fixes found by a new test with synthetic scans of known anatomy.** A scan from the lower chest down (for example T8 to L3, or T9 to the sacrum) was numbered 3 to 5 levels too high, because two lung edges at the top of the scan were taken for the main bronchi; edges cut by the search window are no longer used, and the last rib wins when the two disagree, with a note to check the count. A lumbar scan with iliac wings beside the sacrum is now numbered from the sacrum. With six lumbar vertebrae, L6 is no longer named S, and a note says the vertebra above the sacrum is L6. A note now also appears when 11 rib-bearing vertebrae are found (it appeared only for more than 12). A partial level cut by the top or bottom of the scan is no longer taken for the first rib-free vertebra
- **Spine labels: fixes found on VerSe public CT scans with expert labels.** On 35 scans, wrong level names fell from 131 to 72 and failed scans from 11 to 4 (right names 49 to 55; see docs/VALIDATION.md). Air in the neck or bowel is no longer taken for the carina (it needs lungs on both sides and ribs beside it). Scans cropped too close round the spine to show the ribs are numbered from the sacrum, or shown as V1, V2… with a note, instead of from a guess. When labelling fails on a plain CT because the bone is faint (thick slices, soft bone), the bone is found again with lower thresholds and the scan is numbered only from the sacrum. A single iliac wing low in a lumbar scan is no longer taken for the first rib
- New test `tests/run_spine_validation.sh`, and a manual GitHub job that measures the labels on VerSe public CT scans with expert labels

## 1.20.2
- **Computer, Linux: the interface follows the desktop's display scaling.** Insula reads KDE Plasma, GNOME (and other GTK desktops), Hyprland, Xft.dpi, GDK_SCALE and QT_SCALE_FACTOR before its windows open, so it is no longer tiny on high-resolution screens and no environment variables are needed. Java on Linux scales by whole numbers only, so 150% and 175% show at 200%
- **Settings › Viewer › Interface size** (all computers): automatic, or a size of your choice (on Linux 100%, 200% or 300%). About › This copy shows the size in use and where it came from

## 1.20.1
- **Spine labels: a missed vertebra no longer merges two levels into one** (seen on a coronary CTA: six vertebrae labelled as five). The discs are now measured across the spine's own axis, following its curve, so endplates and discs tilted against the slices (kyphosis, lordosis, wedged vertebrae) still show as clear dips. When the discs form a regular chain they set the levels, disc to disc; otherwise the levels found beside the spine (transverse processes, rib necks) lead, a gap of two levels gets the missing one, an unusually tall level is split at the disc inside it, and the discs carry the count on where the side signal stops
- **Coronary CTA:** a scan that starts at the carina is numbered from it (the tracheal split in its first centimetre counts); only a tube on the midline is taken for the trachea
- A rib that slides onto the rib below at the side of a small field of view is no longer followed down the chest wall

## 1.20.0
**Spine and rib labels**
- **Ribs are followed along their whole length**, from beside the spine round the chest wall to the cartilage, so a rib is labelled wherever it crosses an axial, coronal, sagittal or MPR image, front and back. Each rib belongs to the vertebra at its inner end
- **Vertebra labels sit in the middle of the body** on coronal and sagittal images: each level now runs from disc to disc, and the label is centred front to back on the body (a vessel lying against it no longer pushes it forward). An axial image on the line between two levels shows one label, not two
- The carina is found by following the trachea down, so the lung apices beside it are no longer taken for the bronchi

**Export to CD or USB (computer)**
- A new export window: pick a USB stick or disc drive that Insula finds, or any folder; choose **images only** or **images with the Insula viewer** (Windows); optionally **remove patient names and IDs**, name the disc, and leave out the README. A bar shows the size against a CD, a DVD and the free space before anything is written

**Settings and windows (computer)**
- Settings no longer close when you open something from them (PACS servers, the guide, study sets, transfers), and the library and viewers stay usable while settings are open
- The privacy policy, intended use, and the safety notices moved to About, out of the way of the settings you use; Privacy now holds just teacher mode and hiding patient details. Teacher mode applies at once
- Opening a study keeps its viewer in front; the library window no longer jumps back over it

## 1.19.0
- **Computer: the viewer toolbar no longer flickers** between labelled and icon-only buttons at some window widths (seen on Windows). It now settles on one or the other at every width
- **HTJ2K (High-Throughput JPEG 2000)** images open on the computer and the phone: lossless, lossless RPCL, and lossy (transfer syntaxes .201, .202, .203), any bit depth, signed or unsigned, grey or colour. The PACS receiver and downloads accept HTJ2K too
- **Spine labels in the chest are much more reliable.** Each vertebra is now found from the rib necks and transverse processes beside the spine (one pair per level), which are clear even on thick-slice chest CT where the thin discs blur away; the upper chest no longer merges into one tall "vertebra"
- **Numbering checks itself against the carina**: the first rib (T1), the last rib (T12), and the tracheal bifurcation (usually the T4/T5 disc) are compared, and the count that agrees is used. A chest CT with ribs on every level is numbered from the carina, and when nothing anchors the count the labels say so with a "?". Fixes labels two levels too low on cardiac CTA and chest CT
- Rib labels read "Rib 8R" and "Rib 8L", so a left rib is never mistaken for a lumbar vertebra, and appear only out along the rib (at least 4 cm from the midline), never on the lamina, transverse process or rib head

## 1.18.1
- **Phone video:** tries the phone's software video decoder first (it accepts any picture size), then the hardware ones; the first try on Android 16 failed because the hardware decoder refused the setup. Messages now say which decoder failed and why

## 1.18.0
- **Faster start-up for large libraries**: Insula keeps a small compressed index of the library (a trimmed copy of each image's header, without private tags or pixels) and loads from it instead of opening every file. Changed or new files are read again; a damaged index is rebuilt. With 200 test images the library loaded 4 to 7 times faster; the gain grows with the library and on slower disks
- **Phone: DICOM video** (H.264, HEVC, MPEG-2) plays through the phone's own video decoder (Beta; tell us if a video doesn't play)

## 1.17.0
**Classic PACS (DIMSE)**
- PACS profiles can now use classic DICOM networking as well as DICOMweb: write the address as dicom://PACS_AE@host:port. Search (C-FIND), download (C-GET, or C-MOVE to this computer), send (C-STORE), and the connection test (C-ECHO) use the same screens as before
- **Receive images** on the computer (Settings › PACS): a DICOM receiver with your AE title and port, so a PACS (C-MOVE) or a modality can send studies straight into the library
- Clear messages for the usual problems: wrong AE title, PACS that doesn't know this computer, closed port, firewall

**Sharing**
- **Export to CD or USB**: a standard DICOM file-set (DICOMDIR and the images) that other viewers and PACS read directly; on Windows it includes a copy of Insula with START.BAT and autorun.inf. On the phone, the same file-set as a ZIP. Opening a DICOMDIR opens its whole disc

**Viewer**
- **PET/CT fusion** (More › Fusion): PET or SPECT in colour over CT or MR on any plane, MPR included, with opacity, colours (hot iron, rainbow, grey), an SUV window, and the probe showing SUV under the cursor. Low uptake stays transparent
- **DSA magic mask**: picks the mask frame automatically (before the contrast arrives, with the least movement) and lines it up. **Side by side**: native and subtracted runs next to each other, scrolling together
- **DICOM video** (H.264, MPEG-2, HEVC) plays on computers that have ffmpeg installed; Insula says how to install it otherwise

**3D**
- **3D videos**: add keyframes (Capture › Video), and Insula moves smoothly between them, or makes a full turn from one view; saved as an AVI that plays in Windows, VLC, and PowerPoint

**Look and feel**
- Phone menus (display filter, fusion, spine labels, presets, series…) open as sheets from the bottom of the screen
- **What's new** appears once after each update, on the computer and the phone
- Computer settings pages are grouped on cards

## 1.16.0
**Phone**
- **Layout** opens as a panel from the bottom of the screen, with even tiles whose icons and labels are centred: Series (6 grids with names), Images, Studies, MPR (3 planes, the other 2 planes, Advanced), and Save as default / Apply default
- **More** is reorganised: shortcuts at the top (Quick tools, 3D VRT, Spine labels, DICOM tags, Study quality, Send to PACS, Reports, Guide), then short groups on cards (Image, Show on images, Viewports and playback, Measure, Privacy) with compact rows. Each group folds away from its title and stays the way you leave it. The duplicate MPR entry is gone (MPR is on the bottom bar)
- **Bottom bar** arranged in groups with thin dividers: viewing (Smart, Scroll, Window, Presets, Tri), Measure, playback, MPR / 3D / Compare, then Layout, Link, Align, Reset, More

**Phone and computer**
- **Playback controls** (Back, Play or Movie with its speed arrow, Next) sit together in one shared outlined box, each keeping its own border
- Computer toolbar buttons are slightly narrower, so labels still fit on a 1500-pixel-wide window

## 1.15.0
**Buttons that look like buttons**
- Every toolbar button, on the computer and the phone, is now an outlined button with its icon and label centred, so it reads as clickable before it's touched. Buttons with options (Movie, Window, Zoom, Measure, ROI, Rotate, MPR, Layout, Export…) are split buttons: one outlined box with a thin line before the arrow part, which lights up on its own and shows the current value (the loop speed, say). On the phone, the arrow points up, the way its panel opens

**Phone**
- **MPR in the viewer** (the original beside its other two planes, with A, C, S buttons on each image) and a split MPR button whose arrow chooses the planes or opens Advanced MPR
- **Layout panel**: Series grids, Image tiles (consecutive images scrolled together), Study grids (this study beside the patient's other studies), MPR, and Save as default per study type
- **Progress window** redesigned: large percentage, items done and left, speed, time left, and Minimise to a small bar so the app stays usable during imports, downloads, and sends

**Viewer**
- **Mixed series are split into stacks**: localizers apart from the real images, one stack per orientation (three-plane scouts, MR stacks angled at each disc), per echo, per diffusion b-value, and per image size. Dynamic series that repeat positions over time stay together. Files are not changed
- **PET SUV** (body weight): the pixel probe and regions show SUV and SUVmax, from the patient's weight and the injected dose decayed to the scan start
- **Time–intensity curves**: the mean inside a region on every frame of a run (or every time point of a dynamic stack at this slice), against time, with peak, time to peak, area under the curve, and the values to copy or save as CSV (ROI › Time–intensity curve; on the phone, More)
- **Display filters**: smooth, sharpen, and edge enhance (Window › Display filter; on the phone, More). Display only: measurements use the original pixels
- Larger series: MPR and 3D take what memory is free (the image cache is dropped first when needed) and say when they reduce resolution to fit

**Sharing and integration**
- **Password-protected ZIP** for anonymized exports (AES-256, the WinZip format that Windows, 7-Zip, and macOS open)
- **Computer: open from other programs**: `Insula --study <UID>`, `--accession <number> [--patient <ID>]`, `--patient <ID>`, files and folders, and `insula://open?study=…` links (registered for the current user on Windows; in the AppImage on Linux). A second launch hands its request to the open window instead of starting another copy

**Releases**
- Each system's installers are attached to the release as soon as they're built, so a slow Apple-silicon Mac runner no longer holds back the Windows and Linux files

## 1.14.0
**Viewer**
- **MPR in the viewer:** the MPR button shows the original series beside its other two planes, in the same window. Its arrow offers two views (the original and one plane, or the two other planes) and choosing a plane per viewport. Small A, C, and S buttons on each viewport switch its plane. Reference lines, triangulation, scale bars, and spine labels work across the planes. The former MPR window is now **Adv. MPR** (oblique planes, slabs, curved MPR), with its crosshair labelled Tri
- **Layout panel:** grids for Images (consecutive images of one series, scrolled together), Series (viewports), and Study (this study beside the patient's other studies), presets, and **Save as default** / **Reload default** layouts per modality and study type
- **Default layouts:** a prior study of the same patient and modality opens side by side; MR with four or more series opens 2 × 2; spine and trauma CT also opens MPR (Settings › Viewer)
- **Spine and rib labels (Beta, CT):** vertebrae and ribs numbered automatically (More › Spine and rib labels), shown on axial, coronal, sagittal, and MPR images, with Move every label up or down a level and an explanation of how the numbering was anchored
- **Cine:** Back and Next frame buttons beside Play (comma and full stop on a computer), Rock mode (forwards then backwards) besides Loop. Loop speed has a slider and a box to type any speed from 1 to 60 frames per second; on the phone it opens upwards from an up arrow beside Play
- **Clean view** hides all text, the scale bar, and reference lines for screenshots and teaching (Shift+C); a **scale bar** at the right edge of calibrated images
- **Rotate** turns freely: drag round the image (Shift snaps to 15°); its arrow has 90° left and right, 180°, flips, and an exact angle
- **Cursors** drawn for each tool: a plain arrow for Stack, a hand for Pan, badges for window level, zoom, and rotate, and a thin open crosshair for measuring. No more resize arrows
- **Your own window presets:** + Save on the preset row (per modality); right-click to delete. On the phone: Presets › Save the current window
- **Polygon ROI:** with the Freehand tool, click corners and double-click to close. On the phone: circle, freehand, curve length, and ratio (CTR) tools, also in MPR
- **Manual calibration:** draw a line over something of known length, then Measure › Calibrate with the selected line; and ultrasound images measure in mm from their region calibration (0018,6011)
- **DICOM overlays (60xx)** drawn over the image (More › Overlays stored in the file)
- **Phone: triangulation** (Tri in the toolbar)

**Formats and documents**
- **JPEG-LS** (lossless and near-lossless) decodes, with Insula's own decoder; HTJ2K and video now explain how to convert
- **Reports and documents:** structured reports, radiation dose reports, and presentation states show as readable text; PDFs can be saved and opened (More › Reports and documents). A study with only reports opens them directly

**PACS and transfers**
- **Send to PACS** (DICOMweb STOW-RS) from the library, the viewer, and the phone, in batches, with pause and cancel
- **Transfers:** Retry failed downloads, sends, and stopped imports; filter the log and show only problems; Pause and Resume imports, downloads, and sends
- **Library filters** by date (today, 7 days, 30 days, 12 months) and modality; search matches every word (for example "smith ct 2024")
- **Text in the pixels:** before an anonymized export, Insula lists ultrasound, screen captures, dose screens, documents, and photographs, which usually have the name drawn into the image, and offers to leave them out
- **Progress window** redesigned: Minimise and Transfers at the top, percentage, items done and left, speed, and time left

**3D**
- **Export 3D model (STL)** of the tissues shown, for 3D printing or planning (Capture menu)
- **Quick slabs** (axial, coronal, sagittal) and an **oblique cut** with a plane facing you, on the GPU and the processor
- A note when slices are much thicker than the pixels (stepped 3D)

**Updates and installation**
- **Download and install** updates from the update window (computer: installer for how Insula was installed, checksum verified; phone: Android's installer). Release notes are formatted
- **Windows:** dark title bars; a setup .exe with the Insula icon besides the .msi; updates install without asking for a folder
- About shows Dr. Jemish Mayani as developer

## 1.13.0
- **3D VRT: better tissue separation** on contrast CT, checked on two real CTA scans (a cardiac CTA and an abdominal aortic aneurysm). "Vessels only" now shows the heart, aorta, and arteries without ribs, vertebrae, pelvis, or soft tissue:
  - Contrast is now detected from uniform tissue only, so it is no longer missed when blood and spongy bone have similar densities
  - Vessels are grown from blood-like regions surrounded by soft tissue; vertebral bodies, whose marrow can be as dense as contrast-filled blood, are recognised by their cortical rim and kept in Bone, as are thin cortical shells
  - With contrast, calcium is only kept next to vessels (plaque), so rib and vertebral edges no longer show as calcium in "Vessels only"
  - Without contrast, vessels can't be told apart from soft tissue; dense tissue now goes to Bone and the vessel class stays empty (previously spongy bone appeared as "vessels")
  - "Vessel MIP" no longer includes bone and organs
- **3D VRT on the graphics card (computer app):** when the computer has a GPU with OpenGL 3.3 (Windows, macOS, Linux), 3D uses it, with the same shader as the phone app: sharper images at full window size and smoother turning. The graphics card is tested once in a separate process first, so a faulty driver can't crash Insula, and the processor takes over if anything fails. On or off in 3D › Display or Settings › MPR and 3D. No extra libraries: it uses Java's built-in foreign-function interface (Java 22 or newer; the installers include Java 25)
- **Phone: loop speed in a dropdown arrow beside Play.** The arrow shows the frame rate and opens the speed list; the separate speed button and the Loop speed slider in More are gone (More keeps the Recorded speed switch)

## 1.12.0
- **A reorganised viewer on computers:** tools grouped in one toolbar, as in PACS viewers: Panel, Layout, Movie; Stack, WL, Zoom, Pan, Tri; Measure, ROI, Annotate; Rotate, Sync, Scout; Smart, DSA, Compare, MPR/3D; Tools, Reset, Export, More. The small arrow next to a button opens its menu, and the button keeps the tool you last chose. Tools shows every tool at once. The measuring column on the right is gone
- **Series cards** with clear borders: number and name on top, thumbnail, modality, image count, and numbered badges for the viewports that show each series; the patient and study sit at the top of the panel. **Drag** a card onto any viewport, or a viewport's header onto another to swap them
- **Loop speed next to Play,** on phone and computer: a button shows the speed (or Recorded) and changes it in one tap
- **Layouts up to 4 × 4**, picked on a grid; Ctrl+1 to 9 selects a viewport
- **Triangulation (T):** click or drag on an image, and every other viewport showing the same scan jumps to the slice through that point and marks it
- New tools: circle and freehand ROI, curve length, ratio of two lengths and cardiothoracic ratio (CTR), text labels, magnifier, actual-pixel and 2×/4× zoom, a 1 cm grid, scout lines for the first and last slices, and the same window in every viewport. The phone app shows the new marks
- **Faster imports:** several files at a time, each identified from its header and copied by the system rather than read into memory (about twice as fast in testing); the library also loads faster at start-up
- **Progress windows can be minimised:** the task keeps running as a small pill at the bottom of the window, and the Transfers page lists what's running with Show and Cancel. Imports can be cancelled. The progress window no longer shows as a white box on some Windows computers
- **Settings redesigned:** sections on the left (Viewer, MPR and 3D, Privacy and safety, PACS, Backup and transfer, Storage, Help, About). About now shows what's new, details of this copy, notices, project links, and licences
- **Shorter safety and privacy notices,** on phone and computer: one line when it matters, with Read the full notice for the details; all of them are listed under Privacy and safety
- Fixed: on some Windows computers with display scaling, images were drawn too large and off to one side. Hardware-accelerated drawing is now off by default on Windows (Settings › Viewer to turn it back on)

## 1.11.0
- **DSA (digital subtraction angiography)** for angiography (XA) and fluoroscopy (RF) runs, on phone and computer: each frame minus a mask frame, live while you scroll or play. The mask comes from the file (Mask Subtraction Sequence) or any frame you choose, and can be averaged over several frames. Logarithmic subtraction for runs that store X-ray intensities, as angiography systems do, so vessel contrast is the same over bone and soft tissue. Automatic pixel shift to remove movement artefacts, manual shift by dragging or in quarter pixels (Alt+arrows on a computer), and landmarking. Runs whose file asks for subtracted viewing open subtracted
- **Recorded playback speed:** runs play at the speed they were acquired, including variable frame rates (Frame Time Vector). Choosing a fixed speed in Loop speed turns it off
- **12-bit JPEG** (JPEG Extended, common in older angiography and fluoroscopy archives) now opens, through Insula's own JPEG decoder, which also takes over when the phone's or computer's decoder can't read an 8-bit JPEG
- Tests: a synthetic angiography run checks the mask, log subtraction (vessel contrast within 1.5% of the true value), automatic shift (exact to a quarter pixel), and timing; every JPEG test file is decoded a second time with Insula's own decoder (16 files, all within 2 levels of the reference); the desktop smoke test opens a run and checks DSA in the viewer

## 1.10.1
- **Linux AppImage:** one file that runs on most 64-bit distributions without installing (`chmod +x`, then open it)
- Computer app: toolbars switch to icons only when a window is too narrow for their labels (names stay in the tooltips), instead of being cut off
- Computer app, 3D VRT: opens with a preset suited to the study (bones for head, spine, and trauma; vessels for CTA; coronary for cardiac CT; all tissues otherwise) instead of the coronary preset, which showed almost nothing on non-cardiac scans; one notice on first use instead of two
- Computer app: no blinking text cursor in messages; dialog headings are no longer repeated in the window title
- The Android app is unchanged (version number only)

## 1.10.0
- **Insula for computers: Windows, macOS, and Linux**, with the phone app's features: library with albums and transfer log; import of files, ZIPs, study sets, folders, CDs and USB drives, download links, and PACS, plus drag and drop and opening `.dcm` files from the file manager; viewer with up to four linked viewports, Smart tools by study type, window presets, cine, comparison with priors, cross-references, every measurement tool and measurement shortcut, key images, Study quality, and DICOM tags; MPR (oblique, slabs, curved, saved reformats) and 3D VRT (Beta) with tissues, Pick, Cut, Clip, captures, and sessions; PACS profiles; settings, backup, and the guide
- Built for mouse and keyboard: wheel to scroll, right-drag to window, middle-drag to pan, Ctrl+wheel to zoom, right-click menus, and shortcuts for every tool (Help › Keyboard and mouse). Exports: copy to the clipboard, PNG, JPEG, key-image PDF, anonymized ZIP, study set
- Installers include their own Java runtime: Windows .msi (installs per user, no administrator rights) and portable .zip, macOS .dmg (Apple silicon and Intel), Linux .deb and portable .tar.gz. Not yet code-signed, so Windows and macOS ask for confirmation the first time (see README)
- Study sets, settings files, measurements, and 3D sessions are the same on phone and computer, so studies move between them with their measurements
- On a computer, 3D is drawn by the processor on all cores (a quick image while dragging, a sharp one on release); PACS passwords are encrypted with AES-GCM and a per-user key
- Code: the imaging, data, PACS, measurement, MPR, and 3D code is now a shared core (`core/src`) with no Android dependencies, used by both apps through a small `Platform` interface. No visible change in the Android app
- Tests: the suite runs against the shared core alone; JPEG Baseline is now verified too (55 of 55 reference files); a desktop smoke test drives the library, viewer, measurements, comparison, MPR, 3D, and dialogs; CI builds and smoke-tests the desktop app and makes installers on all three systems

## 1.9.2
- **3D VRT is labelled Beta** throughout (screen title, quick bar, menus, Smart tools, Guide), with a one-time notice explaining its limits, how to correct results, and how to report problems
- New app icon from the project's logo artwork: an adaptive icon (Android 8+) that launchers can shape without clipping, a monochrome layer for Android 13+ themed icons, and a rounded icon for Android 7
- The logo appears on the Welcome and About screens
- Brand assets in docs/assets: the logo as SVG (with and without background) and a 1280 x 640 GitHub social preview

## 1.9.1
- **Faster scrolling:** slices you scroll past are no longer decoded one by one before the one you stop on; only the slice on screen is decoded (a fast scroll through 30 uncached slices now decodes 1, not 30). Decoding the visible slice also runs at a higher priority than background prefetching
- **3D: CT table and cradles removed whatever their shape**, including curved head and body cradles and tables touching the skin: thin shells outside the body are removed by thickness, and dense material lying on the outer surface (cradles, tables, ECG leads) is recognized because body tissue is never dense at the skin surface
- Tests: curved cradle on a foam pad and touching the skin, with the body and thin internal vessels kept; fast-scroll decoding

## 1.9.0
- **Smart tools by study type:** recognizes cervical spine, CVJ, spine, brain, cardiac/coronary CTA, CTA, CTPA, trauma, neck, chest, and abdomen from the study and series descriptions, body part, protocol, and contrast. The Smart button in the quick bar offers suited window presets, MPR planes, MIP/MinIP/thin-MIP slabs, measurements, and 3D (for example 3D bone for spine and trauma)
- **Measurement shortcuts** with how-to guidance and commonly cited reference values (for guidance only): ADI, BDI, Chamberlain, McGregor, canal diameter, vertebral body height, Cobb, midline shift, and hematoma volume
- **New measurements:** point to line (perpendicular distance) and hematoma volume (ABC/2)
- **Window presets strip** whenever the brightness tool is on, in the viewer and MPR, chosen for the study type; more presets (posterior fossa, sinus, neck, spine, soft tissue, pulmonary embolism, blood/hematoma)
- **MPR:** three planes with axial on top is the default layout; Settings › MPR sets the layout, the 3D view style, and plane linking. A link button chooses whether tilting a line turns both other planes or only that one; a Reset button restores axial, coronal, and sagittal
- **3D tissue separation:** lungs are kept where a small field of view cuts through them (cardiac CT); the CT table and mattress are removed; heart isolation for cardiac CTA (automatic, undoable) keeps the heart, great vessels, coronaries, and myocardium and hides chest wall, spine, ribs, lungs, and pulmonary vessels
- **3D Cut:** an icon bar replaces the text menu; long-press an icon to see what it does
- **Study quality:** slice spacing and gaps, pixel size, voxel shape, compression, acquisition settings, and a measured noise estimate, with verdicts for MPR and 3D
- Viewer menu: Scroll, Brightness, and Measure removed (they are in the quick bar); Quick tools and Study quality added
- Clearer empty screens, progress bars with percentages, and plain-language error messages
- New app icon: stacked image slices with an axial brain, the front slice highlighted
- Home screen: swipe between Studies, Albums, and Transfers
- Smart tools: neutral action buttons that wrap onto new rows (no longer look like switched-on toggles); MR studies no longer offer CT windows or 3D skull
- Measurement shortcuts: the result bar updates while you edit the measurement, shows the hematoma volume once the slice count is entered, and closes if the measurement is deleted
- Tests: study-type recognition and profiles, presets, point-to-line geometry, Study Quality (noise estimate within 0.2 HU of the phantom), heart isolation, small field of view, table and mattress removal

## 1.8.0
- **3D VRT**, a separate mode (quick bar › 3D, a thumbnail's long-press menu, or MPR › Open in 3D VRT):
  - GPU ray casting with OpenGL ES 3.0 (volume as a half-float 3D texture, tissue classes as a label texture, per-class transfer functions), rendered at reduced resolution while dragging and sharpened on release
  - Automatic tissue separation for CT with thresholds measured from each scan: skin and fat, organs and soft tissue, vessels and heart chambers, bone, lungs, calcium, plus a Selection class. Bone is cortical bone plus what it encloses in cross-section, so vessels touching bone stay vessels; compact dense spots are calcium. MR and other scans use intensity bands
  - Manual refinement: per-class visibility, colour, opacity, and density range; rerun separation with your own thresholds; Pick (hide, show only, or move a structure to another class); Cut (remove, keep, or reclassify inside a drawn outline, through the full depth); clip box; undo
  - Presets (coronary CTA, vessels, bones, all tissues, lungs, vessel MIP, skin), VRT/MIP/MinIP/Surface modes, lighting, background, standard views, spin, orientation letters
  - Captures: save or share a PNG, add the image to the study (Secondary Capture), or add a 36-view rotation series
  - Sessions saved inside the study as DICOM (series "Insula 3D VRT states"), including the edited tissue map, so work continues across sessions and travels with study-set exports. Anonymized exports keep the session block
  - Quality tiers chosen from the phone's memory and graphics (High, Standard, Low, and Basic CPU mode for phones without OpenGL ES 3.0), with automatic fallback if the GPU runs out of memory, and in-app instructions
- Tests: tissue separation on a synthetic coronary CTA phantom (bone, vessels, lungs, soft tissue, aorta touching the spine, coronary with calcified plaque), edits and undo, session round trip, and the GPU shader compared pixel by pixel with the CPU renderer on Mesa

## 1.7.0
- **Smoother scrolling:** slices are decoded in the background, so the screen never waits. Several slices decode in parallel, and prefetching reads ahead in the scrolling direction (the whole series when it fits in memory)
- **Faster window/level:** redraws at most once per frame, spread across CPU cores, with a reduced preview while dragging on very large images
- **Faster MPR:** slices are decoded in parallel when the volume is built; planes render at half resolution while you drag, then at full quality
- **Gestures:** flick to glide through a series, a scrub bar along the right edge, and long-press for window presets
- **Quick bar:** Scroll, Window, Measure, Presets, Play, Compare, Layout, Link, Align, Reset, and More, one tap each. Study details moved to the patient name
- **Compare:** a prior or later study of the same patient side by side, with the best-matching series and linked scrolling across studies (lined up by stack centres, or by **Align** from the slices shown)
- **Remembered window settings** per series (Settings › Viewer › Remember window settings)
- **First use:** a welcome screen with the intended-use confirmation, a synthetic demo study (prior and current), an actionable empty home screen, and a one-time tips card in the viewer
- Settings: the header now only shows version and library information; About has its own row
- Guide: collapsible sections with item counts, Expand/Collapse all, and search that opens matching sections
- **Android 16:** targets API level 36, with edge-to-edge layout and predictive back on all supported versions (Android 7.0 and later)
- Tests for windowing, previews, concurrent loading, prefetch, demo generation, comparison alignment, and parallel MPR building

## 1.6.0
- New About page (Settings › About Insula, or tap the card at the top of Settings): version, disclaimer, links to the guides, source code, releases, issues, and privacy policy, licence texts, and developer contact
- Check for updates: asks GitHub for the latest release only when tapped, and offers the download
- The GNU GPL, NOTICE, and JJ2000 licence texts are bundled in the app, as the GPL requires for distributed copies
- Copy app and device info for bug reports; Report a problem warns never to attach patient images
- The first-launch disclaimer shows the installed version
- Releases can be published from a locally signed APK: the workflow checks the signing certificate and version before attaching it

## 1.5.1
- Licensed under the GNU GPL v3 or later, with an additional permission for the bundled JJ2000 decoder (see NOTICE). Source files carry SPDX licence headers
- About shows the copyright, licence, no-warranty notice, and a link to the source code. Settings has a new "Source code and license" row
- Documentation: user guide, intended use and limitations, privacy policy, DICOM conformance statement, verification report, architecture, and release checklist (docs/, publishable with GitHub Pages)
- Created DICOM files now carry the implementation version name INSULA_1_5
- Background worker threads no longer keep the process alive, which fixed test runs hanging on multi-core CI machines
- CI: 10-minute limit per test, 30-minute job limit, and a newer push cancels the older run

## 1.5.0
- JPEG 2000 decoding (lossless and lossy) through the bundled JJ2000 decoder, verified pixel-exact against OpenJPEG on lossless files
- PACS downloads 10–30× faster: whole series per request, three series in parallel, connection reuse, and parallel per-image fallback. Progress shows images, size, and speed
- Measurement tools open as a rail right under the viewport's pencil. The selection bar floats inside the viewport
- Loop speed slider from 1 to 60 fps in the viewer and Settings
- Redesigned Settings with grouped cards and explanations
- Home screen: removed the side menu that duplicated the tabs. Added PACS and Settings icons, tab counts, and tab explanations
- Versioned APK file names

## 1.4.1
- PACS: fixes HTTP 406 by trying the standard and plain JSON formats, detecting web pages, and retrying searches without optional parameters
- Test connection looks for the DICOMweb path automatically
- Clear explanations for sign-in, address, network, VPN, and certificate problems

## 1.4
- Icon toolbars. Long-press any icon to see its name
- Select, reshape, move, duplicate, and delete measurements, with undo
- Measurements and key images saved per image
- Labels kept clear of the overlay text
- Full Settings screen and a searchable Guide to every tool
- Export and import of settings (passphrase-protected passwords) and study sets (ZIP with measurements, key images, albums; optional anonymization)

## 1.3
- Full MPR: true patient-space planes (including gantry tilt), oblique and double-oblique, trilinear interpolation, and MIP/MinIP/average slabs
- Curved MPR, and a 3D view with MIP and shaded volume rendering
- Save reformats as a new DICOM series

## 1.2
- Multiple PACS profiles, one per institution, with username/password, token, or no sign-in
- Search all profiles at once, and test a connection before saving
- Credentials encrypted with the Android Keystore
- Studies remember their source institution

## 1.1.2
- Fixed a crash when opening the PACS screen

## 1.1.1
- Fixed the home screen layout that hid the study list

## 1.1
- Redesigned home screen (tabs, study cards, import sheet, albums, transfers) and viewer (series dropdown, thumbnail strip, tools drawer, six layouts, cross-references, teacher mode)

## 1.0
- First release: DICOM parser, decoders (uncompressed, RLE, JPEG Lossless, JPEG baseline), viewer with measurements, basic MPR, DICOMweb client, anonymized export, app lock
