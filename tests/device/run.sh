#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Runs DeviceCheck on the connected virtual phone, then taps around the app at random looking for crashes.
set -uo pipefail
cd "$(dirname "$0")/../.."
P=com.insula.dicomviewer; OUT=out/device; mkdir -p "$OUT"
adb install -r out/InsulaDeviceCheck.apk || exit 1
adb logcat -c
timeout 600 adb shell am instrument -w $P/.DeviceCheck
adb logcat -d -s InsulaCheck:I AndroidRuntime:E > "$OUT/log.txt"
grep -oE "(PASS|FAIL|--|DEVICE CHECK|FATAL|at com\.insula|java\.|Caused).*" "$OUT/log.txt"
adb root > /dev/null 2>&1; sleep 3; adb wait-for-device   # Android 11 and later keep an app's own folder from the shell
adb pull "/data/media/0/Android/data/$P/files/shots" "$OUT/" 2>&1 | tail -1
BAD=0
grep -q "DEVICE CHECK PASSED" "$OUT/log.txt" || { echo "The device check didn't pass."; BAD=1; }
adb logcat -c
timeout 400 adb shell monkey -p $P -s 7 --throttle 60 --pct-syskeys 0 --pct-appswitch 2 -v 4000 > "$OUT/monkey.txt" 2>&1
adb logcat -d -s AndroidRuntime:E > "$OUT/monkey-crash.txt"
if grep -q "// CRASH\|// NOT RESPONDING" "$OUT/monkey.txt"; then grep -A25 "// CRASH\|// NOT RESPONDING" "$OUT/monkey.txt" | head -60; echo "Random taps crashed the app."; exit 1; fi
echo "Random taps: no crash. $(grep -c 'Sending' "$OUT/monkey.txt") actions"
exit $BAD
