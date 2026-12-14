#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Builds the desktop app (Windows, macOS, Linux) as one runnable JAR from the shared core and the desktop sources.
# Needs only a JDK 17 or newer (and Python 3 to regenerate the icons). No third-party libraries are downloaded.
#   ./desktop/build.sh            -> desktop/out/InsulaDICOMViewer-<version>.jar
#   java -jar desktop/out/InsulaDICOMViewer-<version>.jar
# Installers (.msi, .dmg, .deb) are made from this JAR with jpackage: see desktop/package.sh.
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION=${INSULA_VERSION:-$(cat desktop/VERSION)}
OUT=desktop/out
CLS=$OUT/classes
rm -rf "$OUT" && mkdir -p "$CLS"

command -v javac >/dev/null || { echo "Missing javac: install a JDK 17 or newer."; exit 1; }

if command -v python3 >/dev/null; then
  python3 desktop/tools/gen_icons.py >/dev/null
fi

echo "Compiling ($VERSION)..."
find core/src desktop/src desktop/lib-src -name '*.java' > "$OUT/sources.txt"
if ! javac -nowarn -Xlint:none --release 17 -encoding UTF-8 -d "$CLS" @"$OUT/sources.txt" > "$OUT/javac.log" 2>&1; then
  grep -B1 -A3 "error" "$OUT/javac.log" || cat "$OUT/javac.log"
  echo "COMPILE FAILED"; exit 1
fi

echo "Adding resources..."
cp desktop/packaging/insula.png "$CLS/logo.png"
echo "$VERSION" > "$CLS/insula-version.txt"
mkdir -p "$CLS/licenses"
cp res/raw/license_gpl3.txt res/raw/notice.txt res/raw/license_jj2000.txt "$CLS/licenses/"
cp desktop/lib-src/org/json/LICENSE "$CLS/licenses/license_org_json.txt"
cp CHANGELOG.md "$CLS/changelog.md"

cat > "$OUT/manifest.txt" <<MF
Main-Class: com.insula.dicomviewer.DeskMain
Implementation-Title: Insula DICOM Viewer
Implementation-Version: $VERSION
Implementation-Vendor: Jemish Mayani
MF
JAR="$OUT/InsulaDICOMViewer-$VERSION.jar"
jar --create --file "$JAR" --manifest "$OUT/manifest.txt" -C "$CLS" .
echo "BUILD OK: $JAR"
