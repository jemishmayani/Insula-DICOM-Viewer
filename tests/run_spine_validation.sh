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
      curl -sfL -o "$CACHE/org-json/$f.java" "https://raw.githubusercontent.com/stleary/JSON-java/20250517/src/main/java/org/json/$f.java" || rm -f "$CACHE/org-json/$f.java"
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
  $JAVA -cp "$CP" com.insula.dicomviewer.SpineEval "$WORK/pred.json" $CASES || exit 1
  # Cases with a transitional vertebra (T13, L6, 11 ribs) are named by the usual count, so they can't all be right
  # by VerSe's labels: they must carry a note instead (checked below). The rest must be exactly right.
  python3 $T/python/spine_score.py "$WORK/pred.json" "$D" --report "$WORK/report.md" --json "$WORK/scores.json" --title "Spine labels on synthetic scans" > /dev/null || exit 1
  python3 - "$WORK/scores.json" "$WORK/pred.json" <<'PY'
import json, sys
scores = {r["case"]: r for r in json.load(open(sys.argv[1]))}
preds = {p["case"]: p for p in json.load(open(sys.argv[2]))}
fails = 0
def check(name, ok, detail):
    global fails
    print(("PASS " if ok else "FAIL ") + name + "  " + detail)
    fails += not ok
transitional = {"thirteen_ribs", "eleven_ribs", "six_lumbar", "six_lumbar_sacrum"}
for c, r in sorted(scores.items()):
    p = preds[c]
    if c == "eleven_ribs_sacrum":
        # Without T1 or the carina in the scan, 11 pairs of ribs can't be told from 12, so the thoracic names are one
        # level off; the lumbar ones, counted from the last rib and confirmed by the sacrum, must be right.
        lum = [(g, n) for g, n in r["rows"] if g.startswith("L")]
        check(c + ": lumbar levels right", all(n == g for g, n in lum), " ".join("%s as %s" % (g, n) for g, n in lum))
        continue
    if c in transitional:
        plain = [(g, n) for g, n in r["rows"] if n is not None and not n.endswith("?") and n != g]
        check(c + ": no wrong name without a ?", not plain, " ".join("%s as %s" % w for w in plain))
        check(c + ": count flagged", bool(p.get("note")), (p.get("note") or "no note")[:110])
        if c.startswith("six_lumbar"):
            names = [l["name"].rstrip("?") for l in p["levels"]]   # "?" marks an unconfirmed count, not another name
            check(c + ": the sixth lumbar vertebra isn't called S", names.count("S") <= 1 and "L6" in names, " ".join(names[-4:]))
        continue
    # the top vertebra of a whole-spine phantom is cut by the scan's edge and may be missed; nothing may be misnamed
    wrong = [(g, n) for g, n in r["rows"] if n is not None and n.rstrip("?") != g]
    missed = [g for g, n in r["rows"] if n is None]
    check(c + ": every vertebra named right", not wrong and len(missed) <= 1, "%d of %d right%s%s" % (r["correct"], r["n"],
          ", wrong: " + " ".join("%s as %s" % w for w in wrong) if wrong else "", ", missed: " + " ".join(missed) if missed else ""))
sys.exit(1 if fails else 0)
PY
  ;;
kept|peaks-kept)      # VerSe scans kept by spine_fetch.py: the volumes the app makes of them, not the scans themselves
  CASES=$(python3 tools/spine-net/scans.py "$CACHE/verse3mm" "$2") || exit 1
  [ -n "$CASES" ] || { echo "No scans of part $2 in $CACHE/verse3mm"; exit 1; }
  if [ "$MODE" = kept ]; then
    git fetch -q --depth 1 origin dc6b51e73467a4bea590c709cc8f02881537cb95; rm -rf "$WORK/old"; mkdir -p "$WORK/old/out"; git archive FETCH_HEAD core/src | tar -x -C "$WORK/old"
    javac -nowarn -encoding UTF-8 -d "$WORK/old/out" "$CACHE"/org-json/*.java $(find "$WORK/old/core/src" -name '*.java') $T/java/com/insula/dicomviewer/TestPlatform.java $T/old/SpineEvalOld.java 2>&1 | grep -v "^Note:"
    $JAVA -cp "$WORK/old/out" com.insula.dicomviewer.SpineEvalOld "$WORK/pred.json" $CASES || exit 1
    python3 $T/python/spine_score.py "$WORK/pred.json" "$CACHE/verse3mm" --report "$WORK/report.md" --json "$WORK/scores.json" --title "OLD CODE 1.23.1, part $2" ${SPINE_DETAILS:+--details} --measure; exit
  fi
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
