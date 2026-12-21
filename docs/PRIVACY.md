# Privacy policy

*Insula DICOM Viewer for Android, Windows, macOS, and Linux. Effective 29 September 2026 (updated for version 1.6.0: optional update check; version 1.10.0: computer app; version 1.22.0: hospital sign-in and certificates; 21 December 2026: screenshot blocking on by default, temporary export copies, the computer's error log and data folder).*

Insula is designed so that your images stay on your device. This policy explains what the app does with data and what it does not do. It applies to the phone app and the computer app; the section *On a computer* describes where they differ.

## The short version

- The developer **does not receive** your images, patient details, measurements, or settings.
- There are **no accounts, ads, analytics, tracking, or crash reporting**.
- The app connects only to servers **you** choose: the PACS servers you configure, the download links you enter, and GitHub when you tap **Check for updates**.

## Data the app processes on your device

| Data | Where it is kept | Leaves the phone? |
|---|---|---|
| DICOM images you import or download, including patient and study details inside them | App-private storage | Only if you share or export them |
| Measurements, annotations, key-image marks, albums, transfer history | App-private storage | Only inside a study set or settings file you export |
| PACS profiles (server address, username) | App-private storage | Only inside a settings file you export |
| PACS passwords and access tokens | Encrypted with a key held in the Android Keystore | Only if you export settings *and* choose to include them, protected by a passphrase you set |
| Hospital sign-in (refresh token from the hospital's sign-in server) | Encrypted with a key held in the Android Keystore | Never: each device signs in itself |
| Client certificates and their passwords | Encrypted with a key held in the Android Keystore | Only in a settings file with a passphrase you set |
| Preferences (lock, teacher mode, loop speed) | App-private storage | Only inside a settings file you export |
| Temporary copies made while exporting or sharing | App-private cache | Deleted when the export finishes or is cancelled; any left over (for example after the app was closed mid-export) are deleted the next time the app starts |

App-private storage is inaccessible to other apps and is encrypted by Android on modern devices. The app opts out of Android cloud backup (`allowBackup="false"`), so its data is not copied to your Google account. Uninstalling the app deletes all of it.

## Network connections

The app uses the internet permission only to:

- search and download studies from PACS servers you have added as profiles
- download files from links you enter or open with the app
- check for a newer version when you tap **Check for updates** in About. The app asks GitHub's public API (`api.github.com`) for the latest release of this project. GitHub receives the request like any web visit (including your IP address) under [GitHub's privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement); the app sends no personal data or images. It never checks automatically

These connections go directly from your phone to that server; the developer does not operate them or see their traffic. Plain `http://` addresses are unencrypted, and the app warns you when you save one.

## Sharing and export

Images, PDFs, ZIP archives, study sets, and settings files leave the app only when you choose Share or Save, through Android's standard share sheet and file picker. Where they go next is controlled by you and the app you pick. You can hide patient details in exported images (Settings › Hide patient details in exports), and you can export anonymized copies, de-identified with the DICOM PS3.15 Basic Profile (identifiers removed, new UIDs, dates moved). Anonymization does not remove text burned into image pixels, apart from the area outside the scan on uncompressed ultrasound images.

## Permissions

| Permission | Why |
|---|---|
| Internet | PACS search and download, downloads from links you provide, and Check for updates |

Files are opened through Android's file picker, which grants access only to what you select. The app does not request access to storage, camera, location, contacts, or the microphone.

## Children

The app is not directed at children and does not knowingly collect data from anyone.

## Your rights

Because the developer does not collect or hold your personal data, there is nothing for us to access, correct, or delete on our side. You control all data in the app and can delete it at any time: delete individual studies, use Settings › Delete all studies (which also removes annotations, the transfer log, received files and temporary export copies), or uninstall the app.

If you handle other people's medical images, you may have your own obligations under data-protection law, such as India's Digital Personal Data Protection Act, 2023, the GDPR, or HIPAA. Use app lock, screenshot blocking (on by default on the phone), and anonymized export to help meet them.

## Changes to this policy

Changes are published in this file in the source repository, and the effective date above is updated. If a future version ever starts collecting data, this policy will say so before that version is released.

## Contact

Questions about privacy: open an issue at <https://github.com/jemishmayani/Insula-DICOM-Viewer/issues> (never attach patient images), or email jemishmayani1403@gmail.com.

## On a computer (Windows, macOS, Linux)

The computer app follows the same rules: no accounts, analytics, advertising, or tracking, and network connections only to PACS servers you add, links you enter, and GitHub when you click Check for updates. The differences are where data is kept:

| Data | Where it is kept |
|---|---|
| Studies, measurements, annotations, key images, preferences, albums, transfer log | Your user account's application data folder: `%LOCALAPPDATA%\Insula` (Windows; installs that already used `%APPDATA%\Insula` keep it), `~/Library/Application Support/Insula` (macOS), or `~/.local/share/insula` (Linux) |
| PACS passwords and access tokens, hospital sign-ins, client certificates | In the same folder, encrypted with AES-GCM using a random key in `secret.key`, which only your user account can read |
| Exports | Only where you choose to save them in the save dialog, or the clipboard when you choose Copy. A temporary copy made while exporting is deleted when the export finishes, and any left over are deleted the next time the app starts |
| Error log | `logs/insula.log` in the same folder, under 1 MB: the kind of error and where in the program it happened, never file names or patient details. It stays on the computer; About Insula › Error log opens it so you can attach it to a report if you choose |
| Insula run from a patient disc or a portable folder | A temporary folder, deleted when the app closes, so nothing is left on the computer it runs on |

Other people who can sign in to your computer account, and administrators, can read this folder, so protect it with your computer's disk encryption (BitLocker, FileVault, or LUKS) and a screen lock. Uninstalling the app does not delete this folder; delete it yourself (Settings › Storage shows where it is) or use Settings › Delete all studies first. Files are opened only when you choose them in an open dialog, drop them onto the window, or open them with Insula from your file manager.

