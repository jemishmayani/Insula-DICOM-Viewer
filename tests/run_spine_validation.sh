#!/usr/bin/env bash
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
# Checks the spine and rib labels (Beta) against scans whose vertebral levels are known.
#
#   tests/run_spine_validation.sh phantoms        synthetic scans with known levels (no download, about a minute)
#   tests/run_spine_validation.sh verse [N]       VerSe public CT scans with expert labels (downloads them; N scans per set)
#     SPINE_VERSE_SETS=verse20test,...  which VerSe sets;  SPINE_VERSE_LOCAL=/path  an unpacked VerSe folder (no download)
#     SPINE_VERSE_MINUTES=60  stop downloading after that long;
#     SPINE_DETAILS=1  per-scan levels, and text pictures of scans that fail
#
# Results go to tests/.work/spine/: report.md (readable), scores.json, pred.json. VerSe scans are cached in
# tests/.cache/verse and never committed. Exits non-zero if a phantom is labelled wrongly (phantoms are clean, so
# every vertebra must be right) or if any scan fails to run. The VerSe run reports accuracy and fails only on errors.
set -uo pipefail
cd "$(dirname "$0")/.."
T=tests; WORK=$T/.work/spine; OUT=$T/.out; CACHE=$T/.cache
MODE=${1:-phantoms}
JAVA="timeout 3600 java -Xmx6g -Dinsula.platform=com.insula.dicomviewer.TestPlatform ${SPINE_DETAILS:+-Dspine.pictures=true} ${SPINE_NET:+-Dspine.net=$SPINE_NET}"
CP="$OUT:core/res"
mkdir -p "$WORK" "$CACHE"

