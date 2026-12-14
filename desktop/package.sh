#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Makes an installer for the computer it runs on, with its own Java runtime, using jpackage (JDK 17+):
#   Windows: .msi (per-user install, no administrator rights needed) and a portable .zip
#   macOS:   .dmg
#   Linux:   .deb, an AppImage (needs appimagetool), and a portable .tar.gz
# Installers can't be cross-built: run this on each system (the GitHub Actions workflow does all three).
#   ./desktop/build.sh && ./desktop/package.sh
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION=${INSULA_VERSION:-$(cat desktop/VERSION)}
JAR=desktop/out/InsulaDICOMViewer-$VERSION.jar
[ -f "$JAR" ] || { echo "Run desktop/build.sh first."; exit 1; }
command -v jpackage >/dev/null || { echo "Missing jpackage: install a full JDK 17 or newer."; exit 1; }

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*|Windows*) OS=windows ;;
  Darwin) OS=mac ;;
  *) OS=linux ;;
esac
ARCH=$(uname -m); case "$ARCH" in x86_64|amd64) ARCH=x64 ;; arm64|aarch64) ARCH=arm64 ;; esac

IN=desktop/out/pkg-input DIST=desktop/out/dist WORK=desktop/out/pkg-work
rm -rf "$IN" "$DIST" "$WORK" && mkdir -p "$IN" "$DIST" "$WORK"
cp "$JAR" "$IN/InsulaDICOMViewer.jar"

# Only what the app uses: the desktop toolkit, secure connections for PACS (EC ciphers), every DICOM character set,
# and local date formats.
MODULES=java.base,java.desktop,java.logging,jdk.crypto.ec,jdk.charsets,jdk.localedata
FA="$WORK/dicom.properties"
printf 'extension=dcm\nmime-type=application/dicom\ndescription=DICOM image\n' > "$FA"

COMMON=(
  --name "Insula DICOM Viewer"
  --app-version "$VERSION"
  --vendor "Dr. Jemish Mayani"
  --copyright "Copyright (C) 2026 Dr. Jemish Mayani. GPL-3.0-or-later."
  --description "Free, open-source DICOM viewer: MPR, 3D, measurements, PACS. Not for primary diagnosis."
  --input "$IN" --main-jar InsulaDICOMViewer.jar --main-class com.insula.dicomviewer.DeskMain
  --add-modules "$MODULES"
  # bin/java stays in the runtime: the one-time GPU check for 3D runs in its own short process.
  --jlink-options "--strip-debug --no-man-pages --no-header-files"
  --java-options "-XX:MaxRAMPercentage=60 -Dfile.encoding=UTF-8 --enable-native-access=ALL-UNNAMED"
  --temp "$WORK/tmp"
)
# Installers also register .dcm files and are written to the output folder.
INST=(--file-associations "$FA" --dest "$DIST")


