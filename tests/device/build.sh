#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds out/InsulaDeviceCheck.apk: the app plus DeviceCheck, for a virtual phone. Signed with a throwaway key.
# Run on it: adb install -r out/InsulaDeviceCheck.apk && adb shell am instrument -w com.insula.dicomviewer/.DeviceCheck
set -euo pipefail
cd "$(dirname "$0")/../.."
W=$(mktemp -d)
cp -r build.sh AndroidManifest.xml CHANGELOG.md core src res "$W/"
cp tests/device/DeviceCheck.java tests/java/com/insula/dicomviewer/Phantoms.java "$W/src/com/insula/dicomviewer/"
python3 - "$W/AndroidManifest.xml" <<'PY'
import sys
p = sys.argv[1]; s = open(p).read()
s = s.replace("</manifest>", '    <instrumentation android:name=".DeviceCheck" android:targetPackage="com.insula.dicomviewer"/>\n</manifest>')
open(p, "w").write(s)
PY
(cd "$W" && env -u INSULA_KEYSTORE ./build.sh)
mkdir -p out
cp "$W"/out/InsulaDICOMViewer-v*.apk out/InsulaDeviceCheck.apk
echo "BUILD OK: out/InsulaDeviceCheck.apk"