if [ ! -f "$OUT/com/insula/dicomviewer/SpineEval.class" ] || [ -n "$(find core/src $T/java -newer "$OUT/com/insula/dicomviewer/SpineEval.class" -name '*.java' | head -1)" ]; then
  mkdir -p "$OUT" "$CACHE/org-json"
  if [ ! -f "$CACHE/org-json/JSONObject.java" ]; then
    for f in JSONArray JSONObject JSONException JSONTokener JSONString JSONPropertyIgnore JSONPropertyName \
             JSONPointer JSONPointerException JSONParserConfiguration ParserConfiguration JSONWriter StringBuilderWriter; do
      curl -sfL --retry 4 --retry-all-errors -o "$CACHE/org-json/$f.java" "https://raw.githubusercontent.com/stleary/JSON-java/20250517/src/main/java/org/json/$f.java" || rm -f "$CACHE/org-json/$f.java"
    done
  fi
  javac -nowarn -encoding UTF-8 -d "$OUT" "$CACHE"/org-json/*.java $(find core/src -name '*.java') 2>&1 | grep -v "^Note:"; [ ${PIPESTATUS[0]} -eq 0 ] || exit 1
  javac -nowarn -cp "$OUT" -d "$OUT" $(find $T/java -name '*.java') 2>&1 | grep -v "^Note:"; [ ${PIPESTATUS[0]} -eq 0 ] || exit 1
fi

case "$MODE" in
build) ;;   # only compile
phantoms)
  D=$WORK/phantoms; rm -rf "$D"; mkdir -p "$D"
  # name | phantom options. Each checks one numbering route or one kind of anatomy.
  while IFS='|' read -r name opts; do
    [ -z "$name" ] && continue
    python3 $T/python/spine_phantom.py "$D/$name" $opts > /dev/null || exit 1
  done <<'EOF'
whole_spine|
thirteen_ribs|--thoracic 13
eleven_ribs|--thoracic 11
six_lumbar|--lumbar 6
scoliosis|--scoliosis 25
strong_kyphosis|--kyphosis 30
narrow_field|--width 150
cropped_lumbar|--fov T10:S --width 140
chest_only|--fov T2:T11
thoracolumbar|--fov T8:L3
thoracolumbar_sacrum|--fov T9:S
lumbar_sacrum|--fov L1:S --width 220
lumbar_sacrum_no_pelvis|--fov L1:S --width 220 --no-pelvis
six_lumbar_sacrum|--fov T10:S --lumbar 6
eleven_ribs_sacrum|--fov T9:S --thoracic 11
EOF
  CASES=$(ls "$D"/*_gt.json | sed 's/_gt\.json$//')
  $JAVA -Dspine.given=true -cp "$CP" com.insula.dicomviewer.SpineEval "$WORK/pred.json" $CASES > /dev/null || exit 1
  python3 $T/python/spine_score.py "$WORK/pred.json" "$D" --report "$WORK/report.md" --json "$WORK/scores.json" --title "Spine labels on synthetic scans, vertebrae given" > /dev/null || exit 1
  python3 - "$WORK/scores.json" "$WORK/pred.json" <<'PY'
import json, re, sys
scores = {r["case"]: r for r in json.load(open(sys.argv[1]))}
preds = {p["case"]: p for p in json.load(open(sys.argv[2]))}
fails = 0
def check(name, ok, detail):
    global fails
    print(("PASS " if ok else "FAIL ") + name + "  " + detail)
    fails += not ok
for c, r in sorted(scores.items()):
    p = preds[c]
    names = [l["name"] for l in p.get("levels", [])]
    if c == "thirteen_ribs":
        check(c + ": no name without a ?", all(n.endswith("?") for n in names), " ".join(names))
        check(c + ": the ribs on L1 are noticed", "seems to carry ribs" in p.get("note", ""), p.get("note", "")[:110])
        continue
    wrong = [(g, n) for g, n in r["rows"] if g != "S" and n is not None and n.rstrip("?") != g]
    missed = [g for g, n in r["rows"] if g != "S" and n is None]
    check(c + ": every vertebra named right", not wrong and not missed, "%d of %d%s" % (r["correct"], r["n"], " ".join([""] + ["%s as %s" % w for w in wrong] + ["missed " + m for m in missed])))
    check(c + ": ribs on thoracic vertebrae, or said to be on L1", all(re.match("T", l["name"]) or not l["ribs"] or (l["name"] == "L1?" and "seems to carry ribs" in p["note"]) for l in p["levels"]), "%d ribs, on %s" % (p["ribs"], " ".join(l["name"] for l in p["levels"] if l["ribs"])))
    if c.startswith(("eleven", "six")):
        check(c + ": unusual count noted", bool(p.get("note")), p.get("note", "")[:110])
sys.exit(1 if fails else 0)
PY
  ;;
kept|peaks-kept)      # VerSe scans kept by spine_fetch.py: the volumes the app makes of them, not the scans themselves
  CASES=$(python3 tools/spine-net/scans.py "$CACHE/verse3mm" "$2") || exit 1
  [ -n "$CASES" ] || { echo "No scans of part $2 in $CACHE/verse3mm"; exit 1; }
  if [ "$MODE" = peaks-kept ]; then $JAVA -cp "$CP" com.insula.dicomviewer.SpineCount peaks $CASES; exit; fi
  $JAVA -cp "$CP" com.insula.dicomviewer.SpineEval "$WORK/pred.json" $CASES || exit 1
  python3 $T/python/spine_score.py "$WORK/pred.json" "$CACHE/verse3mm" --report "$WORK/report.md" --json "$WORK/scores.json" \
          --title "Spine labels on VerSe CT scans (expert labels), part $2" ${SPINE_DETAILS:+--details} --measure
  ;;
verse)
  python3 -u $T/python/spine_verse.py "$CACHE/verse" "$WORK/verse" ${2:+--limit $2} ${SPINE_VERSE_MINUTES:+--minutes $SPINE_VERSE_MINUTES} \
          ${SPINE_VERSE_SETS:+--sets "$SPINE_VERSE_SETS"} ${SPINE_VERSE_LOCAL:+--local "$SPINE_VERSE_LOCAL"} || exit 1
  CASES=$(ls "$WORK/verse"/*_gt.json | sed 's/_gt\.json$//')
  $JAVA -cp "$CP" com.insula.dicomviewer.SpineEval "$WORK/pred.json" $CASES || exit 1
  python3 $T/python/spine_score.py "$WORK/pred.json" "$WORK/verse" --report "$WORK/report.md" --json "$WORK/scores.json" \
          --title "Spine labels on VerSe CT scans (expert labels)" ${SPINE_DETAILS:+--details} --measure
  ;;
*) echo "Usage: $0 build|phantoms|verse [N]|kept same35|tune|test"; exit 2 ;;
esac
