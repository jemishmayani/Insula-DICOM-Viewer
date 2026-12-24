#!/usr/bin/env python3
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Downloads part of a VerSe set and keeps only the small volumes the spine labels work on (SpinePrep).

  spine_fetch.py <store dir> --set verse20training --shard 0/3 --java "java -cp tests/.out ..." [--minutes 90]

Each scan becomes <store>/<set>_<subject>.vol.gz, .net.gz, .prep.json and _gt.json (expert centroids, patient LPS mm).
Scans already in the store are skipped, so a run that ran out of time can be continued. VerSe is CC BY-SA 4.0.
"""
import argparse, gzip, json, os, shlex, subprocess, sys, tempfile, time, zipfile, zlib

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import spine_verse as sv


def more(names, first):
    """People with several scans: the ones after the first, as <subject>-1, <subject>-2..."""
    out = {}
    ctds = {os.path.basename(n): n for n in names if n.endswith("_ctd.json")}
    for ct in sorted(n for n in names if n.endswith(("_ct.nii.gz", "_ct.nii"))):
        s = sv.subject_of(os.path.basename(ct))
        if not s or s not in first or ct == first[s][0]: continue
        stem = os.path.basename(ct).split("_ct.nii")[0]
        mine = [v for k, v in ctds.items() if k.startswith(stem + "_")]
        if len(mine) == 1: out["%s-%d" % (s, 1 + sum(k.startswith(s + "-") for k in out))] = (ct, mine[0])
    return out


def bone_3mm(base, gt):
    """spine_verse.bone_check on the 3 mm grid of a kept scan."""
    h = json.load(open(base + ".prep.json"))["net"]
    a = np.frombuffer(gzip.open(base + ".net.gz").read(), "<i2").reshape(h["nz"], h["ny"], h["nx"])
    return sv.bone_check(a, [h["s"]] * 3, h["origin"], gt)


def place_again(z, pair, gtf):
    """Rewrites the expert centroids of a kept scan, reading only the image's header and the labels."""
    old = json.load(open(gtf))
    with z.open(pair[0]) as f:
        head = f.read(1 << 16)
    if head[:2] == b"\x1f\x8b":
        head = zlib.decompressobj(31).decompress(head)
    shape, aff = sv.nifti_geometry(head)
    gt = sv.centroids_lps(json.loads(z.read(pair[1])), aff, shape)
    if [g for g, _ in gt] != [l["name"] for l in old["levels"]]:
        raise ValueError("other labels than before: " + gtf)
    moved = max(float(np.linalg.norm(np.subtract(c, l["c"]))) for (_, c), l in zip(gt, old["levels"]))
    old["levels"] = [{"name": g, "c": [round(v, 1) for v in c]} for g, c in gt]
    old["info"]["frame"] = "image"
    old["info"]["bone_hu_3mm"] = round(bone_3mm(gtf[:-8], gt))
    json.dump(old, open(gtf, "w"))
    print("  %s: tilted %.1f degrees, centroids moved by up to %.0f mm, bone %d HU (was %d)" % (os.path.basename(gtf)[:-8], old["info"]["oblique_deg"], moved, old["info"]["bone_hu_3mm"], old["info"]["bone_hu"]), flush=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("store"); ap.add_argument("--set", required=True); ap.add_argument("--shard", default="0/1")
    ap.add_argument("--more", action="store_true", help="second and later scans of people who have several")
    ap.add_argument("--java", required=True); ap.add_argument("--minutes", type=float, default=90)
    a = ap.parse_args()
    i, n = map(int, a.shard.split("/"))
    os.makedirs(a.store, exist_ok=True)
    z = zipfile.ZipFile(sv.RangeFile(sv.BASE % a.set))
    pairs = sv.pair_members(z.namelist())
    if a.more: pairs = more(z.namelist(), pairs)
    mine = list(pairs)[i::n]
    print("%s: %d labelled scans, %d in this part" % (a.set, len(pairs), len(mine)), flush=True)
    t_end, left = time.time() + 60 * a.minutes, 0
    for s in mine:
        case = a.set + "_" + s
        gtf = os.path.join(a.store, case + "_gt.json")
        if os.path.exists(gtf):
            if json.load(open(gtf))["info"].get("frame") != "image":      # kept before the centroids of tilted scans were right
                place_again(z, pairs[s], gtf)
            continue
        if time.time() > t_end:
            left += 1; continue
        t0 = time.time()
        try:
            ct, ctd = pairs[s]
            data = z.read(ct); t1 = time.time()
            arr, aff = sv.read_nifti(data)
            labels = json.loads(z.read(ctd))
            gt = sv.centroids_lps(labels, aff, (arr.shape[2], arr.shape[1], arr.shape[0]))
            extra = sorted(int(e["label"]) for e in labels if "label" in e and int(e["label"]) not in sv.NAMES)
            b, sp, origin = sv.to_lps(arr, aff)
            sp0 = [round(x, 2) for x in sp]
            b, sp, origin = sv.shrink(b, sp, origin)
            hu = sv.bone_check(b, sp, origin, gt)
            with tempfile.TemporaryDirectory() as d:
                base = os.path.join(d, case)
                np.clip(np.rint(b), -1024, 32767).astype("<i2").tofile(base + ".raw")
                json.dump({"nx": b.shape[2], "ny": b.shape[1], "nz": b.shape[0], "sp": sp, "origin": origin}, open(base + ".json", "w"))
                size = b.shape
                del arr, b, data
                subprocess.run(shlex.split(a.java) + ["com.insula.dicomviewer.SpinePrep", base], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                for e in (".vol.gz", ".net.gz", ".prep.json"):
                    subprocess.run(["mv", base + e, os.path.join(a.store, case + e)], check=True)
            info = {"source": "VerSe (CC BY-SA 4.0)", "oblique_deg": round(sv.oblique(aff), 1), "bone_hu": round(hu), "spacing": sp0, "size_zyx": size, "frame": "image", "bone_hu_3mm": round(bone_3mm(os.path.join(a.store, case), gt)), "other_labels": extra}
            json.dump({"levels": [{"name": g, "c": [round(v, 1) for v in c]} for g, c in gt], "info": info}, open(gtf, "w"))
            print("  %s: %s to %s, %d levels, bone %.0f HU, %.0f + %.0f s %s" % (case, gt[0][0], gt[-1][0], len(gt), hu, t1 - t0, time.time() - t1, extra or ""), flush=True)
        except Exception as e:
            print("  left out %s: %s" % (case, e), flush=True)
    print("%d not downloaded in the time allowed" % left)


if __name__ == "__main__":
    main()
