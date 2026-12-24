#!/usr/bin/env python3
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Scores the spine labels (SpineEval output) against the true levels and writes a readable report.

A true vertebra counts as found when a labelled level's centre lies within half a vertebra's height of it (along the
spine) and within 40 mm of it overall; each label is matched to one vertebra at most. It is labelled correctly when
the names agree. The VerSe challenge's identification
rate is reported too: a vertebra is identified when a label with its name lies within 20 mm of its centre.

Case types come from the true levels: an extra or missing vertebra (T13, L6, or 11 thoracic), which parts of the
spine the scan covers, and a sideways curve of 15 mm or more between its end vertebrae (likely scoliosis).

Usage: spine_score.py <pred.json> <gt dir> [--report report.md] [--json scores.json] [--min-correct 0.0] [--title ...]
The ground truth for case X is <gt dir>/X_gt.json: {"levels": [{"name": "T7", "c": [x, y, z]}...], "info": {...}}
(patient mm, LPS). Exits 1 if the share labelled correctly is below --min-correct, or a case failed to run.
"""
import argparse, collections, json, math, os, re, sys

ORDER = ["C%d" % i for i in range(1, 8)] + ["T%d" % i for i in range(1, 13)] + ["L%d" % i for i in range(1, 6)] + ["S"]
LEVEL_ORDER = ORDER[:19] + ["T13"] + ORDER[19:24] + ["L6", "S"]


def ordinal(n):
    """Position in the usual sequence; T13 sits where L1 would and L6 where S would (used only for offsets)."""
    n = n.rstrip("?")
    if n == "T13":
        return ORDER.index("L1")
    if n == "L6":
        return ORDER.index("S")
    return ORDER.index(n) if n in ORDER else None


def case_types(gt):
    names = [l["name"] for l in gt]
    t = []
    if "T13" in names:
        t.append("13 thoracic (T13)")
    if "L6" in names:
        t.append("6 lumbar (L6)")
    if "L1" in names and "T11" in names and "T12" not in names and "T13" not in names:
        t.append("11 thoracic")
    if not t:
        t.append("usual count")
    regions = "".join(r for r in "CTL" if any(n.startswith(r) for n in names))
    t.append({"C": "neck only", "CT": "neck and chest", "CTL": "neck to lumbar", "T": "chest only",
              "TL": "chest and lumbar", "L": "lumbar only"}.get(regions, regions))
    if len(gt) >= 4:
        p0, p1 = gt[0]["c"], gt[-1]["c"]
        dz = p1[2] - p0[2] or 1e-6
        dev = max(abs(l["c"][0] - (p0[0] + (p1[0] - p0[0]) * (l["c"][2] - p0[2]) / dz)) for l in gt)
        if dev >= 15:
            t.append("sideways curve >= 15 mm")
    return t


def score_case(pred, gt):
    r = {"case": pred["case"], "types": case_types(gt), "n": len(gt)}
    if "error" in pred:
        r.update(error=pred["error"], found=0, correct=0, identified=0, unnumbered=0, rows=[(g["name"], None) for g in gt])
        return r
    pl = pred["levels"]
    gz = [g["c"][2] for g in gt]
    pairs = []
    for gi, g in enumerate(gt):
        nb = [abs(gz[gi] - gz[j]) for j in (gi - 1, gi + 1) if 0 <= j < len(gt)]
        half = 0.5 * (sum(nb) / len(nb) if nb else 25.0)
        for pi, p in enumerate(pl):
            dz = abs(p["c"][2] - g["c"][2])
            d3 = math.dist(p["c"], g["c"])
            if dz <= half and d3 <= 40:
                pairs.append((dz, gi, pi))
    pairs.sort()
    used_g, used_p, match = set(), set(), {}
    for dz, gi, pi in pairs:
        if gi in used_g or pi in used_p:
            continue
        used_g.add(gi); used_p.add(pi); match[gi] = pi
    rows, correct, ident, unnum, offs = [], 0, 0, 0, []
    for gi, g in enumerate(gt):
        p = pl[match[gi]] if gi in match else None
        name = p["name"] if p else None
        rows.append((g["name"], name))
        if p is None:
            continue
        if not re.match(r"^(C|T|L)\d+\??$|^S\??$", name):
            unnum += 1
            continue
        if name.rstrip("?") == g["name"]:
            correct += 1
        o1, o2 = ordinal(name), ordinal(g["name"])
        if o1 is not None and o2 is not None:
            offs.append(o1 - o2)
    for g in gt:
        if any(p["name"].rstrip("?") == g["name"] and math.dist(p["c"], g["c"]) <= 20 for p in pl):
            ident += 1
    r.update(found=len(match), correct=correct, identified=ident, unnumbered=unnum, extra=len(pl) - len(used_p),
             offset=collections.Counter(offs).most_common(1)[0][0] if offs else None,
             uncertain=bool(pred.get("uncertain")), anchor=pred.get("anchor", ""), method=pred.get("method", ""), rows=rows)
    return r


def pct(a, b):
    return "-" if b == 0 else "%d%%" % round(100.0 * a / b)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("pred")
    ap.add_argument("gt")
    ap.add_argument("--report")
    ap.add_argument("--json")
    ap.add_argument("--min-correct", type=float, default=0.0)
    ap.add_argument("--title", default="Spine label accuracy")
    ap.add_argument("--details", action="store_true", help="print each scan's true and found levels (for debugging)")
    ap.add_argument("--measure", action="store_true",
                    help="a measurement of real scans: scans that fail are counted in the report, and the run fails only when every scan failed")
    a = ap.parse_args()
    preds = json.load(open(a.pred))
    res = []
    for p in preds:
        gt = json.load(open(os.path.join(a.gt, p["case"] + "_gt.json")))["levels"]
        gt.sort(key=lambda g: -g["c"][2])
        res.append(score_case(p, gt))
        if a.details:
            info = json.load(open(os.path.join(a.gt, p["case"] + "_gt.json"))).get("info", {})
            hdr_path = os.path.join(a.gt, p["case"] + ".json")
            hdr = json.load(open(hdr_path)) if os.path.exists(hdr_path) else {}
            print("== %s  %s  size %s  spacing %s  %s" % (p["case"], info, [hdr.get(k) for k in ("nx", "ny", "nz")],
                  [round(x, 2) for x in hdr.get("sp", [])], p.get("error", "")))
            print("   true : " + " ".join("%s@%.0f,%.0f,%.0f" % (g["name"], *g["c"]) for g in gt))
            print("   found: " + " ".join("%s@%.0f,%.0f,%.0f%s" % (l["name"], *l["c"], "r" if l.get("ribs") else "")
                                       for l in p.get("levels", [])))
            print("   how  : %s | %s | z %s | voxel %s" % (p.get("anchor", ""), p.get("note", ""), p.get("zRange"), p.get("voxel")))
    N = sum(r["n"] for r in res)
    F = sum(r["found"] for r in res)
    C = sum(r["correct"] for r in res)
    I = sum(r["identified"] for r in res)
    U = sum(r["unnumbered"] for r in res)
    E = [r for r in res if "error" in r]
    allright = sum(1 for r in res if "error" not in r and r["correct"] == r["n"])
    L = []
    L.append("# " + a.title)
    L.append("")
    L.append("%d scans, %d vertebrae in them." % (len(res), N))
    L.append("")
    L.append("| Measure | Result |")
    L.append("|---|---|")
    L.append("| Vertebrae labelled with the right name | %d of %d (%s) |" % (C, N, pct(C, N)))
    L.append("| Scans with every vertebra right | %d of %d (%s) |" % (allright, len(res), pct(allright, len(res))))
    L.append("| Vertebrae found (a label on the body) | %d of %d (%s) |" % (F, N, pct(F, N)))
    L.append("| Identification rate (right name within 20 mm, VerSe measure) | %s |" % pct(I, N))
    L.append("| Found but not numbered (V1, V2...) | %d |" % U)
    L.append("| Scans where labelling failed to run | %d |" % len(E))
    q = collections.Counter()                              # numbered labels, split by whether they carry a "?"
    for r in res:
        for g, p in r["rows"]:
            if p is not None and re.match(r"^(C|T|L)\d+\??$|^S\??$", p):
                q[("right" if p.rstrip("?") == g else "wrong", p.endswith("?"))] += 1
    L.append("| Right name, shown without / with ? | %d / %d |" % (q["right", False], q["right", True]))
    L.append("| Wrong name, shown without / with ? | %d / %d |" % (q["wrong", False], q["wrong", True]))
    offs = collections.Counter(r["offset"] for r in res if r.get("offset") not in (None, 0))
    if offs:
        L.append("| Scans numbered off by whole levels | %s |" % ", ".join("%+d level%s: %d" % (k, "" if abs(k) == 1 else "s", v) for k, v in sorted(offs.items())))
    L.append("")
    L.append("## By region")
    L.append("")
    L.append("| Region | In scans | Right, no ? | Right with ? | Wrong, no ? | Wrong with ? | Not numbered | Not found |")
    L.append("|---|---|---|---|---|---|---|---|")
    for reg, pre in (("Neck", "C"), ("Chest", "T"), ("Lumbar", "L"), ("All", "CTL")):
        c = collections.Counter()
        for r in res:
            for g, p in r["rows"]:
                if g[0] not in pre:
                    continue
                c["n"] += 1
                if p is None: c["none"] += 1
                elif not re.match(r"^(C|T|L)\d+\??$|^S\??$", p): c["v"] += 1
                else: c["right" if p.rstrip("?") == g else "wrong", p.endswith("?")] += 1
        L.append("| %s | %d | %d | %d | %d | %d | %d | %d |" % (reg, c["n"], c["right", False], c["right", True], c["wrong", False], c["wrong", True], c["v"], c["none"]))
    L.append("")
    L.append("## By case type")
    L.append("")
    L.append("| Case type | Scans | Vertebrae | Right name | All right |")
    L.append("|---|---|---|---|---|")
    bytype = collections.defaultdict(list)
    for r in res:
        for t in r["types"]:
            bytype[t].append(r)
    for t, rs in sorted(bytype.items(), key=lambda kv: -len(kv[1])):
        n = sum(r["n"] for r in rs); c = sum(r["correct"] for r in rs)
        ok = sum(1 for r in rs if "error" not in r and r["correct"] == r["n"])
        L.append("| %s | %d | %d | %s | %d of %d |" % (t, len(rs), n, pct(c, n), ok, len(rs)))
    L.append("")
    L.append("## By level")
    L.append("")
    L.append("| Level | In scans | Right name | Wrong name | Not numbered | Not found |")
    L.append("|---|---|---|---|---|---|")
    lv = collections.defaultdict(lambda: [0, 0, 0, 0, 0])
    for r in res:
        for g, p in r["rows"]:
            s = lv[g]; s[0] += 1
            if p is None: s[4] += 1
            elif not re.match(r"^(C|T|L)\d+\??$|^S\??$", p): s[3] += 1
            elif p.rstrip("?") == g: s[1] += 1
            else: s[2] += 1
    for g in LEVEL_ORDER:
        if g in lv:
            s = lv[g]
            L.append("| %s | %d | %d (%s) | %d | %d | %d |" % (g, s[0], s[1], pct(s[1], s[0]), s[2], s[3], s[4]))
    L.append("")
    L.append("## Scans")
    L.append("")
    L.append("| Scan | Type | Right | Offset | How numbered |")
    L.append("|---|---|---|---|---|")
    for r in res:
        how = ("error: " + r["error"]) if "error" in r else (("uncertain (?) " if r.get("uncertain") else "") + r.get("anchor", ""))
        off = "" if r.get("offset") in (None, 0) else "%+d" % r["offset"]
        L.append("| %s | %s | %d of %d | %s | %s |" % (r["case"], ", ".join(r["types"]), r["correct"], r["n"], off, how.replace("|", "/")))
    txt = "\n".join(L) + "\n"
    print(txt)
    if a.report:
        open(a.report, "w").write(txt)
    if a.json:
        json.dump(res, open(a.json, "w"), indent=1)
    share = C / N if N else 0
    if a.measure:
        if not res or len(E) == len(res):
            sys.exit(1)
    elif E or share < a.min_correct:
        sys.exit(1)


if __name__ == "__main__":
    main()
