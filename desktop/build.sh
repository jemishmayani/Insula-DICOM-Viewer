#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Builds the desktop app (Windows, macOS, Linux) as one runnable JAR from the shared core and the desktop sources.
# Needs only a JDK 17 or newer (and Python 3 to regenerate the icons). No third-party libraries are downloaded.
# With JDK 22 or newer the optional GPU renderer for 3D is included too.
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

# GPU renderer for 3D (GlDesk): uses Java's foreign-function interface, so it is compiled for Java 22. With an older
# JDK it is left out and 3D uses the processor, as before.
JAVAC_GPU=${JAVAC_GPU:-javac}
GPU_FEATURE=$("$JAVAC_GPU" -version 2>&1 | grep -E '^javac [0-9]' | sed -E 's/^javac ([0-9]+).*/\1/' | head -1)
if [ "${GPU_FEATURE:-0}" -ge 22 ] 2>/dev/null; then
  if ! "$JAVAC_GPU" -nowarn -Xlint:none --release 22 -encoding UTF-8 -cp "$CLS" -d "$CLS" $(find desktop/src-gpu -name '*.java') > "$OUT/javac-gpu.log" 2>&1; then
    cat "$OUT/javac-gpu.log"; echo "COMPILE FAILED (GPU renderer)"; exit 1
  fi
  mkdir -p "$CLS/shaders" && cp res/raw/vrt_vert.glsl res/raw/vrt_frag.glsl "$CLS/shaders/"
  echo "GPU renderer included (Java $GPU_FEATURE)."
else
  echo "GPU renderer skipped: needs JDK 22 or newer (found ${GPU_FEATURE:-none}). 3D will use the processor."
fi

echo "Adding resources..."
cp desktop/packaging/insula.png "$CLS/logo.png"
echo "$VERSION" > "$CLS/insula-version.txt"
mkdir -p "$CLS/licenses"
cp res/raw/license_gpl3.txt res/raw/notice.txt res/raw/license_jj2000.txt res/raw/license_openjph.txt "$CLS/licenses/"
cp desktop/lib-src/org/json/LICENSE "$CLS/licenses/license_org_json.txt"
mkdir -p "$CLS/fonts" && cp desktop/fonts/Inter-Regular.ttf desktop/fonts/Inter-Bold.ttf "$CLS/fonts/"
cp desktop/fonts/OFL-Inter.txt "$CLS/licenses/license_inter_ofl.txt"
cp CHANGELOG.md "$CLS/changelog.md"
cp core/res/spine_net.bin "$CLS/"       # the vertebra network

cat > "$OUT/manifest.txt" <<MF
Main-Class: com.insula.dicomviewer.DeskMain
Implementation-Title: Insula DICOM Viewer
Implementation-Version: $VERSION
Implementation-Vendor: Dr. Jemish Mayani
Enable-Native-Access: ALL-UNNAMED
MF
JAR="$OUT/InsulaDICOMViewer-$VERSION.jar"
jar --create --file "$JAR" --manifest "$OUT/manifest.txt" -C "$CLS" .
echo "BUILD OK: $JAR"
