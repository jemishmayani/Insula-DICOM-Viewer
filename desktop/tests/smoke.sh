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
# INSULA_SMOKE_SCALE=2 (Java on Linux scales by whole numbers only; 1.5 runs at 1) runs the same test with the interface scaled (high-DPI screens), on a screen that much
# bigger, into desktop/out/smoke-<scale>.
SCALE=${INSULA_SMOKE_SCALE:-1}
OUT=desktop/out/smoke
SCREEN="1600x1000"
EXTRA=()
if [ "$SCALE" != "1" ]; then
  OUT=desktop/out/smoke-$SCALE
  SCREEN=$(python3 -c "s=float('$SCALE'); print('%dx%d' % (1600*s, 1000*s))")
  EXTRA=(-Dsun.java2d.uiScale=$SCALE)
fi
rm -rf "$OUT" && mkdir -p "$OUT/classes"
javac -nowarn --release 17 -encoding UTF-8 -cp "$JAR" -d "$OUT/classes" desktop/tests/com/insula/dicomviewer/*.java
for TEST in DeskSmokeTest DeskMotionTest; do
  RUN=(java -Xmx2g --enable-native-access=ALL-UNNAMED "${EXTRA[@]}" -cp "$JAR:$OUT/classes" com.insula.dicomviewer.$TEST "$OUT")
  if command -v xvfb-run >/dev/null && [ -z "${DISPLAY:-}" ]; then
    xvfb-run -a -s "-screen 0 ${SCREEN}x24" "${RUN[@]}"
  else
    "${RUN[@]}"
  fi
done
