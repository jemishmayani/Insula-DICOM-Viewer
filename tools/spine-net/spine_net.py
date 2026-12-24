#!/usr/bin/env python3
# Insula DICOM Viewer
# Copyright (C) 2026 Jemish Mayani
# SPDX-License-Identifier: GPL-3.0-or-later
"""Trains the small network that recognizes vertebrae for the spine labels (core SpineNet.java runs it in the app).

  spine_net.py split  <store>                          which scans train, tune and test the network
  spine_net.py train  <store> <checkpoint> --minutes N  trains, or carries on from the checkpoint
  spine_net.py export <checkpoint> <file>               writes the weights as the app reads them
  spine_net.py check  <file> <case> <dump>              compares SpineNet.java's output (SpineNetDump) with this one's

<store> holds what tests/python/spine_fetch.py keeps of the VerSe scans (3 mm grids and expert centroids).
Scans of the VerSe test sets, and of anyone who is also in them, never train the network or choose its settings.

Input: CT on a 3 mm grid as two channels (whole range and bone range), 0 in air. Output on a 6 mm grid: 8 sub-voxels
of a heat map of vertebra centres (so 3 mm), and the level of the vertebra each voxel belongs to (26 classes).
"""
import argparse, glob, gzip, json, math, os, re, struct, sys, time

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F

LEVELS = ["C%d" % i for i in range(1, 8)] + ["T%d" % i for i in range(1, 13)] + ["L%d" % i for i in range(1, 7)] + ["T13"]
NC = len(LEVELS)
STEP = 3.0


