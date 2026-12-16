# How the in-app updater checks downloads

When you tap **Download and install**, Insula downloads the installer (or APK) from the latest GitHub release and installs it only if its SHA-256 matches a checksum published with that release. A download with no checksum, a wrong checksum, a checksum list that can't be read, or a link outside Insula's GitHub releases is refused, and the app explains why and offers the release page instead. Downloads are only accepted over https from github.com and GitHub's own download servers.

## Two levels

1. **Checksums (now).** CI attaches `SHA256SUMS-android.txt` (APK) and `SHA256SUMS-desktop-<system>.txt` (computer installers) to every release. The updater requires the file it downloaded to be listed there, by its exact name, with a matching hash. This stops broken, truncated or swapped downloads, but anyone who could replace files on the release could replace the checksum list too.
2. **Signed checksums (once you set up a key).** The `sign-checksums` job writes one combined `SHA256SUMS.txt`, with hashes taken from the build artifacts, and signs it (`SHA256SUMS.txt.sig`) with a key held in a repository secret. The app pins the matching public key, and from then on installs nothing without a valid signature. This needs no paid certificate: it is an ordinary ECDSA P-256 key that you make yourself.

Code signing for Windows and notarization for macOS (which remove the operating systems' own warnings) are separate and need paid certificates; this doesn't replace them.

## Setting up the signing key (one time)

1. On your own computer, in a folder outside the repository, run:

   ```
   path/to/Insula-DICOM-Viewer/.github/make-update-key.sh
   ```

   It writes `insula-update-signing-key.pem` and prints a line with the public key.
2. Keep two offline backups of `insula-update-signing-key.pem`. **Never commit it.** If it is lost, apps that pin it can't install updates by themselves any more; people would have to download one release by hand.
3. In GitHub: **Settings › Secrets and variables › Actions › New repository secret**, name `INSULA_UPDATE_SIGNING_KEY`, value: the whole file including the `BEGIN` and `END` lines.
4. Paste the printed line into `UPDATE_KEYS` in `core/src/com/insula/dicomviewer/Updates.java`, between the `update-keys-begin` and `update-keys-end` markers, and commit.
5. Release as usual. For the version tag, the `sign-checksums` job runs after the APK and desktop jobs and attaches `SHA256SUMS.txt` and `SHA256SUMS.txt.sig`.

Add the secret no later than the release that pins the key: copies that update to it will refuse any later release that isn't signed. The job fails loudly if `Updates.java` pins a key but the secret is missing, or if the secret's key isn't one that is pinned.

## Changing the key later

Add the new public key to `UPDATE_KEYS` next to the old one and release that version (still signed with the old key). Once most people have it, put the new private key in the secret and remove the old public key in a later release.

## Notes

- Copies installed before this change still use the old updater for their next update; the checks apply from the update after that.
- If a release's macOS or Windows job fails, its files aren't in the signed list, and those computers are told to download from the release page.
- On Android, the system installer also refuses an APK signed with a different key than the installed app, which is a second, independent check.
