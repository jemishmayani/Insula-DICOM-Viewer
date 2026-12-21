# DICOM conformance statement

*Insula DICOM Viewer 1.22.0. Last updated 16 December 2026.*

This statement follows the spirit of DICOM PS3.2. It describes which DICOM objects, encodings, and services Insula supports.

## 1. Overview

| Function | Support |
|---|---|
| Read DICOM files (PS3.10) from storage, folders, ZIP archives, and links | Yes |
| Retrieve from PACS over DICOMweb (QIDO-RS search, WADO-RS retrieve) | Yes, as a client |
| Create DICOM objects | Yes: derived MPR image series |
| Traditional DICOM networking (DIMSE: C-ECHO, C-FIND, C-MOVE, C-GET, C-STORE) | Yes, plain or over TLS (section 6.1) |
| DICOMweb STOW-RS (store to PACS) | Yes, as a client |
| UPS-RS | No |
| DICOMDIR | Written for CD/USB export; when reading, the referenced files are imported by scanning the folder |

**Implementation identity** (in File Meta Information of created objects):

| Attribute | Value |
|---|---|
| Implementation Class UID (0002,0012) | 2.25.182406418203495711231137284109815413937 |
| Implementation Version Name (0002,0013) | INSULA_1_5 |

## 2. Media storage

Insula reads files with or without a PS3.10 preamble and File Meta Information. Files without a Transfer Syntax UID are treated as Explicit or Implicit VR Little Endian by inspecting the first element.

### 2.1 Transfer syntaxes read

