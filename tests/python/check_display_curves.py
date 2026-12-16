# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compares Insula's grayscale display pipeline with pydicom and the formulas of DICOM PS3.3 C.11.

Input: the DUMP lines DisplayCurvesTest prints and the directory it wrote. For each file, Insula's modality values
must match pydicom's apply_modality_lut, and Insula's default display (8-bit) must match, within 1 gray level,
pydicom's apply_voi_lut (for a VOI LUT, scaled to 0..255 by the LUT's bits) or the window formula of the file's
VOI LUT Function, inverted for MONOCHROME1 or Presentation LUT Shape INVERSE.
"""
import os
import sys
import warnings

import numpy as np
import pydicom
from pydicom.pixels import apply_modality_lut, apply_voi_lut

warnings.filterwarnings("ignore")
# Lossy transfer syntaxes: decoders may round differently by a level or so (tests/python/compare_pixels.py checks them)
LOSSY = {"1.2.840.10008.1.2.4.50", "1.2.840.10008.1.2.4.51", "1.2.840.10008.1.2.4.81", "1.2.840.10008.1.2.4.91",
         "1.2.840.10008.1.2.4.203"}


def window(x, c, w, fn):
    if fn == 2:   # SIGMOID
        return 255.0 / (1 + np.exp(-4 * (x - c) / w))
    if fn == 1:   # LINEAR_EXACT
        return np.where(x <= c - w / 2, 0, np.where(x > c + w / 2, 255, ((x - c) / w + 0.5) * 255))
    lo, hi = c - 0.5 - (w - 1) / 2, c - 0.5 + (w - 1) / 2   # LINEAR
    return np.where(x <= lo, 0, np.where(x > hi, 255, ((x - (c - 0.5)) / (w - 1) + 0.5) * 255))


def main(dump, out):
    checked = failed = 0
    for line in open(dump):
        if not line.startswith("DUMP "):
            continue
        p = line.split()
        path, w, h, mode, c, ww, fn, inv = p[1], int(p[2]), int(p[3]), p[4], float(p[5]), float(p[6]), int(p[7]), p[8] == "true"
        name = os.path.basename(path)
        try:
            ds = pydicom.dcmread(path)
            arr = ds.pixel_array
        except Exception as e:   # pydicom can't decode it here (missing codec): nothing to compare with
            print("skip", name, "-", type(e).__name__)
            continue
        if arr.ndim != 2 or arr.shape != (h, w):
            print("skip", name, "- frame shape", arr.shape)
            continue
        mod = apply_modality_lut(arr, ds).astype(np.float64)
        ours_mod = np.fromfile(os.path.join(out, name + ".mod"), dtype="<f4").reshape(h, w)
        ours = np.fromfile(os.path.join(out, name + ".gray"), dtype=np.uint8).reshape(h, w).astype(np.int32)
        if mode == "lut":
            item = ds.VOILUTSequence[0]
            bits = int(item.LUTDescriptor[2])
            raw = apply_voi_lut(ours_mod.astype(np.int64), ds, index=0, prefer_lut=True).astype(np.float64)
            biggest = int(np.max(item.LUTData))
            while bits < 16 and biggest > 2 ** bits - 1:   # data using more bits than declared: scaled by the data
                bits += 1
            ref = np.round(raw * 255.0 / (2 ** bits - 1))
        else:
            # the window applied to Insula's own modality values, so a lossy decoder's rounding doesn't count here
            m = ours_mod.astype(np.float64)
            ref = np.trunc(window(m, c, ww, fn)) if fn != 2 else np.round(window(m, c, ww, fn))
        ref = np.clip(ref, 0, 255).astype(np.int32)
        if inv:
            ref = 255 - ref
        lossy = str(ds.file_meta.get("TransferSyntaxUID", "")) in LOSSY
        mod_err = float(np.mean(np.abs(mod - ours_mod))) if lossy else float(np.max(np.abs(mod - ours_mod)))
        gray_err = int(np.max(np.abs(ref - ours)))
        ok = mod_err < (1.0 if lossy else 1e-3 * max(1.0, float(np.max(np.abs(mod))))) and gray_err <= 1
        checked += 1
        failed += 0 if ok else 1
        print("%s %-40s %-6s modality %s diff %.4g, display max diff %d" % ("ok  " if ok else "FAIL", name, mode, "mean" if lossy else "max", mod_err, gray_err))
    print("checked %d files, %d failed" % (checked, failed))
    modes = [l.split()[4] for l in open(dump) if l.startswith("DUMP ")]
    if checked == 0 or failed:
        sys.exit(1)
    if "lut" not in modes:
        print("no file with a VOI LUT was checked")
        sys.exit(1)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