case $OS in
  windows)
    ICON=(--icon desktop/packaging/insula.ico)
    jpackage --type msi "${COMMON[@]}" "${INST[@]}" "${ICON[@]}" --license-file LICENSE \
      --win-per-user-install --win-menu --win-menu-group "Insula" --win-shortcut --win-shortcut-prompt \
      --win-upgrade-uuid 6f7e2c4a-1b8d-4f6e-9a3c-2d5b8e7f1a04
    mv "$DIST"/*.msi "$DIST/InsulaDICOMViewer-$VERSION-windows-$ARCH.msi"
    rm -rf "$WORK/tmp"
    # Setup .exe: the same installer, but the file itself shows the Insula icon (an .msi always shows Windows Installer's).
    jpackage --type exe "${COMMON[@]}" "${INST[@]}" "${ICON[@]}" --license-file LICENSE \
      --win-per-user-install --win-menu --win-menu-group "Insula" --win-shortcut --win-shortcut-prompt \
      --win-upgrade-uuid 6f7e2c4a-1b8d-4f6e-9a3c-2d5b8e7f1a04
    mv "$DIST"/*.exe "$DIST/InsulaDICOMViewer-$VERSION-windows-$ARCH-setup.exe"
    rm -rf "$WORK/tmp"
    jpackage --type app-image "${COMMON[@]}" "${ICON[@]}" --dest "$WORK/portable"
    (cd "$WORK/portable" && powershell -NoProfile -Command "Compress-Archive -Path 'Insula DICOM Viewer' -DestinationPath 'portable.zip'")
    mv "$WORK/portable/portable.zip" "$DIST/InsulaDICOMViewer-$VERSION-windows-$ARCH-portable.zip"
    ;;
  mac)
    jpackage --type dmg "${COMMON[@]}" "${INST[@]}" --icon desktop/packaging/insula.icns \
      --mac-package-identifier com.insula.dicomviewer --mac-package-name "Insula"
    mv "$DIST"/*.dmg "$DIST/InsulaDICOMViewer-$VERSION-macos-$ARCH.dmg"
    ;;
  linux)
    jpackage --type deb "${COMMON[@]}" "${INST[@]}" --icon desktop/packaging/insula.png --license-file LICENSE \
      --linux-package-name insula-dicom-viewer --linux-deb-maintainer "jemishmayani1403@gmail.com" \
      --linux-menu-group "Graphics;MedicalSoftware;Science;" --linux-app-category graphics --linux-shortcut
    mv "$DIST"/*.deb "$DIST/InsulaDICOMViewer-$VERSION-linux-$ARCH.deb"
    rm -rf "$WORK/tmp"
    jpackage --type app-image "${COMMON[@]}" --icon desktop/packaging/insula.png --dest "$WORK/portable"
    tar -C "$WORK/portable" -czf "$DIST/InsulaDICOMViewer-$VERSION-linux-$ARCH-portable.tar.gz" "Insula DICOM Viewer"
    # AppImage: one file that runs on most distributions without installing. Needs appimagetool
    # (set APPIMAGETOOL to its path; CI downloads it). The AppDir is made either way, for testing.
    APPDIR="$WORK/Insula.AppDir"
    rm -rf "$APPDIR" && mkdir -p "$APPDIR/usr/share/applications" "$APPDIR/usr/share/icons/hicolor/512x512/apps"
    cp -a "$WORK/portable/Insula DICOM Viewer" "$APPDIR/insula"
    cat > "$APPDIR/AppRun" <<'RUN'
#!/bin/sh
HERE="$(dirname "$(readlink -f "$0")")"
exec "$HERE/insula/bin/Insula DICOM Viewer" "$@"
RUN
    chmod +x "$APPDIR/AppRun"
    cp desktop/packaging/insula.png "$APPDIR/insula-dicom-viewer.png"
    cp desktop/packaging/insula.png "$APPDIR/usr/share/icons/hicolor/512x512/apps/insula-dicom-viewer.png"
    cat > "$APPDIR/insula-dicom-viewer.desktop" <<DESK
[Desktop Entry]
Type=Application
Name=Insula DICOM Viewer
Comment=Free, open-source DICOM viewer. Not for primary diagnosis.
Exec=AppRun %U
Icon=insula-dicom-viewer
Categories=Graphics;MedicalSoftware;Science;
MimeType=application/dicom;x-scheme-handler/insula;
Terminal=false
X-AppImage-Version=$VERSION
DESK
    cp "$APPDIR/insula-dicom-viewer.desktop" "$APPDIR/usr/share/applications/"
    if [ -n "${APPIMAGETOOL:-}" ]; then
      AIARCH=$([ "$ARCH" = arm64 ] && echo aarch64 || echo x86_64)
      ARCH=$AIARCH "$APPIMAGETOOL" --appimage-extract-and-run --no-appstream "$APPDIR" "$DIST/InsulaDICOMViewer-$VERSION-linux-$ARCH.AppImage"
      chmod +x "$DIST/InsulaDICOMViewer-$VERSION-linux-$ARCH.AppImage"
    else
      echo "APPIMAGETOOL not set: AppDir made at $APPDIR, no .AppImage"
    fi
    ;;
esac
# The plain JAR runs anywhere with Java 17+ installed: java -jar InsulaDICOMViewer-<version>.jar
cp "$JAR" "$DIST/"
(cd "$DIST" && ls -la)
echo "PACKAGE OK ($OS $ARCH)"
