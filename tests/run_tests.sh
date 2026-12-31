#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Runs the desktop test suite against the app's own classes (no emulator needed).
# Requirements: the build tools from ../build.sh, python3, and
#   pip install -r tests/requirements.txt
# Network access is needed on first run (pydicom test data, org.json sources).
set -uo pipefail
cd "$(dirname "$0")/.."
T=tests; WORK=$T/.work; OUT=$T/.out; CACHE=$T/.cache
AJ=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
ORG_JSON_TAG=20250517
JAVA="timeout 600 java -Dinsula.platform=com.insula.dicomviewer.TestPlatform"   # no single test may run longer than 10 minutes

rm -rf "$WORK" "$OUT"; mkdir -p "$WORK" "$OUT" "$CACHE/org-json"

# Tests run the shared core (core/src) on a plain Java VM, with a real org.json implementation.
# The core must compile without any Android library: this proves it can run on the desktop too.
if [ ! -f "$CACHE/org-json/JSONObject.java" ]; then
  for f in JSONArray JSONObject JSONException JSONTokener JSONString JSONPropertyIgnore JSONPropertyName \
           JSONPointer JSONPointerException JSONParserConfiguration ParserConfiguration JSONWriter StringBuilderWriter; do
    curl -sfL --retry 4 --retry-all-errors -o "$CACHE/org-json/$f.java" \
      "https://raw.githubusercontent.com/stleary/JSON-java/$ORG_JSON_TAG/src/main/java/org/json/$f.java" || rm -f "$CACHE/org-json/$f.java"
  done
