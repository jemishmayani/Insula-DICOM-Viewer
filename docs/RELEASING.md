# Releasing

## Versioning

Versions follow `MAJOR.MINOR.PATCH`. For each release:

1. Update `android:versionCode` (+1) and `android:versionName` in `AndroidManifest.xml`.
2. Add an entry to `CHANGELOG.md`.
3. Update the version line at the top of each document in `docs/` if its content changed.

## Building a signed APK

```bash
export INSULA_KEYSTORE=/path/to/release.jks
export INSULA_KEYSTORE_PASS='…'
export INSULA_KEY_ALIAS=insula
./build.sh
tests/run_tests.sh
```

The APK is written to `out/InsulaDICOMViewer-v<version>.apk`. Never commit the keystore.

## Publishing on GitHub

There are two ways. Both run the full test suite before anything is published, and both produce releases that install over earlier versions.

### A. Signed locally (no secrets needed)

1. Build and sign locally with your release key (see above).
2. Commit the APK to the `release-binaries` branch as `InsulaDICOMViewer-v<version>.apk`, with optional release notes in `notes/v<version>.md`.
3. Push the tag, for example `git tag v1.6.0 && git push origin v1.6.0`.

The `publish-prebuilt` job checks that the APK is signed with the certificate in `.github/release-signing-cert.sha256` and that its version matches the tag. It then creates the release with the notes and the APK's SHA-256 checksum. It also attaches `SHA256SUMS-android.txt`, which the in-app updater requires (see [UPDATE_SIGNING.md](UPDATE_SIGNING.md); the `sign-checksums` job adds a signed `SHA256SUMS.txt` once the update-signing key is set up).

### B. Signed by GitHub Actions


With the repository secrets `INSULA_KEYSTORE_BASE64`, `INSULA_KEYSTORE_PASS`, and `INSULA_KEY_ALIAS` set:

```bash
git tag v1.6.0
git push origin v1.6.0
```

GitHub Actions builds, tests, signs, and attaches the APK and `SHA256SUMS-android.txt` to a GitHub Release. The release notes come from `notes/v<version>.md` on the `release-binaries` branch if it exists, otherwise from the version's section in `CHANGELOG.md`. On every push, the build checks that the APK is signed with the certificate in `.github/release-signing-cert.sha256` (and, for a tag, that its version matches), so a wrong key in the secrets fails on `main` before a release is made. No APK is needed on `release-binaries`. Without the secrets, the APK is only available as a workflow artifact, signed with a temporary debug key.

## Desktop installers

`desktop/VERSION` must equal the tag's version (CI checks it). On every push, the `desktop` job builds the JAR, runs the smoke test on Linux, and makes installers on Windows (.msi and portable .zip), macOS (Apple silicon and Intel .dmg), and Linux (.deb, .AppImage, and portable .tar.gz). For a version tag, each system's job attaches its own installers and a `SHA256SUMS-desktop-<system>.txt` to the release as soon as they are built (once `publish-prebuilt` has created the release), so a queued runner (Apple-silicon Macs often wait) delays only its own files.

The installers aren't code-signed. Signing removes the SmartScreen and Gatekeeper warnings: Windows needs a code-signing certificate (passed to WiX/signtool), macOS an Apple Developer ID and notarization (`jpackage --mac-sign` plus `notarytool`). Both can be added to `desktop/package.sh` with repository secrets.

## Every release

- [ ] Version in `desktop/VERSION` and `AndroidManifest.xml` (`versionCode` + 1).
- [ ] `CHANGELOG.md`, README, USER_GUIDE (and the in-app guides `GuideActivity` / `DeskGuide`), VALIDATION, ARCHITECTURE updated. `tests/run_tests.sh` fails if a document's version line differs from `desktop/VERSION`.
- [ ] `tests/run_tests.sh` and `desktop/tests/smoke.sh` pass.
- [ ] Release notes in `release-binaries/notes/vX.Y.Z.md`.

## Before a public release

- [ ] Create a new release key with a strong password (the current key's password has been shared), and keep two offline backups.
- [ ] Recreate the repository if earlier commits must not stay public.
- [ ] Enable GitHub Pages (Settings › Pages › Branch `main`, folder `/docs`) so the privacy policy has a public URL.
- [ ] Register as a verified Android developer. Google's developer verification applies to sideloaded apps in some countries from 30 September 2026 and globally from 2027.
- [ ] Check the name "Insula" for trademark conflicts.

## Google Play (not yet ready)

| Requirement | Status |
|---|---|
| Target API level 36 (required for new apps and updates since 31 August 2026) | **Done in 1.7.0.** See [PLAY_COMPLIANCE.md](PLAY_COMPLIANCE.md) |
| Play build without self-update | `./build.sh --play` makes `-play.apk` without `REQUEST_INSTALL_PACKAGES`; About then sends people to the Play listing for updates |
| Compile check against API 36 | **By hand before each Play release:** compile `src/` and `core/src/` against the Android 16 platform jar from Google's SDK and fix anything removed. The Ubuntu build tools only have API 23, so CI cannot do this |
| Foreground service type, data extraction rules, network security configuration | **To do.** Each needs the newer platform to build; see [PLAY_COMPLIANCE.md](PLAY_COMPLIANCE.md) |
| Android App Bundle (.aab) | **To do.** The build currently produces an APK |
| Play App Signing | Enrol when creating the app |
| Privacy policy URL | `docs/PRIVACY.md` via GitHub Pages |
| Health apps declaration | Declare medical functionality; not a regulated medical device; in-app disclaimer present |
| Data safety form | No data collected or shared. Encryption: data stays on the device; network traffic uses HTTPS where the server supports it |
| Store listing | Describe your own features; don't compare with or name other apps; use anonymized screenshots only |
