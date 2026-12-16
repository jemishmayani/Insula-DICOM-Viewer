#!/usr/bin/env python3
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic CT of the trunk with known vertebral levels, for testing the spine and rib labels.

The phantom has a body wall (fat and muscle), lungs, a trachea that divides at the carina, and a vertebral column
(cortical shell and marrow, discs, spinal canal with its bony arch, spinous and transverse processes, ribs on the
thoracic vertebrae curving round the chest and sloping down, and a wide sacrum). The anatomy can be varied:
13 or 11 rib-bearing vertebrae, 6 lumbar vertebrae, a scoliotic curve, a stronger kyphosis, a carina one level
higher or lower, and the field of view cut to part of the spine.

It is far cleaner than a patient: passing here shows the numbering rules and the image analysis work on the
intended anatomy, not that real scans are labelled correctly (that needs labelled patient scans, spine_verse.py).

Writes <out>.raw (int16, x fastest), <out>.json (header for SpineEval) and <out>_gt.json (true levels).
Usage: spine_phantom.py <out base> [--thoracic 12] [--lumbar 5] [--cervical 3] [--fov T1:L5] [--scoliosis 0]
       [--kyphosis 12] [--carina 4] [--no-sacrum] [--no-pelvis] [--width 330] [--seed 1]