fi
javac -nowarn -encoding UTF-8 -d "$OUT" "$CACHE"/org-json/*.java $(find core/src -name '*.java') 2>&1 | grep -v "^Note:" ; [ ${PIPESTATUS[0]} -eq 0 ] || exit 1
CP="$OUT:core/res"
javac -nowarn -cp "$CP" -d "$OUT" $(find $T/java -name '*.java') 2>&1 | grep -v "^Note:" ; [ ${PIPESTATUS[0]} -eq 0 ] || exit 1

PASSED=(); FAILED=()
step() { local name=$1; shift; echo; echo "=== $name ==="; if "$@"; then PASSED+=("$name"); else FAILED+=("$name"); fi; }

decoders() {
  python3 $T/python/fetch_testdata.py > "$WORK/files.txt" || return 1
  python3 $T/python/make_htj2k.py "$WORK/htj2k" >> "$WORK/files.txt" || return 1
  $JAVA -cp "$CP" -Dout="$WORK/pixels" DecodeDump $(cat "$WORK/files.txt") > "$WORK/decode.txt" 2>/dev/null
  grep -c '^OK' "$WORK/decode.txt" | xargs echo "decoded files:"
  python3 $T/python/compare_pixels.py "$WORK/decode.txt" "$WORK/pixels" || return 1
  # Again with the platform's JPEG decoder switched off, so Insula's own decoder (JpegDct: 8- and 12-bit,
  # colour) handles every baseline and extended JPEG file.
  echo "With Insula's own JPEG decoder:"
  $JAVA -Dinsula.test.noPlatformJpeg=true -cp "$CP" -Dout="$WORK/pixels-own" DecodeDump $(cat "$WORK/files.txt") > "$WORK/decode-own.txt" 2>/dev/null
  python3 $T/python/compare_pixels.py "$WORK/decode-own.txt" "$WORK/pixels-own"
}

writer() {
  $JAVA -cp "$CP" -Dwork="$WORK" com.insula.dicomviewer.DicomWriterTest || return 1
  python3 - "$WORK/mpr_saved.dcm" <<'PY'
import sys, warnings, numpy as np, pydicom
warnings.filterwarnings("ignore")
d = pydicom.dcmread(sys.argv[1]); a = d.pixel_array
o = np.array(d.ImagePositionPatient, float); u = np.array(d.ImageOrientationPatient[:3], float)
v = np.array(d.ImageOrientationPatient[3:], float); s = float(d.PixelSpacing[0]); c = np.array([10, -5, 15])
val = a[int(round((c - o) @ v / s)), int(round((c - o) @ u / s))]
print("pydicom reads it:", d.SOPClassUID.name, a.shape, "| sphere centre via DICOM geometry =", val)
sys.exit(0 if val == 1000 else 1)
PY
}

backup() {
  local td; td=$(python3 -c "import os,pydicom;print(os.path.join(os.path.dirname(pydicom.data.__file__),'test_files'))")
  $JAVA -cp "$CP" -Dwork="$WORK" -Dtestdata="$td" com.insula.dicomviewer.BackupTest
}

import_speed() {
  $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.ImportSpeedTest
}

dsa() {
  mkdir -p "$WORK/dsa"
  python3 $T/python/make_dsa_phantom.py "$WORK/dsa/xa.dcm" || return 1
  $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.DsaTest
}

with_server() {  # with_server <script> <java class>
  local log="$WORK/$(basename "$1").log"
  python3 "$1" > "$log" 2>&1 & local pid=$!
  for _ in $(seq 1 60); do grep -q '^up' "$log" 2>/dev/null && break; sleep 0.5; done
  $JAVA -cp "$CP" -Dwork="$WORK" "$2" 2>/dev/null; local rc=$?
  kill $pid 2>/dev/null; wait $pid 2>/dev/null
  return $rc
}

step "Decoders vs pydicom/OpenJPEG" decoders
step "MPR geometry (phantoms)" $JAVA -Djava.awt.headless=true -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.MprPhantomTest
step "DICOM writer (saved MPR series)" writer
step "Backup, annotations, study sets" backup
step "Anonymized export: no identifiers left (DICOM PS3.15 Annex E)" $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.AnonymizerTest
step "Smooth viewing (windowing, previews, loading)" $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.SmoothViewingTest
step "Smooth motion (timing, playing, momentum, 3D while turning)" $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.MotionTest
curves() {
  # pydicom's Modality LUT and VOI LUT samples, then every bundled pydicom file (windows, signed data, MONOCHROME1)
  python3 - > "$WORK/curves-files.txt" <<'PY' || return 1
import glob, os, warnings, pydicom
from pydicom.data import get_testdata_file
warnings.filterwarnings("ignore")
need = [get_testdata_file(n) for n in ("mlut_18.dcm", "vlut_04.dcm")]
if not all(need):
    raise SystemExit("couldn't download mlut_18.dcm and vlut_04.dcm (pydicom test data)")
print("\n".join(need + sorted(glob.glob(os.path.join(os.path.dirname(pydicom.data.__file__), "test_files", "*.dcm")))))
PY
  $JAVA -cp "$CP" -Dout="$WORK/curves" com.insula.dicomviewer.DisplayCurvesTest $(cat "$WORK/curves-files.txt") > "$WORK/curves.txt"; local rc=$?
  grep -v '^DUMP \|^SKIP ' "$WORK/curves.txt"
  [ $rc -eq 0 ] || return 1
  python3 $T/python/check_display_curves.py "$WORK/curves.txt" "$WORK/curves"
}
step "Display curves: Modality LUT, VOI LUT, sigmoid, Presentation LUT (vs pydicom)" curves
step "Demo study, comparison, parallel MPR build" $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.DemoCompareTest
step "3D VRT: tissue separation, edits, sessions" $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.VrtTest
step "3D VRT: GPU shader matches CPU renderer" python3 "$T/python/vrt_gpu_check.py" "$WORK/vrt" res/raw
step "3D VRT: states and captures saved in the study" $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.VrtStoreTest
step "DSA: mask, log subtraction, pixel shift, timing" dsa
step "Parallel import and start-up scan" import_speed
index() {
  python3 $T/python/make_mixed_series.py "$WORK/idxsrc" > /dev/null || return 1
  python3 $T/python/make_format_samples.py "$WORK/idxfmt" > /dev/null || return 1
  $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.IndexTest "$WORK/idxsrc,$WORK/idxfmt"
}
step "Start-up index: same images as reading every file, changed files re-read" index
step "Study types, presets, measurements, quality" $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.SmartToolsTest
step "Spine labels: counting on spines of known anatomy" $JAVA -cp "$CP" com.insula.dicomviewer.SpineCountTest
audit_fixes() {
  local cs; cs=$(python3 -c "import pydicom.data,os;print(os.path.dirname(pydicom.data.get_charset_files('chrH31.dcm')[0]))" 2>/dev/null)
  $JAVA -Xmx2g -Dwork="$WORK/audit" -Dcharsets="$cs" -cp "$CP" com.insula.dicomviewer.AuditFixesTest
}
step "Safety limits, measurement scales, spine labels, character sets, PET timing" audit_fixes
step "Numbers, units, sides and names mean what they say (phantoms with known answers)" $JAVA -Djava.awt.headless=true -Xmx2g -Dfile.encoding=UTF-8 -Dwork="$WORK/meaning" -cp "$CP" com.insula.dicomviewer.MeaningTest
step "Update checker (version compare, release parsing, download verification)" $JAVA -cp "$CP" com.insula.dicomviewer.UpdateCheckTest
step "PACS: two institutions, password and token" with_server $T/python/mock_two_hospitals.py com.insula.dicomviewer.PacsProfilesTest
step "PACS: HTTP 406 recovery and path discovery" with_server $T/python/mock_406_portal.py com.insula.dicomviewer.Pacs406Test
step "PACS: download speed, fallback, stream parser" with_server $T/python/mock_slow_pacs.py com.insula.dicomviewer.DownloadBenchmark
formats() {
  python3 $T/python/make_format_samples.py "$WORK/formats" > /dev/null || return 1
  $JAVA -Dwork="$WORK" -Dsamples="$WORK/formats" -cp "$CP" com.insula.dicomviewer.FormatsTest
}
step "Overlays, ultrasound calibration, reports, damaged files" formats
grouping() {
  python3 $T/python/make_mixed_series.py "$WORK/mixed" > /dev/null || return 1
  $JAVA -Dwork="$WORK" -Dsamples="$WORK/mixed" -cp "$CP" com.insula.dicomviewer.GroupingTest
}
step "Mixed series split into stacks (localizers, echoes, b-values, angles)" grouping
docs_versions() {
  V=$(cat desktop/VERSION)
  bad=0
  for f in docs/USER_GUIDE.md docs/ARCHITECTURE.md docs/VALIDATION.md; do
    grep -q "Insula DICOM Viewer $V" "$f" || { echo "   $f doesn't say $V"; bad=1; }
  done
  grep -q "android:versionName=\"$V\"" AndroidManifest.xml || { echo "   AndroidManifest.xml doesn't say $V"; bad=1; }
  grep -q "^## $V" CHANGELOG.md || { echo "   CHANGELOG.md has no $V section"; bad=1; }
  [ $bad = 0 ] && echo "   PASS documents and app versions match $V"
  return $bad
}
step "Documents match the app version" docs_versions
aes_zip() {
  python3 -c "import pyzipper" 2>/dev/null || pip install --quiet pyzipper 2>/dev/null || pip install --quiet --break-system-packages pyzipper || return 1
  $JAVA -cp "$CP" com.insula.dicomviewer.AesZipTest "$WORK/aes" && python3 $T/python/check_aes_zip.py "$WORK/aes"
}
step "Password-protected ZIP (AES-256) opens in another program" aes_zip
dimse() {
  python3 -c "import pynetdicom" 2>/dev/null || pip install --quiet pynetdicom 2>/dev/null || pip install --quiet --break-system-packages pynetdicom || return 1
  rm -rf "$WORK/dimse"; mkdir -p "$WORK/dimse"
  python3 $T/python/make_mixed_series.py "$WORK/dimse/src" > /dev/null || return 1
  python3 $T/python/mock_dimse.py 8811 MOCKPACS "$WORK/dimse/src" "$WORK/dimse/stored" 8812 > "$WORK/dimse/pacs.log" 2>&1 &
  local pid=$!
  for i in $(seq 1 30); do grep -q ready "$WORK/dimse/pacs.log" 2>/dev/null && break; sleep 0.5; done
  $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.DimseTest 8811 8812 "$WORK/dimse/src" "$WORK/dimse/stored" "$WORK/dimse/work"
  local rc=$?
  kill $pid 2>/dev/null
  return $rc
}
step "Classic DICOM networking (C-ECHO, C-FIND, C-GET, C-MOVE, C-STORE) against pynetdicom" dimse
dimse_tls() {
  rm -rf "$WORK/dimse-tls"; mkdir -p "$WORK/dimse-tls"
  bash $T/make_tls_certs.sh "$WORK/certs" > /dev/null || return 1
  python3 $T/python/make_mixed_series.py "$WORK/dimse-tls/src" > /dev/null || return 1
  python3 $T/python/mock_dimse.py 8821 MOCKPACS "$WORK/dimse-tls/src" "$WORK/dimse-tls/stored" 8822 "$WORK/certs" > "$WORK/dimse-tls/pacs.log" 2>&1 &
  local pid=$!
  for i in $(seq 1 30); do grep -q ready "$WORK/dimse-tls/pacs.log" 2>/dev/null && break; sleep 0.5; done
  $JAVA -Dwork="$WORK" -cp "$CP" com.insula.dicomviewer.TlsTest 8821 8822 "$WORK/dimse-tls/src" "$WORK/dimse-tls/stored" "$WORK/dimse-tls/work" "$WORK/certs"
  local rc=$?
  kill $pid 2>/dev/null
  return $rc
}
step "DICOM over TLS (dicoms://): hospital CA, client certificate, C-MOVE back over TLS" dimse_tls
oauth() {
  [ -f "$WORK/certs/ca.pem" ] || bash $T/make_tls_certs.sh "$WORK/certs" > /dev/null || return 1
  python3 $T/python/mock_oauth.py "$WORK/certs" > "$WORK/oauth.log" 2>&1 & local pid=$!
  for _ in $(seq 1 60); do grep -q '^up' "$WORK/oauth.log" 2>/dev/null && break; sleep 0.5; done
  $JAVA -cp "$CP" -Dwork="$WORK" -Dcerts="$WORK/certs" com.insula.dicomviewer.OAuthTest; local rc=$?
  kill $pid 2>/dev/null; wait $pid 2>/dev/null
  return $rc
}
step "Hospital sign-in (OAuth 2.0 with PKCE): loopback sign-in, renewal, refusals, HTTPS with client certificate" oauth
dicomdir() {
  rm -rf "$WORK/disc"
  python3 $T/python/make_mixed_series.py "$WORK/discsrc" > /dev/null || return 1
  $JAVA -cp "$CP" com.insula.dicomviewer.DicomDirTest "$WORK/discsrc" "$WORK/disc" && python3 $T/python/check_dicomdir.py "$WORK/disc" "$WORK/discsrc"
}
step "CD/USB file-set (DICOMDIR) read back by pydicom" dicomdir
fusion() {
  rm -rf "$WORK/fusion" "$WORK"/fus-*
  python3 $T/python/make_fusion.py "$WORK/fusion" > /dev/null || return 1
  $JAVA -Dwork="$WORK" -Dsamples="$WORK/fusion" -cp "$CP" com.insula.dicomviewer.FusionTest
}
step "PET/CT fusion: colour, transparency, SUV probe, MPR planes" fusion
movie() {
  $JAVA -Djava.awt.headless=true -cp "$CP" com.insula.dicomviewer.MovieTest "$WORK/test.avi" || return 1
  if command -v ffprobe > /dev/null; then
    local r=$(ffprobe -v error -count_frames -select_streams v:0 -show_entries stream=codec_name,nb_read_frames -of csv=p=0 "$WORK/test.avi")
    echo "   ffprobe: $r"
    [ "$r" = "mjpeg,30" ] || return 1
    echo "   PASS ffprobe decodes all 30 frames of the AVI"
  fi
}
step "3D video: keyframe paths and AVI (checked with ffprobe)" movie
video() {
  if ! command -v ffmpeg > /dev/null; then echo "   SKIP ffmpeg isn't installed"; return 0; fi
  python3 $T/python/make_video_dicom.py "$WORK/video" > /dev/null || return 1
  $JAVA -Dffmpeg="$(command -v ffmpeg)" -cp "$CP" com.insula.dicomviewer.VideoTest "$WORK/video" && $JAVA -cp "$CP" com.insula.dicomviewer.VideoUnitsTest "$WORK/video"
}
step "DICOM video (H.264, MPEG-2) through ffmpeg" video
step "PACS: sending (STOW-RS) and error messages" with_server $T/python/mock_stow.py com.insula.dicomviewer.PacsSendTest

echo; echo "=== Summary ==="
for s in "${PASSED[@]}"; do echo "PASS  $s"; done
for s in "${FAILED[@]:-}"; do [ -n "$s" ] && echo "FAIL  $s"; done
[ ${#FAILED[@]} -eq 0 ]
