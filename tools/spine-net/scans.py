#!/usr/bin/env python3
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""The VerSe scans kept by tests/python/spine_fetch.py, and which of them train, tune and test the vertebra network.

  scans.py <store>                 counts of each part
  scans.py <store> same35|tune|test  the case paths of one part, for SpineEval and SpineCount

Scans of the VerSe test sets, and of anyone who is also in them, never train the network or choose its settings.
"""
import glob, gzip, json, os, sys

import numpy as np

LEVELS = ["C%d" % i for i in range(1, 8)] + ["T%d" % i for i in range(1, 13)] + ["L%d" % i for i in range(1, 7)] + ["T13"]
NC = len(LEVELS)
STEP = 3.0


class Scan:
    def __init__(s, base):
        s.case = os.path.basename(base)
        g = json.load(open(base + "_gt.json"))
        h = json.load(open(base + ".prep.json"))["net"]
        s.org = np.array(h["origin"]); s.shape = (h["nz"], h["ny"], h["nx"])
        s.path = base + ".net.gz"; s._a = None
        s.names = [l["name"] for l in g["levels"]]
        s.cls = np.array([LEVELS.index(n) for n in s.names])
        s.mm = np.array([l["c"] for l in g["levels"]], float).reshape(-1, 3)       # x y z, patient mm
        s.vox = (s.mm - s.org) / STEP                                               # voxel units, x y z
        s.info = g["info"]
        s.set, _, s.subject = s.case.partition("_")
        s.subject = s.subject.split("-")[0]                                         # verse500-1: a second scan of verse500

    @property
    def a(s):
        if s._a is None:
            s._a = np.frombuffer(gzip.open(s.path).read(), "<i2").reshape(s.shape)
        return s._a


def load(store):
    return [Scan(f[:-8]) for f in sorted(glob.glob(os.path.join(store, "*_gt.json")))]


def usable(s):
    """The expert centroids must lie on tissue at least as dense as soft bone (a few VerSe files have wrong coordinates)."""
    return len(s.names) >= 2 and s.info.get("bone_hu_3mm", s.info["bone_hu"]) >= 20


def groups(scans):
    """Joins scans of one person: the same VerSe subject, or the same labels at the same distances."""
    parent = list(range(len(scans)))
    def find(i):
        while parent[i] != i: i = parent[i]
        return i
    sig = [np.linalg.norm(np.diff(s.mm, axis=0), axis=1) for s in scans]
    twins = []
    for i in range(len(scans)):
        for j in range(i):
            same = scans[i].subject == scans[j].subject
            twin = scans[i].names == scans[j].names and len(sig[i]) >= 3 and np.max(np.abs(sig[i] - sig[j])) < 1.0
            if twin and not same: twins.append((scans[i].case, scans[j].case))
            if same or twin: parent[find(i)] = find(j)
    return [find(i) for i in range(len(scans))], twins


FIRST20 = {"verse19validation": 20, "verse20validation": 20}


def split(scans, quiet=False):
    """{'train', 'tune', 'same35', 'test'}: lists of scans, no person in two of them."""
    g, twins = groups(scans)
    by = {}
    for s, k in zip(scans, g): by.setdefault(k, []).append(s)
    names = {k: sorted(s.subject for s in scans if s.set == k) for k in FIRST20}
    first = {(k, n) for k, c in FIRST20.items() for n in names[k][:c]}
    out = {"train": [], "tune": [], "same35": [], "test": []}
    for ss in by.values():
        kinds = {"same35" if (s.set, s.subject) in first else "test" if s.set.endswith("test") else "tune" if s.set.endswith("validation") else "train" for s in ss}
        kind = next(k for k in ("same35", "test", "tune", "train") if k in kinds)
        seen = []
        for s in ss:
            if kind == "same35" and (s.set, s.subject) not in first: continue
            if kind == "test" and not s.set.endswith("test"): continue
            if any(s.names == t.names and np.abs(np.diff(s.mm, axis=0) - np.diff(t.mm, axis=0)).max() < 2 for t in seen): continue   # the same scan in two sets counts once
            seen.append(s)
        out[kind] += seen
    # half of the scans left in the validation sets train the network too: there are few of them
    out["train"] += out["tune"][::2]; out["tune"] = out["tune"][1::2]
    if not quiet:
        print("same person in two sets under different names: %d" % len(twins), twins[:10])
        for k, v in out.items():
            u = [s for s in v if usable(s)]
            n = {}
            for s in u:
                for x in s.names: n[x] = n.get(x, 0) + 1
            print("%s: %d scans, %d usable, %d vertebrae; %s" % (k, len(v), len(u), sum(n.values()), " ".join("%s:%d" % (x, n.get(x, 0)) for x in LEVELS)))
        gap = {}
        for s in out["train"]:
            if usable(s):
                for a, b, d in zip(s.names, s.names[1:], np.linalg.norm(np.diff(s.mm, axis=0), axis=1)): gap.setdefault(a + "-" + b, []).append(d)
        print("mean distance between neighbours on the training scans, mm (SpineNet.GAP): " + ", ".join("%s %.1f (sd %.1f, n %d)" % (k, np.mean(v), np.std(v), len(v)) for k, v in gap.items()))
    return out


if __name__ == "__main__":
    parts = split(load(sys.argv[1]), quiet=len(sys.argv) > 2)
    if len(sys.argv) > 2:
        # the first tests of the labels left out 5 of the 40 scans of same35, by their softer bone at the expert centroids
        print(" ".join(s.path[:-7] for s in parts[sys.argv[2]] if usable(s) and (sys.argv[2] != "same35" or s.info["bone_hu"] >= 100)))