"""
import argparse, json, math, sys
import numpy as np

SP = 1.5  # voxel size, mm


def build_levels(nc, nt, nl):
    """Vertebrae from the head down: (name, body height, disc height below, half width, half depth, canal radius)."""
    lv = []
    for i in range(7 - nc + 1, 8):
        lv.append(("C%d" % i, 13.0, 5.0, 10.0, 8.0, 7.0))
    for i in range(1, nt + 1):
        f = (i - 1) / 11.0
        lv.append(("T%d" % i, 17 + 6 * min(f, 1.0), 5.0 + 1.0 * f, 13 + 6 * min(f, 1.0), 9.5 + 5 * min(f, 1.0), 7.0))
    for i in range(1, nl + 1):
        lv.append(("L%d" % i, 27.0, 9.0, 23.0, 16.5, 9.0))
    return lv


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--thoracic", type=int, default=12)
    ap.add_argument("--lumbar", type=int, default=5)
    ap.add_argument("--cervical", type=int, default=3, help="lowest cervical vertebrae included above T1")
    ap.add_argument("--fov", default="", help="first:last vertebra in the scan, e.g. T2:L1 (cut through their middles); last S takes in the sacrum")
    ap.add_argument("--scoliosis", type=float, default=0, help="sideways curve, mm at its apex")
    ap.add_argument("--kyphosis", type=float, default=12, help="backward thoracic curve, mm at its apex")
    ap.add_argument("--carina", type=int, default=4, help="the carina lies at the disc below this thoracic vertebra")
    ap.add_argument("--no-sacrum", action="store_true")
    ap.add_argument("--no-pelvis", action="store_true", help="leave out the iliac wings beside L5 and the sacrum")
    ap.add_argument("--width", type=float, default=330, help="field of view across, mm (a spine-centred scan is narrower)")
    ap.add_argument("--seed", type=int, default=1)
    a = ap.parse_args()
    rng = np.random.default_rng(a.seed)

    lv = build_levels(a.cervical, a.thoracic, a.lumbar)
    # stack the column from the sacrum (top at z = 0) upwards
    zs = []
    z = 0.0
    for name, h, disc, *_ in reversed(lv):
        z += disc
        zs.append((z, z + h))
        z += h
    zs.reverse()
    sac_top, sac_bot = 0.0, -55.0
    names = [l[0] for l in lv]
    tnames = [n for n in names if n.startswith("T")]
    ztop_all = zs[0][1] + 15
    zbot_all = sac_bot - 10 if not a.no_sacrum else zs[-1][0] - 10
    if a.fov:
        f0, f1 = a.fov.split(":")
        i0 = names.index(f0)
        ztop = (zs[i0][0] + zs[i0][1]) / 2 + 0.3 * (zs[i0][1] - zs[i0][0])
        if f1 == "S":  # down through the whole sacrum
            zbot = zbot_all
        else:
            i1 = names.index(f1)
            zbot = (zs[i1][0] + zs[i1][1]) / 2 - 0.3 * (zs[i1][1] - zs[i1][0])
    else:
        ztop, zbot = ztop_all, zbot_all
    span_t = max(1.0, zs[names.index(tnames[0])][1] - zs[names.index(tnames[-1])][0]) if tnames else 1.0
    zt_mid = (zs[names.index(tnames[0])][1] + zs[names.index(tnames[-1])][0]) / 2 if tnames else 0.0
    zcol_top, zcol_bot = zs[0][1], sac_bot

    def curve(zz):
        """Centre of the vertebral body at height zz: (x, y)."""
        t = (zz - zcol_bot) / (zcol_top - zcol_bot)
        x = a.scoliosis * math.sin(math.pi * t)
        y = a.kyphosis * math.cos(math.pi * (zz - zt_mid) / (1.2 * span_t)) if abs(zz - zt_mid) < 0.6 * span_t else 0.0
        return x, y

    nx = int(round(a.width / SP))
    ny = int(round(260 / SP))
    x0 = -(nx - 1) / 2 * SP
    y0 = -170.0
    nz = int(math.ceil((ztop - zbot) / SP))
    z0 = zbot
    X = x0 + np.arange(nx) * SP
    Y = y0 + np.arange(ny) * SP
    XX, YY = np.meshgrid(X, Y)  # [j, i]
    vol = np.full((nz, ny, nx), -1000.0, np.float32)

    def ring_t(i):  # rib ring size for thoracic vertebra i (1-based)
        return 70 + 60 * min(1.0, (i - 1) / 6.0) - (8 * (i - 9) if i > 9 else 0)

    car_z = None
    if a.carina <= len(tnames):
        k = names.index("T%d" % a.carina)
        car_z = zs[k][0] - lv[k][2] / 2  # middle of the disc below
    lung_top = zs[names.index("T1")][1] + 10 if tnames else -1e9
    lung_bot = zs[names.index(tnames[min(len(tnames) - 1, 9)])][0] if tnames else 1e9

    for k in range(nz):
        zz = z0 + k * SP
        cxs, cys = curve(zz)
        s = vol[k]
        # body wall: fat and muscle; the back lies about 70 mm behind the canal
        wy = -30.0
        r = (XX / 165) ** 2 + ((YY - wy) / 125) ** 2
        s[r < 1] = -100
        r2 = (XX / 150) ** 2 + ((YY - wy) / 110) ** 2
        s[r2 < 1] = 45
        # lungs within the chest
        if lung_bot < zz < lung_top:
            sz = min(1.0, (lung_top - zz) / 50.0)
            for side in (-1, 1):
                q = ((XX - side * 75 - cxs) / (48 * (0.5 + 0.5 * sz))) ** 2 + ((YY + 30) / (62 * (0.5 + 0.5 * sz))) ** 2
                s[q < 1] = -870
        # trachea above the carina, main bronchi for 40 mm below it
        if car_z is not None:
            if zz >= car_z:
                s[(XX - cxs) ** 2 + (YY - (cys - 38)) ** 2 < 8.5 ** 2] = -1000
            elif zz > car_z - 40:
                d = car_z - zz
                for side in (-1, 1):
                    s[(XX - cxs - side * (5 + 0.55 * d)) ** 2 + (YY - (cys - 38)) ** 2 < 6.0 ** 2] = -1000

    def stamp_ellipse(k, cx, cy, ax, by, val, only_if_above=None):
        m = ((XX - cx) / ax) ** 2 + ((YY - cy) / by) ** 2 < 1
        vol[k][m] = val

    gt = []
    kk = lambda zz: int(round((zz - z0) / SP))
    for idx, (name, h, disc, hw, hd, rc) in enumerate(lv):
        zlo, zhi = zs[idx]
        zm = (zlo + zhi) / 2
        cxm, cym = curve(zm)
        if zbot <= zm <= ztop:
            gt.append({"name": name, "c": [cxm, cym, zm]})
        tpl = 25 if name.startswith("C") else 40 if name.startswith("T") else 45
        for k in range(max(0, kk(zlo - disc)), min(nz, kk(zhi) + 1)):
            zz = z0 + k * SP
            cx, cy = curve(zz)
            if zz < zlo:  # disc
                stamp_ellipse(k, cx, cy, hw, hd, 85)
                continue
            stamp_ellipse(k, cx, cy, hw, hd, 700)
            stamp_ellipse(k, cx, cy, hw - 1.5, hd - 1.5, 220)
            ccy = cy + hd + rc + 1
            # arch round the canal (behind the body): ring rc..rc+5, behind the body's back
            d = np.hypot(XX - cx, YY - ccy)
            arch = (d >= rc) & (d < rc + 5) & (YY > cy + hd - 1)
            vol[k][arch] = 650
            vol[k][(d < rc)] = 15
            t = (zz - zlo) / h
            if t > 0.4:  # spinous process
                vol[k][(np.abs(XX - cx) < 3) & (YY > ccy + rc) & (YY < ccy + rc + 32)] = 600
            if t > 0.45:  # transverse processes, upper half of the vertebra
                vol[k][(np.abs(XX - cx) > rc + 2) & (np.abs(XX - cx) < tpl) & (np.abs(YY - ccy - 2) < 4.5)] = 600
    # sacrum: wide bone with its canal
    if not a.no_sacrum:
        for k in range(max(0, kk(sac_bot)), min(nz, kk(sac_top) + 1)):
            zz = z0 + k * SP
            cx, cy = curve(zz)
            w = 52 - 20 * (sac_top - zz) / 55
            stamp_ellipse(k, cx, cy + 4, w, 18, 650)
            stamp_ellipse(k, cx, cy + 4, w - 2, 16, 230)
            ccy = cy + 4 + 18 + 7
            d = np.hypot(XX - cx, YY - ccy)
            vol[k][(d >= 6) & (d < 11) & (YY > cy + 18)] = 650
            vol[k][d < 6] = 15
    # iliac wings: curved plates beside L5 and the sacrum, separate from it (the sacroiliac joints)
    if not a.no_sacrum and not a.no_pelvis:
        l5 = [i for i, n in enumerate(names) if n.startswith("L")][-1]
        ztop_il = (zs[l5][0] + zs[l5][1]) / 2
        for k in range(max(0, kk(sac_bot - 15)), min(nz, kk(ztop_il) + 1)):
            zz = z0 + k * SP
            cx, cy = curve(zz)
            for side in (-1, 1):
                e = ((XX - cx - side * 100) / 48) ** 2 + ((YY - cy - 5) / 38) ** 2
                plate = (e < 1) & (e > 0.62) & ((XX - cx) * side > 57)
                vol[k][plate] = np.maximum(vol[k][plate], 300)
                vol[k][plate & ((e > 0.9) | (e < 0.7))] = 650
    # ribs: tubes from the vertebra round the chest, sloping down
    tlist = [(i, names.index("T%d" % i)) for i in range(1, len(tnames) + 1)]
    for i, idx in tlist:
        name, h, disc, hw, hd, rc = lv[idx]
        zlo, zhi = zs[idx]
        zr = zhi - 0.3 * h
        A = ring_t(min(i, 12))
        phi_end = 2.6 if i <= 7 else 2.3 if i <= 10 else 1.6 if i == len(tnames) - 1 else 1.15 if i == len(tnames) else 2.2
        drop = 35 + 2 * min(i, 10)
        cx0, cy0 = curve(zr)
        ccy = cy0 + hd + rc + 1
        B = 0.55 * A + 10
        yc = ccy + 8 - B
        phi0 = math.asin(min(0.9, 30 / A))
        pts = []
        # head and neck: from the side of the body out to the transverse process
        for u in np.linspace(0, 1, 20):
            pts.append((hw * 0.9 + u * (30 - hw * 0.9), cy0 + hd * 0.6 + u * (ccy + 8 - B * (1 - math.cos(phi0)) - cy0 - hd * 0.6), zr))
        n = int(A * (phi_end - phi0) / 1.0)
        for u in np.linspace(0, 1, max(2, n)):
            ph = phi0 + u * (phi_end - phi0)
            pts.append((A * math.sin(ph), yc + B * math.cos(ph), zr - drop * min(1.0, u * 1.3)))
        for side in (-1, 1):
            for (px, py, pz) in pts:
                cx, cy = curve(pz)
                px = cx + side * px
                k = kk(pz)
                rr = 4.5
                for dk in range(-3, 4):
                    kq = k + dk
                    if kq < 0 or kq >= nz:
                        continue
                    dz = dk * SP
                    if abs(dz) > rr:
                        continue
                    rad = math.sqrt(rr * rr - dz * dz)
                    i0 = max(0, int((px - rad - x0) / SP)); i1 = min(nx, int((px + rad - x0) / SP) + 2)
                    j0 = max(0, int((py - rad - y0) / SP)); j1 = min(ny, int((py + rad - y0) / SP) + 2)
                    if i0 >= i1 or j0 >= j1:
                        continue
                    sub = vol[kq, j0:j1, i0:i1]
                    dd = (XX[j0:j1, i0:i1] - px) ** 2 + (YY[j0:j1, i0:i1] - py) ** 2
                    core = dd < (rad - 1.5) ** 2
                    shell = (dd < rad * rad) & ~core
                    sub[shell] = np.maximum(sub[shell], 650)
                    sub[core & (sub < 250)] = 250
    vol += rng.normal(0, 12, vol.shape).astype(np.float32)
    vol = np.clip(vol, -1024, 3071).astype("<i2")
    vol.tofile(a.out + ".raw")
    hdr = {"nx": nx, "ny": ny, "nz": nz, "sp": [SP, SP, SP], "origin": [x0, y0, z0], "dirs": [[1, 0, 0], [0, 1, 0], [0, 0, 1]],
           "source": "spine_phantom.py " + " ".join(sys.argv[2:])}
    json.dump(hdr, open(a.out + ".json", "w"))
    info = {"thoracic": a.thoracic, "lumbar": a.lumbar, "scoliosis": a.scoliosis, "fov": a.fov or "full",
            "sacrum": not a.no_sacrum, "pelvis": not (a.no_sacrum or a.no_pelvis), "carina_after": "T%d" % a.carina}
    json.dump({"levels": gt, "info": info}, open(a.out + "_gt.json", "w"), indent=1)
    print("%s: %d x %d x %d, levels in scan %s-%s" % (a.out, nx, ny, nz, gt[0]["name"], gt[-1]["name"]))


if __name__ == "__main__":
    main()