| Transfer syntax | UID | Supported |
|---|---|---|
| Implicit VR Little Endian | 1.2.840.10008.1.2 | Yes |
| Explicit VR Little Endian | 1.2.840.10008.1.2.1 | Yes |
| Deflated Explicit VR Little Endian | 1.2.840.10008.1.2.1.99 | Yes |
| Explicit VR Big Endian (retired) | 1.2.840.10008.1.2.2 | Yes |
| RLE Lossless | 1.2.840.10008.1.2.5 | Yes |
| JPEG Baseline (Process 1) | 1.2.840.10008.1.2.4.50 | Yes (8-bit, via the platform's decoder: Android BitmapFactory or Java ImageIO; Insula's own decoder if the platform's fails) |
| JPEG Extended (Process 2 & 4) | 1.2.840.10008.1.2.4.51 | Yes (8- and 12-bit, sequential Huffman, Insula's own decoder) |
| JPEG Lossless, Non-Hierarchical (Process 14) | 1.2.840.10008.1.2.4.57 | Yes |
| JPEG Lossless, First-Order Prediction (Process 14, SV1) | 1.2.840.10008.1.2.4.70 | Yes |
| JPEG-LS Lossless / Near-Lossless | 1.2.840.10008.1.2.4.80 / .81 | Yes (own decoder, 1.14.0; 2–16 bits, grey and colour, all interleave modes) |
| JPEG 2000 Image Compression (Lossless Only) | 1.2.840.10008.1.2.4.90 | Yes (JJ2000) |
| JPEG 2000 Image Compression | 1.2.840.10008.1.2.4.91 | Yes (JJ2000) |
| JPEG 2000 Part 2 Multi-component | 1.2.840.10008.1.2.4.92 / .93 | Not supported (Part 1 codestreams may decode) |
| High-Throughput JPEG 2000 (Lossless, Lossless RPCL, lossy) | 1.2.840.10008.1.2.4.201 / .202 / .203 | Yes (JJ2000 with an HT block decoder ported from OpenJPH) |
| MPEG-2, MPEG-4 (H.264), HEVC video | 1.2.840.10008.1.2.4.100–.108 | Played: on the computer through ffmpeg when it is installed, on the phone through its own video decoder (Beta) |

### 2.2 Image pixel module support

| Feature | Support |
|---|---|
| Photometric Interpretation | MONOCHROME1, MONOCHROME2, RGB, PALETTE COLOR, YBR_FULL, YBR_FULL_422 (uncompressed and in JPEG), YBR_ICT and YBR_RCT (JPEG 2000) |
| Bits Allocated | 1, 8, 16, 32 |
| Pixel Representation | Unsigned and signed (two's complement), with Bits Stored masking and sign extension |
| Samples per Pixel / Planar Configuration | 1 or 3 / 0 or 1 |
| Multi-frame | Yes, including frames without a Basic Offset Table |
| Enhanced multi-frame (functional groups) | Per-frame and shared: Plane Position, Plane Orientation, Pixel Measures, Pixel Value Transformation, Frame VOI LUT |
| Rescale Slope / Intercept | Applied; values shown in HU for CT |
| Window Center / Width | First value pair used as the default; every pair is offered with its explanation (From the file) |
| VOI LUT Function | LINEAR, LINEAR_EXACT, SIGMOID |
| Modality LUT Sequence | Applied in place of Rescale Slope / Intercept, for display, values, measurements and DSA |
| VOI LUT Sequence (also per frame) | Applied; shown by default when the file has no window, and selectable from From the file |
| Presentation LUT Shape | IDENTITY and INVERSE (inverts once, also with MONOCHROME1) |
| Overlay planes (60xx), presentation states | Not applied |
| Mask Subtraction Sequence (0028,6100) | Read for DSA: Mask Operation AVG_SUB (Mask Frame Numbers, averaged) and TID / REV_TID (TID Offset), Mask Sub-pixel Shift. Applicable Frame Range and Contrast Frame Averaging are not applied |
| Pixel Intensity Relationship (0028,1040) | LIN: DSA subtracts logarithms; LOG, DISP or absent: plain subtraction (the user can switch) |
| Recommended Viewing Mode (0028,1090) | SUB: the run opens subtracted |
| Frame Time (0018,1063), Frame Time Vector (0018,1065) | Cine plays at the recorded speed, frame by frame when the vector is present |

### 2.3 Specific character sets

ISO_IR 100, 101, 109, 110, 148 and 203 (Latin), ISO_IR 192 (UTF-8), GB18030 / GBK, ISO_IR 144 (Cyrillic), ISO_IR 127 (Arabic), ISO_IR 126 (Greek), ISO_IR 138 (Hebrew), ISO_IR 166 (Thai), and ISO_IR 13 (Japanese katakana). With ISO 2022 code extensions: ISO 2022 IR 87 and IR 159 (Japanese kanji, with or without IR 13), ISO 2022 IR 149 (Korean), and ISO 2022 IR 58 (Chinese). Decoding is checked against pydicom's character set sample files. Terms not listed are read as Latin-1.

### 2.4 Non-image objects

Objects without pixel data (structured reports, presentation states, RT objects, encapsulated documents) are imported and listed. Their attributes can be read in the DICOM tag browser; they are not rendered.

## 3. DICOMweb client

Insula connects to user-configured servers ("PACS profiles") over HTTPS, or plain HTTP with a warning.

**Authentication:** HTTP Basic (username and password), Bearer token, OAuth 2.0 / OpenID Connect (below), or none. Credentials are encrypted with the Android Keystore on the phone and AES-GCM with a per-user key on the computer.

**OAuth 2.0 / OpenID Connect** (native app, RFC 8252): authorization code flow with PKCE S256 (RFC 7636) as a public client, no client secret. Endpoints come from `{issuer}/.well-known/openid-configuration`, or RFC 8414 metadata. The sign-in page opens in the system browser; the redirect is `http://127.0.0.1:{port}/callback` on the computer (any free port) and `com.insula.dicomviewer:/oauth2redirect` on Android. The state parameter is checked. The access token is sent as `Authorization: Bearer`; it is renewed with the refresh token 30 seconds before it expires, and once after an HTTP 401. Rotated refresh tokens replace the stored one; `invalid_grant` ends the sign-in. Default scope `openid profile offline_access`. The ID token is read only to show the account name, not verified or used for any decision.

**TLS:** the platform's TLS (system trust store), plus per profile an extra CA certificate list (PEM or DER) trusted in addition to the system's, and a client certificate (PKCS#12) for mutual TLS. These apply to DICOMweb and to the sign-in server.

### 3.1 QIDO-RS (search)

| Request | Use |
|---|---|
| `GET {base}/studies` | Study search |
| `GET {base}/studies/{study}/series` | Series list before download |
| `GET {base}/studies/{study}/series/{series}/instances` | Instance list, for progress and fallback retrieval |

Study search parameters: `PatientName` (with `*` wildcards; a trailing `*` is added to plain names), `PatientID`, `StudyDate` (single date or range), `ModalitiesInStudy`, `limit=100`, `fuzzymatching=true` when a name is given, and `includefield` for 0008,1030, 0008,0061, 0020,1206, and 0020,1208. If the server answers HTTP 400, the search is retried with only the filters.

**Accept:** `application/dicom+json` first, then `application/json`, then a weighted wildcard, if the server answers 406 or 415. HTML responses are reported as "a web page, not DICOMweb".

### 3.2 WADO-RS (retrieve)

| Request | Use |
|---|---|
| `GET {base}/studies/{study}/series/{series}` | Primary: whole series in one multipart response, streamed |
| `GET {base}/studies/{study}/series/{series}/instances/{instance}` | Fallback when series retrieval is refused, 4 requests in parallel |

**Accept:** `multipart/related; type="application/dicom"; transfer-syntax=*`, falling back to `multipart/related; type="application/dicom"` on 400, 406, or 415. Up to 3 series are retrieved in parallel, and connections are reused (HTTP keep-alive). Non-multipart `application/dicom` responses are also accepted.

### 3.3 Path discovery

If a profile's address is not a DICOMweb root, Test connection tries common roots on the same host: `/dicom-web`, `/dicomweb`, `/dicomWeb`, `/wado-rs`, `/rs`, `/dcm4chee-arc/aets/DCM4CHEE/rs`, `/orthanc/dicom-web`, `/pacs/dicom-web`, `/api/dicom-web`, `/DICOMweb`.

## 4. Created objects: saved MPR series

"Save planes as a new series" (MPR) creates one instance per reformatted slice.

| Item | Value |
|---|---|
| SOP Class | CT Image Storage (1.2.840.10008.5.1.4.1.1.2) for CT sources; MR Image Storage (1.2.840.10008.5.1.4.1.1.4) for MR; otherwise Secondary Capture Image Storage (1.2.840.10008.5.1.4.1.1.7) |
| Transfer syntax | Explicit VR Little Endian |
| New UIDs | SOP Instance UID and Series Instance UID, generated as 2.25 UUID-derived UIDs |
| Copied from source | Patient Name, ID, Birth Date, Sex, Age; Study Instance UID, Date, Time, ID, Description; Accession Number; Referring Physician; Institution; Frame of Reference UID; Specific Character Set; Modality |
| Image Type | DERIVED\SECONDARY\MPR |
| Series Description | For example "MPR Coronal 3mm MIP 10mm" |
| Geometry | Image Position (Patient), Image Orientation (Patient), Pixel Spacing, Slice Thickness, Slice Location |
| Pixel data | 16-bit signed (Bits Stored 16), MONOCHROME2, Rescale Slope 1, Intercept 0 (values already in modality units; Rescale Type HU for CT), Window Center/Width from the view |

Saved series are stored in the local library as part of the same study. Insula does not send them to a PACS.

### 4.1 3D VRT sessions and captures

| Object | SOP Class | Series | Content |
|---|---|---|---|
| Saved session | Raw Data Storage (1.2.840.10008.5.1.4.1.1.66) | "Insula 3D VRT states", Series Number 9901, one series per study (UID derived from the Study Instance UID) | Private creator (0071,0010) = `INSULA_VRT`; (0071,1001) OB: session settings as UTF-8 JSON; (0071,1002) OB: tissue map, one byte per voxel, deflate-compressed; (0071,1003) LO: Series Instance UID of the source series |
| Capture | Secondary Capture Image Storage (1.2.840.10008.5.1.4.1.1.7) | "Insula 3D VRT captures", Series Number 9902 | 8-bit RGB, Conversion Type WSD, Image Type DERIVED\\SECONDARY\\VOLUME_RENDERING, Burned In Annotation NO |
| Rotation series | Secondary Capture Image Storage | "3D VRT rotation (36 views)", Series Number 9903, new UID each time | 36 RGB images 10° apart |

All copy the patient and study attributes of the source series, with Content Date and Time of creation, so they file into the same study. Other viewers ignore the private session data and display the captures normally. Anonymized export keeps the `INSULA_VRT` private block (settings and a tissue map, no patient data), remaps its series reference, and removes all other private elements.

**Demo study.** The optional demo creates two synthetic CT Image Storage studies (patient ID `INSULA-DEMO`, institution "Insula demo (synthetic data)") with fixed UIDs under `2.25.3301…`, so creating it again adds no duplicates.

## 5. Anonymized export

Anonymized ZIP export, anonymized study sets, and anonymized CD/USB file-sets (Export to CD or USB › Remove patient names and IDs) apply the DICOM PS3.15 Annex E **Basic Application Level Confidentiality Profile** (Table E.1-1) with the **Retain Longitudinal Temporal Information with Modified Dates** and **Retain Patient Characteristics** options and a limited form of the **Clean Descriptors** option. Each file is re-encoded in its original transfer syntax (Deflated Explicit VR Little Endian becomes Explicit VR Little Endian) with a new File Meta Information group. Pixel data, including encapsulated (compressed) frames, is copied unchanged except as noted for ultrasound.

- **Replaced (D):** Patient's Name → "ANONYMOUS", Patient ID → "ANON". A second patient in the same export becomes "ANONYMOUS^2" / "ANON2", and so on.
- **UIDs (U):** Study, Series, SOP Instance, Frame of Reference, referenced SOP Instance, and all other instance UIDs are replaced with new `2.25.` UIDs. The mapping is the same for every file in one export, so series group and references (for example Referenced SOP Instance UID in a presentation state or a 3D state) still resolve; a new export gets new UIDs. Class and transfer syntax UIDs, and other DICOM-defined UIDs (`1.2.840.10008.…`), are kept.
- **Dates (Retain Longitudinal Temporal Information with Modified Dates):** every DA and DT value is moved back by one random offset (1 to 10 years) chosen per export, so intervals between studies stay right. DT values keep their time of day and offset. Times (TM) are kept. Patient's Birth Date is emptied.
- **Patient characteristics kept:** Patient's Sex, Age, Size, Weight, and body measurements (Patient's Body Mass Index and related values). Ethnic group, smoking, pregnancy, and medical history attributes are removed.
- **Descriptions:** Study Description, Series Description, and Protocol Name are kept only if they contain none of the patient's name parts, IDs, accession number, institution name, study ID, or anything that looks like a date; otherwise they are removed.
- **Removed (X) or emptied (Z):** the other attributes of Table E.1-1, including Other Patient IDs and Names, Patient's Address, telephone numbers, Ethnic Group, Additional Patient History, Patient Comments, Accession Number, Study ID, Institution Name, Address and Department, all physician, operator, and observer names, Station Name, Device Serial Number, request and procedure step attributes, Image and Study Comments, Content Sequence (structured report content), Icon Image Sequence, digital signatures, text and graphic annotations, and RT plan and structure set labels.
- **Generic rules:** any other Person Name (PN) is emptied; any other UI value is remapped; free-text LT, ST, UT, UR, and AE values are removed; curves (50xx), overlays (60xx), and group 4008 are removed; nested sequences, including sequences encoded as UN in Implicit VR files, are processed with the same rules.
- **Unknown attributes:** public attributes that are not in the DICOM data dictionary (PS3.6, about 5,000 entries built into the app), including those read as UN from Implicit VR files, are removed, since their content can't be checked.
- **Private tags:** all private elements are removed, except Insula's own `INSULA_VRT` block (3D settings and a tissue map, no patient data), whose series reference and time stamp are de-identified like the rest.
- **Burned In Annotation (0028,0301):** kept. Images that declare YES, and ultrasound, screen capture, document, and photo images, are flagged before export, and the user can leave them out.
- **Ultrasound:** for uncompressed ultrasound images with Sequence of Ultrasound Regions (0018,6011), every pixel outside the regions is set to black, where devices usually draw names and dates.
- **Anonymized study sets:** besides the images, the set's own text is cleared: the set is named "Anonymized study set", albums become "Album 1", "Album 2" and so on, and free text typed into annotations is removed (shapes and measurements stay).
- **Recorded:** Patient Identity Removed (0012,0062) = YES, De-identification Method (0012,0063), De-identification Method Code Sequence (0012,0064) with code 113100 and the options used (113107, 113108), with the description rule spelled out in the method text, and Longitudinal Temporal Information Modified (0028,0303) = MODIFIED.

Not covered: text burned into the pixels of compressed images, or of any image other than ultrasound with defined regions; identifying features in the image itself (for example a face in a head CT volume). Files that aren't valid DICOM are left out of the export.

## 6. Security

- Studies are stored in app-private storage (encrypted by Android on modern devices), with Android cloud backup disabled.
- App lock uses the device credential (PIN, pattern, password, or biometrics).
- Screenshots and screen recording are blocked by default on the phone (Settings › Block screenshots), including in dialogs that show patient details.
- The computer's always-on receiver can be limited to listed AE titles or IP addresses (Settings › PACS › Accept images only from); other callers are rejected (A-ASSOCIATE-RJ, reason 3). It takes at most 8 connections at a time, and refuses PDUs over 16 MB and objects larger than the app can hold in memory.
- No audit trail (ATNA) is provided.

### 6.1 DICOM over TLS (PS3.15 Annex B, The Basic TLS Secure Transport Connection Profile)

| Item | Support |
|---|---|
| Address | `dicoms://AE@host:port`; port 2762 when none is given |
| Protocol | TLS 1.2 and 1.3 only; cipher suites are the platform's defaults |
| Server authentication | Certificate chain to the system trust store or to the profile's CA certificates, and host name check against the subject alternative names (DNS and IP; a wildcard covers only the left-most label; the common name only when there are no alternative names) |
| Client authentication | Optional PKCS#12 client certificate per profile |
| As SCU | C-ECHO, C-FIND, C-GET, C-MOVE, C-STORE over TLS |
| As SCP (C-MOVE destination) | A TLS listener started for the retrieve on the profile's receive port, using the client certificate as its server certificate and requiring the PACS's client certificate (checked against the same trust) |

The always-on receiver in the computer's settings accepts plain connections only.