# ------------------------------------------------------------------------------------------------ network
class CB(nn.Module):
    """Convolution, batch norm, ReLU; the norm is folded into the convolution on export."""
    def __init__(s, a, b, k=3, st=1, act=True):
        super().__init__()
        s.c = nn.Conv3d(a, b, k, st, k // 2, bias=False); s.n = nn.BatchNorm3d(b, momentum=0.05); s.act = act

    def forward(s, x):
        x = s.n(s.c(x))
        return F.relu(x, inplace=True) if s.act else x


class Net(nn.Module):
    W = (24, 48, 96, 96)

    def __init__(s, w=W):
        super().__init__()
        a, b, c, d = w
        s.e1 = CB(2, a, 5, 2); s.r1 = CB(a, a)
        s.e2 = CB(a, b, 3, 2); s.r2 = CB(b, b)
        s.e3 = CB(b, c, 3, 2); s.r3 = CB(c, c); s.q3 = CB(c, c)
        s.e4 = CB(c, d, 3, 2); s.r4 = CB(d, d)
        s.u3 = CB(d, c, 1); s.d3 = CB(c, c)
        s.u2 = CB(c, b, 1); s.d2 = CB(b, b)
        s.u1 = CB(b, a, 1); s.d1 = CB(a, a)
        s.heat = nn.Conv3d(a, 8, 1)
        s.id2 = nn.Conv3d(b, NC, 1); s.id1 = nn.Conv3d(a, NC, 1)
        nn.init.constant_(s.heat.bias, -4.0)

    @staticmethod
    def up(x, like):
        x = F.interpolate(x, scale_factor=2, mode="nearest")
        return x[..., :like.shape[2], :like.shape[3], :like.shape[4]]

    def forward(s, x):
        x1 = s.e1(x)
        x1 = x1 + s.r1(x1)
        x2 = s.e2(x1); x2 = x2 + s.r2(x2)
        x3 = s.e3(x2); x3 = x3 + s.q3(s.r3(x3))
        x4 = s.e4(x3); x4 = x4 + s.r4(x4)
        y3 = x3 + s.up(s.u3(x4), x3); y3 = y3 + s.d3(y3)
        y2 = x2 + s.up(s.u2(y3), x2); y2 = y2 + s.d2(y2)
        y1 = x1 + s.up(s.u1(y2), x1); y1 = y1 + s.d1(y1)
        return s.heat(y1), s.id1(y1) + s.up(s.id2(y2), y1)


def channels(hu):
    """The two input channels from CT values; must match SpineNet.java."""
    return torch.stack([((hu + 1000) / 1000).clamp(0, 2), ((hu - 50) / 300).clamp(0, 3)], 1)


# ------------------------------------------------------------------------------------------------ scans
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

    @property
    def a(s):
        if s._a is None:
            s._a = np.frombuffer(gzip.open(s.path).read(), "<i2").reshape(s.shape)
        return s._a


def load(store):
    return [Scan(f[:-8]) for f in sorted(glob.glob(os.path.join(store, "*_gt.json")))]


def usable(s):
    """The expert centroids must lie on tissue at least as dense as soft bone (a few VerSe files have wrong coordinates)."""
    return len(s.names) >= 2 and s.info["bone_hu"] >= 20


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
            if any(s.names == t.names for t in seen): continue            # the same scan in two sets counts once
            seen.append(s)
        out[kind] += seen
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


# ------------------------------------------------------------------------------------------------ training samples
SIZE = (112, 64, 64)                                                # z y x voxels: 336 x 192 x 192 mm


def sample(s, rng, size=SIZE):
    """A randomly turned, scaled, cropped and degraded piece of a scan with its targets."""
    v = s.vox
    p = v[rng.integers(len(v))]                                      # a vertebra to be somewhere in the piece
    ctr = p + rng.normal(0, 1, 3) * np.array([9, 9, 0]) + np.array([0, -4, rng.uniform(-0.45, 0.45) * size[0]])
    if rng.random() < 0.06: ctr = np.array([rng.uniform(0, n) for n in s.shape[::-1]])     # anywhere: what isn't spine
    sc = np.exp(rng.normal(0, 0.09)) * np.exp(rng.normal(0, 0.04, 3))                    # smaller and larger people
    ax, ay, az = np.radians(rng.normal(0, [7, 5, 7]))
    Rx = np.array([[1, 0, 0], [0, math.cos(ax), -math.sin(ax)], [0, math.sin(ax), math.cos(ax)]])
    Ry = np.array([[math.cos(ay), 0, math.sin(ay)], [0, 1, 0], [-math.sin(ay), 0, math.cos(ay)]])
    Rz = np.array([[math.cos(az), -math.sin(az), 0], [math.sin(az), math.cos(az), 0], [0, 0, 1]])
    M = Rz @ Ry @ Rx @ np.diag(sc)                                   # piece voxel offset -> scan voxel offset
    if rng.random() < 0.5: M = M @ np.diag([-1, 1, 1])               # left and right swapped
    half = (np.array(size[::-1]) - 1) / 2
    # sample the scan
    dz, dy, dx = s.shape
    dims = np.array([dx, dy, dz], float)
    T = np.zeros((3, 4))
    T[:, :3] = (M @ np.diag(half)) / (dims[:, None] / 2)
    T[:, 3] = (ctr + 0.5) / (dims / 2) - 1
    # read only the part of the scan the piece needs
    corners = np.array([[a, b, c] for a in (-1, 1) for b in (-1, 1) for c in (-1, 1)]) * half
    cs = ctr + corners @ M.T
    lo = np.maximum(0, np.floor(cs.min(0)) - 2).astype(int); hi = np.minimum(dims, np.ceil(cs.max(0)) + 3).astype(int)
    if np.any(hi - lo < 4): return sample(s, rng, size)
    sub = s.a[lo[2]:hi[2], lo[1]:hi[1], lo[0]:hi[0]]
    d2 = (hi - lo).astype(float)
    T[:, :3] = (M @ np.diag(half)) / (d2[:, None] / 2)
    T[:, 3] = (ctr - lo + 0.5) / (d2 / 2) - 1
    vol = torch.from_numpy(sub.astype(np.float32) + 1024)[None, None]
    grid = F.affine_grid(torch.from_numpy(T[None]).float(), (1, 1) + tuple(size), align_corners=True)
    x = F.grid_sample(vol, grid, mode="bilinear", padding_mode="zeros", align_corners=False)[0, 0] - 1024
    # degrade: thick slices, soft bone, noise, a scan cropped close
    if rng.random() < 0.3:
        w = float(rng.uniform(0.15, 0.33)); k = torch.tensor([w, 1 - 2 * w, w]); ax_ = int(rng.integers(3)); sh = [1] * 5; sh[2 + ax_] = 3; pad = [0] * 3; pad[ax_] = 1
        x = F.conv3d(x[None, None], k.view(sh), padding=pad)[0, 0]
    if rng.random() < 0.4:                                            # bone density, contrast
        f = float(rng.uniform(0.6, 1.25)); x = torch.where(x > 60, 60 + (x - 60) * f, x)
    x = x + float(rng.normal(0, 12)) * (x > -900)
    if rng.random() < 0.6: x = x + torch.randn_like(x) * float(rng.uniform(5, 45))
    pts = (np.linalg.inv(M) @ (v - ctr).T).T + half                  # centres in the piece, x y z
    if rng.random() < 0.45:
        # a scan cropped close round the spine in x and y, or cut above or below
        near = pts[np.argmin(np.abs(pts[:, 2] - half[2]))]
        m = torch.zeros_like(x)
        w0, w1 = rng.uniform(9, 34, 2); a0, a1 = rng.uniform(12, 40), rng.uniform(7, 24)
        z0, z1 = 0, size[0]
        if rng.random() < 0.5: z0 = int(rng.integers(0, size[0] // 2))
        if rng.random() < 0.5: z1 = int(rng.integers(size[0] // 2, size[0]))
        sl = [slice(z0, z1), slice(max(0, int(near[1] - a0)), max(1, int(near[1] + a1))), slice(max(0, int(near[0] - w0)), max(1, int(near[0] + w1)))]
        if rng.random() < 0.3: sl[1] = slice(0, size[1])
        if rng.random() < 0.3: sl[2] = slice(0, size[2])
        m[tuple(sl)] = 1
        x = torch.where(m > 0, x, torch.full_like(x, -1024.0))
        keep = np.array([(sl[0].start <= q[2] < sl[0].stop) and (sl[1].start <= q[1] < sl[1].stop) and (sl[2].start <= q[0] < sl[2].stop) for q in pts])
        cut = (sl[0].start, sl[0].stop)
    else:
        keep = np.ones(len(pts), bool); cut = (0, size[0])
    return x, pts, keep, cut


def targets(s, pts, keep, cut, size=SIZE):
    """Heat (3 mm), its weight, and the level of each 6 mm voxel (-1 = not asked)."""
    nz, ny, nx = size
    heat = np.zeros(size, np.float32); w = np.ones(size, np.float32)
    lab = np.full((nz // 2, ny // 2, nx // 2), -1, np.int64); best = np.full(lab.shape, 1e9, np.float32)

    def box(c, r, dims):
        """Index ranges of the voxels within r of c (x y z), and their offsets from it."""
        sl = [slice(max(0, int(c[2 - d] - r)), min(dims[d], int(c[2 - d] + r) + 2)) for d in range(3)]
        g = np.ogrid[sl]
        return tuple(sl), g[2] - c[0], g[1] - c[1], g[0] - c[2]

    for i in range(len(pts)):
        x, y, z = pts[i]
        if not (-6 < x < nx + 6 and -6 < y < ny + 6 and -6 < z < nz + 6): continue
        sl, ex, ey, ez = box(pts[i], 7, size)
        d2 = ex ** 2 + ey ** 2 + ez ** 2
        inside = keep[i] and 0 <= x <= nx - 1 and 0 <= y <= ny - 1 and 0 <= z <= nz - 1
        if not inside or z - cut[0] < 2.5 or cut[1] - 1 - z < 2.5:
            w[sl][np.broadcast_to(d2 < 36, w[sl].shape)] = 0; continue
        heat[sl] = np.maximum(heat[sl], np.exp(-d2 / (2 * 1.4 ** 2)))
        sl, ex, ey, ez = box((pts[i] - 0.5) / 2, 3, lab.shape)        # 6 mm voxel i covers 3 mm voxels 2i and 2i + 1
        e = 4 * (ex ** 2 + ey ** 2 + (1.3 * ez) ** 2)
        t = (e < 25) & (e < best[sl])
        lab[sl][t] = s.cls[i]; best[sl][t] = e[t]
    # beyond the first and last labelled vertebra there may be one that the experts left out because the scan cuts it
    o = np.argsort(pts[:, 2])
    for end, nb, sg in ((o[-1], o[-2], 1), (o[0], o[1], -1)):
        if LEVELS[s.cls[end]] == "C1": continue
        if LEVELS[s.cls[end]] in ("L5", "L6") and sg < 0: continue
        d = pts[end] - pts[nb]
        q = pts[end] + d
        h = max(4, 0.65 * abs(d[2]))
        sl, ex, ey, ez = box(q, max(10, h), size)
        if w[sl].size: w[sl][(ex ** 2 + ey ** 2) / 100 + (ez / h) ** 2 < 1] = 0
    return heat, w, lab


def batch(scans, weights, rng, n):
    xs, hs, ws, ls = [], [], [], []
    for i in rng.choice(len(scans), n, p=weights):
        x, pts, keep, cut = sample(scans[i], rng)
        h, w, l = targets(scans[i], pts, keep, cut)
        xs.append(x); hs.append(torch.from_numpy(h)); ws.append(torch.from_numpy(w)); ls.append(torch.from_numpy(l))
    return channels(torch.stack(xs)), torch.stack(hs), torch.stack(ws), torch.stack(ls)


def shuffle8(h):
    """8 channels on the 6 mm grid -> 3 mm grid; channel = 4 * odd z + 2 * odd y + odd x."""
    b, _, z, y, x = h.shape
    return h.view(b, 2, 2, 2, z, y, x).permute(0, 4, 1, 5, 2, 6, 3).reshape(b, 2 * z, 2 * y, 2 * x)


def loss_of(net, x, h, w, l):
    ph, pi = net(x)
    p = shuffle8(ph)
    q = torch.sigmoid(p)
    pos = h > 0.95
    lp = F.logsigmoid(p); ln = F.logsigmoid(-p)
    lh = -(w * torch.where(pos, (1 - q) ** 2 * lp, (1 - h) ** 4 * q ** 2 * ln)).sum() / max(1.0, float(pos.sum()))
    li = F.cross_entropy(pi, l, ignore_index=-1) if (l >= 0).any() else pi.sum() * 0
    return lh, li


# ------------------------------------------------------------------------------------------------ using it
def pad16(a):
    return [(16 - n % 16) % 16 for n in a.shape]


@torch.no_grad()
def predict(net, a):
    """Heat (3 mm, 0..1) and level probabilities (6 mm) of a whole scan."""
    pz, py, px = pad16(a)
    x = torch.from_numpy(np.pad(a.astype(np.float32), ((0, pz), (0, py), (0, px)), constant_values=-1024))[None]
    h, i = net(channels(x))
    return torch.sigmoid(shuffle8(h))[0].numpy()[:a.shape[0], :a.shape[1], :a.shape[2]], torch.softmax(i[0], 0).numpy()


def quick_score(net, scans):
    """Share of expert vertebrae with a heat peak within 12 mm, and with the right level there taken alone (no counting)."""
    n = f = r1 = near = extra = 0
    for s in scans:
        h, p = predict(net, s.a)
        t = torch.from_numpy(h)[None, None]
        pk = ((F.max_pool3d(t, 5, 1, 2) == t) & (t > 0.2))[0, 0].nonzero().numpy()[:, ::-1].astype(float)
        used = 0
        for c, k in zip(s.vox, s.cls):
            n += 1
            if len(pk) and np.min(np.linalg.norm(pk - c, axis=1)) < 4: f += 1; used += 1
            z, y, x = [min(p.shape[1 + d] - 1, max(0, int(c[2 - d] // 2))) for d in range(3)]
            q = p[:, max(0, z - 1):z + 2, max(0, y - 1):y + 2, max(0, x - 1):x + 2].mean((1, 2, 3))
            r1 += int(q.argmax() == k); near += int(abs(int(q.argmax()) - int(k)) <= 1)
        extra += max(0, len(pk) - used)
    return "found %.1f%%, level alone right %.1f%%, within one %.1f%%, extra peaks %.1f per scan" % (100 * f / n, 100 * r1 / n, 100 * near / n, extra / len(scans))


def train(a):
    torch.manual_seed(int(time.time())); rng = np.random.default_rng()
    t0 = time.time()
    parts = split(load(a.store))
    tr = [s for s in parts["train"] if usable(s)]; tu = [s for s in parts["tune"] if usable(s)]
    # scans with many vertebrae, neck scans and rare anatomy come up more often
    wt = np.array([math.sqrt(len(s.names)) * (1.6 if "C4" in s.names else 1) * (1.8 if "T13" in s.names or "L6" in s.names else 1) for s in tr]); wt /= wt.sum()
    net = Net(); ema = Net(); ema.load_state_dict(net.state_dict())
    opt = torch.optim.AdamW(net.parameters(), lr=a.lr, weight_decay=1e-4)
    done = 0.0; step = 0
    if os.path.exists(a.ckpt):
        c = torch.load(a.ckpt, map_location="cpu"); net.load_state_dict(c["net"]); ema.load_state_dict(c["ema"]); opt.load_state_dict(c["opt"]); done, step = c["done"], c["step"]
        print("carrying on from step %d, %.0f minutes trained" % (step, done))
    print("%d parameters, %d threads" % (sum(p.numel() for p in net.parameters()), torch.get_num_threads()), flush=True)
    start, acc, last_eval = time.time(), [0, 0, 0], time.time()

    def save():
        torch.save({"net": net.state_dict(), "ema": ema.state_dict(), "opt": opt.state_dict(), "done": done + (time.time() - start) / 60, "step": step}, a.ckpt + ".tmp")
        os.replace(a.ckpt + ".tmp", a.ckpt)

    import concurrent.futures as cf
    pool = cf.ThreadPoolExecutor(2); seeds = np.random.SeedSequence().spawn(1)[0]
    mk = lambda: pool.submit(batch, tr, wt, np.random.default_rng(rng.integers(1 << 62)), a.batch)
    queue = [mk() for _ in range(3)]
    while time.time() - start < 60 * a.minutes:
        prog = min(1.0, (done + (time.time() - start) / 60) / a.total)
        lr = a.lr * min(1, (step + 1) / 200) * (0.02 + 0.98 * 0.5 * (1 + math.cos(math.pi * prog)))
        for g in opt.param_groups: g["lr"] = lr
        x, h, w, l = queue.pop(0).result(); queue.append(mk())
        net.train()
        lh, li = loss_of(net, x, h, w, l)
        opt.zero_grad(); (lh + li).backward()
        nn.utils.clip_grad_norm_(net.parameters(), 5.0); opt.step(); step += 1
        k = min(0.998, step / (step + 20))
        with torch.no_grad():
            for e, n in zip(ema.state_dict().values(), net.state_dict().values()):
                if e.dtype.is_floating_point: e.mul_(k).add_(n, alpha=1 - k)
                else: e.copy_(n)
        acc[0] += float(lh); acc[1] += float(li); acc[2] += 1
        if step % 100 == 0:
            print("step %d, %.0f min, heat %.3f, level %.3f, lr %.5f" % (step, done + (time.time() - start) / 60, acc[0] / acc[2], acc[1] / acc[2], lr), flush=True); acc = [0, 0, 0]
        if time.time() - last_eval > 60 * a.every:
            save(); ema.eval(); print("  tune: " + quick_score(ema, tu[::3]), flush=True); last_eval = time.time()
    save(); ema.eval()
    print("end, step %d. tune, every scan: %s" % (step, quick_score(ema, tu)), flush=True)


# ------------------------------------------------------------------------------------------------ export
def folded(cb):
    """The convolution with its batch norm worked in: (weights, bias)."""
    g = cb.n.weight / torch.sqrt(cb.n.running_var + cb.n.eps)
    return cb.c.weight * g.view(-1, 1, 1, 1, 1), cb.n.bias - cb.n.running_mean * g


ORDER = ["e1", "r1", "e2", "r2", "e3", "r3", "q3", "e4", "r4", "u3", "d3", "u2", "d2", "u1", "d1", "heat", "id2", "id1"]


def export(ckpt, path, net=None):
    """'ISN1', then for each layer: out, in, kernel size (int32), and for each output channel its bias and scale
    (float32) and its weights (int8; weight = scale * value). Big-endian, gzip."""
    if net is None:
        net = Net(); net.load_state_dict(torch.load(ckpt, map_location="cpu")["ema"])
    net.eval()
    out = bytearray(b"ISN1" + struct.pack(">i", len(ORDER)))
    with torch.no_grad():
        for n in ORDER:
            m = getattr(net, n)
            w, b = folded(m) if isinstance(m, CB) else (m.weight, m.bias)
            out += struct.pack(">iii", w.shape[0], w.shape[1], w.shape[2])
            for c in range(w.shape[0]):
                q = w[c].flatten().numpy().astype(np.float64); sc = max(1e-12, np.abs(q).max() / 127)
                out += struct.pack(">ff", float(b[c]), sc) + np.clip(np.rint(q / sc), -127, 127).astype(np.int8).tobytes()
    with open(path, "wb") as f: f.write(gzip.compress(bytes(out), 9, mtime=0))
    print("%s: %d bytes" % (path, os.path.getsize(path)))


def load_weights(path):
    """The network as the app has it."""
    d = gzip.open(path).read(); net = Net(); q = 8
    with torch.no_grad():
        for name in ORDER:
            o, i, k = struct.unpack(">iii", d[q:q + 12]); q += 12
            w = np.zeros((o, i, k, k, k), np.float32); b = np.zeros(o, np.float32); n = i * k ** 3
            for c in range(o):
                b[c], sc = struct.unpack(">ff", d[q:q + 8]); q += 8
                w[c] = (np.frombuffer(d, np.int8, n, q) * np.float32(sc)).reshape(i, k, k, k); q += n
            m = getattr(net, name)
            if isinstance(m, CB):
                m.c.weight.copy_(torch.from_numpy(w)); m.n.weight.fill_(1); m.n.running_var.fill_(1 - m.n.eps); m.n.running_mean.zero_(); m.n.bias.copy_(torch.from_numpy(b))
            else: m.weight.copy_(torch.from_numpy(w)); m.bias.copy_(torch.from_numpy(b))
    return net.eval()


@torch.no_grad()
def check(path, base, dump):
    net, s = load_weights(path), Scan(base)
    b = open(dump, "rb").read()
    x0, y0, nx, ny, nz = np.frombuffer(b, "<i4", 5); f = np.frombuffer(b, "<f4", offset=20)
    a = s.a[:, y0:y0 + ny, x0:x0 + nx]
    pz, py, px = pad16(a)
    h, i = net(channels(torch.from_numpy(np.pad(a.astype(np.float32), ((0, pz), (0, py), (0, px)), constant_values=-1024))[None]))
    h = torch.sigmoid(shuffle8(h))[0].numpy()[:nz, :ny, :nx]; i = i[0].numpy(); n = nx * ny * nz
    dh, di = np.abs(f[:n].reshape(nz, ny, nx) - h).max(), np.abs(f[n:].reshape(i.shape) - i).max()
    print("largest difference: heat %.2g, level %.2g" % (dh, di))
    sys.exit(0 if dh < 1e-3 and di < 1e-2 else "SpineNet.java and spine_net.py disagree")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("split"); p.add_argument("store")
    p = sub.add_parser("train"); p.add_argument("store"); p.add_argument("ckpt")
    p.add_argument("--minutes", type=float, default=300); p.add_argument("--total", type=float, default=600, help="minutes over which the learning rate falls to its end")
    p.add_argument("--batch", type=int, default=4); p.add_argument("--lr", type=float, default=2e-3); p.add_argument("--every", type=float, default=30)
    p = sub.add_parser("export"); p.add_argument("ckpt"); p.add_argument("path")
    p = sub.add_parser("check"); p.add_argument("path"); p.add_argument("case"); p.add_argument("dump")
    a = ap.parse_args()
    if a.cmd == "check": check(a.path, a.case, a.dump)
    elif a.cmd == "split": split(load(a.store))
    elif a.cmd == "train": train(a)
    elif a.cmd == "export": export(a.ckpt, a.path)


if __name__ == "__main__":
    main()
