#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Runs the desktop smoke test on a virtual screen (Linux, needs xvfb-run) or on the real screen (Windows, macOS).
set -euo pipefail
cd "$(dirname "$0")/../.."
VERSION=${INSULA_VERSION:-$(cat desktop/VERSION)}
JAR=desktop/out/InsulaDICOMViewer-$VERSION.jar
[ -f "$JAR" ] || desktop/build.sh
OUT=desktop/out/smoke
rm -rf "$OUT" && mkdir -p "$OUT/classes"
javac -nowarn --release 17 -encoding UTF-8 -cp "$JAR" -d "$OUT/classes" desktop/tests/com/insula/dicomviewer/DeskSmokeTest.java
RUN=(java -Xmx2g --enable-native-access=ALL-UNNAMED -cp "$JAR:$OUT/classes" com.insula.dicomviewer.DeskSmokeTest "$OUT")
if command -v xvfb-run >/dev/null && [ -z "${DISPLAY:-}" ]; then
  xvfb-run -a -s "-screen 0 1600x1000x24" "${RUN[@]}"
else
  "${RUN[@]}"
fi
