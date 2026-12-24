#!/usr/bin/env python3
"""Prepares VerSe public CT scans (expert vertebra labels) for the spine label test.

VerSe (Sekuboyina et al., Medical Image Analysis 2021; Löffler et al., Radiology: AI 2020; https://github.com/anjany/verse)
is released under CC BY-SA 4.0. The scans are downloaded into a cache folder and are never committed to this repository.

  spine_verse.py <cache dir> <work dir> [--limit N] [--sets verse19validation,verse20validation] [--local DIR]

For each scan it writes <work dir>/<case>.raw + .json (the format SpineEval reads: int16, x fastest, patient LPS order)
and <case>_gt.json with the expert centroids as patient LPS millimetres. Only the scans needed are read out of the
large zip files, by HTTP range requests, so a run does not download whole archives. With --local, an already
unpacked VerSe folder is used instead and nothing is downloaded.

Each case is checked: the CT values at the expert centroids must look like bone, which catches a wrong orientation or
coordinate convention before any scoring. Cases that fail the check are left out and listed; if most cases fail, the
script stops with an error because the conversion itself must be wrong.
"""
import argparse, gzip, io, json, os, re, struct, sys, time, urllib.request, zipfile

import numpy as np

BASE = "https://s3.bonescreen.de/public/VerSe-complete/dataset-%s.zip"
NAMES = {**{i: "C%d" % i for i in range(1, 8)}, **{i + 7: "T%d" % i for i in range(1, 13)},
         **{i + 19: "L%d" % i for i in range(1, 7)}, 28: "T13"}       # 26 sacrum, 27 coccyx: not labelled in VerSe
MIN_SP = 1.0                                                           # scans are averaged down to about 1 mm


class RangeFile(io.RawIOBase):
    """A read-only, seekable view of a file on a web server that honours Range requests (enough for zipfile)."""
    CHUNK = 32 << 20

    def __init__(self, url):
        self.url, self.pos, self.buf, self.buf_at = url, 0, b"", 0
        req = urllib.request.Request(url, method="HEAD")
        with urllib.request.urlopen(req, timeout=120) as r:
            self.size = int(r.headers["Content-Length"])
            if r.headers.get("Accept-Ranges", "bytes") != "bytes":
                raise IOError("server does not accept range requests: " + url)

    def seekable(self): return True
    def readable(self): return True
    def tell(self): return self.pos

    def seek(self, off, whence=0):
        self.pos = off if whence == 0 else self.pos + off if whence == 1 else self.size + off
        return self.pos

    def _fetch(self, start, n):
        end = min(self.size, start + n) - 1
        for attempt in range(5):
            try:
                req = urllib.request.Request(self.url, headers={"Range": "bytes=%d-%d" % (start, end)})
                with urllib.request.urlopen(req, timeout=300) as r:
                    data = r.read()
                if r.status != 206 and not (start == 0 and len(data) == self.size):
                    raise IOError("no partial content (HTTP %d)" % r.status)
                return data
            except Exception as e:                                        # retry a dropped connection
                if attempt == 4:
                    raise
                print("  retrying download (%s)" % e, file=sys.stderr)

    def read(self, n=-1):
        if n is None or n < 0:
            n = self.size - self.pos
        n = max(0, min(n, self.size - self.pos))
        if n == 0:
            return b""
        if not (self.buf_at <= self.pos and self.pos + n <= self.buf_at + len(self.buf)):
            self.buf, self.buf_at = self._fetch(self.pos, max(n, self.CHUNK if n > 1 << 20 else 1 << 17)), self.pos
        out = self.buf[self.pos - self.buf_at:self.pos - self.buf_at + n]
        self.pos += len(out)
        return out

    def readinto(self, b):
        d = self.read(len(b)); b[:len(d)] = d
        return len(d)


# ---------------------------------------------------------------------------------------------------- NIfTI reading
DTYPES = {2: "u1", 4: "i2", 8: "i4", 16: "f4", 64: "f8", 256: "i1", 512: "u2", 768: "u4"}


def nifti_geometry(data):
    """((nx, ny, nz), 4x4 affine voxel (i, j, k) -> RAS mm) from the header of an uncompressed NIfTI-1 file."""
    e = "<" if struct.unpack("<i", data[:4])[0] == 348 else ">"
    if struct.unpack(e + "i", data[:4])[0] != 348:
        raise ValueError("not a NIfTI-1 file")
    dim = struct.unpack(e + "8h", data[40:56])
    pix = struct.unpack(e + "8f", data[76:108])
    qcode, scode = struct.unpack(e + "2h", data[252:256])
    if scode > 0:
        aff = np.array(struct.unpack(e + "12f", data[280:328]) + (0, 0, 0, 1), float).reshape(4, 4)
    elif qcode > 0:
        b, c, d = struct.unpack(e + "3f", data[256:268])
        qx, qy, qz = struct.unpack(e + "3f", data[268:280])
        a2 = max(0.0, 1.0 - (b * b + c * c + d * d)); aa = np.sqrt(a2)
        R = np.array([[aa*aa+b*b-c*c-d*d, 2*(b*c-aa*d), 2*(b*d+aa*c)],
                      [2*(b*c+aa*d), aa*aa+c*c-b*b-d*d, 2*(c*d-aa*b)],
                      [2*(b*d-aa*c), 2*(c*d+aa*b), aa*aa+d*d-c*c-b*b]])
        qfac = -1.0 if pix[0] < 0 else 1.0
        aff = np.eye(4); aff[:3, :3] = R * np.array([pix[1], pix[2], pix[3] * qfac]); aff[:3, 3] = (qx, qy, qz)
    else:
        aff = np.diag([pix[1], pix[2], pix[3], 1.0])
    return (dim[1], dim[2], max(1, dim[3])), aff


def read_nifti(data):
    """Returns (array indexed [k, j, i], 4x4 affine voxel (i, j, k) -> RAS mm) from the bytes of a .nii or .nii.gz."""
    if data[:2] == b"\x1f\x8b":
        data = gzip.decompress(data)
    (nx, ny, nz), aff = nifti_geometry(data)
    e = "<" if struct.unpack("<i", data[:4])[0] == 348 else ">"
    dtype = struct.unpack(e + "h", data[70:72])[0]
    off = int(struct.unpack(e + "f", data[108:112])[0])
    slope, inter = struct.unpack(e + "2f", data[112:120])
    if dtype not in DTYPES:
        raise ValueError("unsupported NIfTI data type %d" % dtype)
    a = np.frombuffer(data, dtype=e + DTYPES[dtype], count=nx * ny * nz, offset=off).reshape(nz, ny, nx)
    if slope not in (0.0, 1.0) or inter != 0.0:
        a = a.astype(np.float32) * np.float32(slope or 1.0) + np.float32(inter)      # single precision: big scans fill the memory
    return a, aff


def axcodes(aff):
    """nibabel-style orientation letters (towards which direction each voxel axis i, j, k increases)."""
    out = []
    for col in range(3):
        v = aff[:3, col]; w = int(np.argmax(np.abs(v)))
        out.append(("R", "A", "S")[w] if v[w] > 0 else ("L", "P", "I")[w])
    return out


OPP = {"R": "L", "L": "R", "A": "P", "P": "A", "S": "I", "I": "S"}


def lps_frame(aff, shape_ijk):
    """How the voxel axes map onto the patient's: for each of x (left), y (back) and z (head) its voxel axis, whether that
    runs the other way, and the voxel spacing; and the LPS mm of the first voxel after reordering.

    A tilted scan keeps its own axes: the image is handled as if it were straight, so everything else in it (the expert
    centroids too) must be placed with this frame and not with the affine. Using the affine for the centroids put them up
    to 40 mm beside the vertebrae on scans tilted by a few degrees, in the tests up to December 2026."""
    codes = axcodes(aff)
    vox_axis, flip = [], []
    for w in ("L", "P", "S"):
        for ax, c in enumerate(codes):
            if c == w or c == OPP[w]:
                vox_axis.append(ax); flip.append(c != w); break
    if sorted(vox_axis) != [0, 1, 2]:
        raise ValueError("cannot read orientation %s" % "".join(codes))
    first = [0, 0, 0]
    for n in range(3):
        if flip[n]:
            first[vox_axis[n]] = shape_ijk[vox_axis[n]] - 1
    ras = aff @ np.array(first + [1.0])
    return vox_axis, flip, [float(np.linalg.norm(aff[:3, vox_axis[n]])) for n in range(3)], [-ras[0], -ras[1], ras[2]]


def to_lps(a, aff):
    """Reorders and flips the array so that x points to the patient's left, y to the back, z to the head.
    Returns (array [z, y, x], spacing (x, y, z), LPS mm of the first voxel)."""
    vox_axis, flip, sp, origin = lps_frame(aff, (a.shape[2], a.shape[1], a.shape[0]))
    # array is [k, j, i] -> transpose to [z, y, x] in LPS terms: array axis for voxel axis v is 2 - v
    b = np.transpose(a, (2 - vox_axis[2], 2 - vox_axis[1], 2 - vox_axis[0]))
    return b[tuple(slice(None, None, -1) if flip[2 - n] else slice(None) for n in range(3))], sp, origin          # n=0 is z


def oblique(aff):
    """Largest angle in degrees between a voxel axis and the nearest patient axis."""
    worst = 0.0
    for col in range(3):
        v = aff[:3, col] / np.linalg.norm(aff[:3, col])
        worst = max(worst, np.degrees(np.arccos(min(1.0, np.max(np.abs(v))))))
    return worst


def shrink(b, sp, origin):
    """Averages blocks of voxels so no spacing is below about MIN_SP (the labels work on 2 mm voxels anyway)."""
    f = [max(1, int(MIN_SP / s + 0.25)) for s in sp]          # spacing x, y, z
    if f == [1, 1, 1]:
        return b, sp, origin
    nz, ny, nx = (b.shape[0] // f[2]) * f[2], (b.shape[1] // f[1]) * f[1], (b.shape[2] // f[0]) * f[0]
    c = np.empty((nz // f[2], ny // f[1], nx // f[0]), np.float32)
    for k in range(len(c)):                                    # slab by slab, to save memory
        c[k] = b[k * f[2]:(k + 1) * f[2], :ny, :nx].astype(np.float32).reshape(f[2], ny // f[1], f[1], nx // f[0], f[0]).mean(axis=(0, 2, 4))
    origin = [origin[n] + (f[n] - 1) * sp[n] / 2 for n in range(3)]
    return c, [sp[n] * f[n] for n in range(3)], origin


# ---------------------------------------------------------------------------------------------------- centroids
def centroids_lps(ctd, aff, shape_ijk):
    """Expert centroids (VerSe JSON, voxel units) as [(name, LPS mm)], in the frame to_lps gives the image. A leading
    {"direction": [...]} entry gives the axis letters the voxel coordinates use."""
    codes = axcodes(aff)
    vox_axis, flip, sp, origin = lps_frame(aff, shape_ijk)
    cdir = None
    out = []
    for e in ctd:
        if "direction" in e:
            cdir = list(e["direction"]); continue
        if "label" not in e or int(e["label"]) not in NAMES:
            continue
        p = [float(e["X"]), float(e["Y"]), float(e["Z"])]
        if cdir and cdir != codes:
            q = [0.0, 0.0, 0.0]
            for ax, c in enumerate(codes):
                for k, d in enumerate(cdir):
                    if d == c:
                        q[ax] = p[k]
                    elif d == OPP[c]:
                        q[ax] = shape_ijk[ax] - 1 - p[k]
            p = q
        q = [shape_ijk[v] - 1 - p[v] if f else p[v] for v, f in zip(vox_axis, flip)]
        out.append((NAMES[int(e["label"])], [origin[n] + q[n] * sp[n] for n in range(3)]))
    return out


def bone_check(b, sp, origin, gt):
    """Typical CT value near each expert centroid (upper quartile within 6 mm, median over the vertebrae); bone is
    well above soft tissue even when osteoporotic, air or fat means the coordinates are wrong."""
    vals = []
    for _, c in gt:
        ix = [int(round((c[n] - origin[n]) / sp[n])) for n in range(3)]
        if not all(0 <= ix[n] < b.shape[2 - n] for n in range(3)):
            vals.append(-1000.0); continue
        r = [max(1, int(round(6.0 / sp[n]))) for n in range(3)]
        cube = b[max(0, ix[2] - r[2]):ix[2] + r[2] + 1, max(0, ix[1] - r[1]):ix[1] + r[1] + 1,
                 max(0, ix[0] - r[0]):ix[0] + r[0] + 1]
        vals.append(float(np.percentile(cube, 75)))   # VerSe centroids are of the whole vertebra, often at the back of the body
    return float(np.median(vals)) if vals else -1000.0


# ---------------------------------------------------------------------------------------------------- sources
def subject_of(name):
    m = re.search(r"sub-([A-Za-z0-9]+)", name)
    return m.group(1) if m else None


def pair_members(names):
    """{subject: (ct file, centroid json)} from a list of paths, VerSe'19 and '20 layouts alike."""
    ct, ctd = {}, {}
    for n in names:
        base = os.path.basename(n)
        s = subject_of(base)
        if not s:
            continue
        if base.endswith(("_ct.nii.gz", "_ct.nii")):
            ct.setdefault(s, n)
        elif base.endswith("_ctd.json"):
            ctd.setdefault(s, n)
    return {s: (ct[s], ctd[s]) for s in sorted(ct) if s in ctd}


def cases_from_zip(set_name, cache, limit, deadline=None):
    path = os.path.join(cache, set_name + ".zip")
    src = path if os.path.exists(path) else RangeFile(BASE % set_name)
    z = zipfile.ZipFile(src)
    pairs = pair_members(z.namelist())
    print("%s: %d labelled scans in the archive" % (set_name, len(pairs)))
    for s in list(pairs)[:limit] if limit else pairs:
        ct, ctd = pairs[s]
        keep = os.path.join(cache, set_name, os.path.basename(ct))
        if os.path.exists(keep):
            data = open(keep, "rb").read()
        elif deadline and time.time() > deadline:
            print("  time limit reached, %s not downloaded" % s)
            continue
        else:
            mb, t0 = z.getinfo(ct).compress_size / 1e6, time.time()
            print("  downloading %s (%.0f MB)" % (s, mb), end="", flush=True)
            data = z.read(ct)
            print(", %.0f s" % (time.time() - t0), flush=True)
            os.makedirs(os.path.dirname(keep), exist_ok=True)
            open(keep, "wb").write(data)
        yield set_name + "_" + s, data, json.loads(z.read(ctd))


def cases_from_folder(folder, limit):
    names = [os.path.join(r, f) for r, _, fs in os.walk(folder) for f in fs]
    pairs = pair_members(names)
    print("%s: %d labelled scans" % (folder, len(pairs)))
    for s in list(pairs)[:limit] if limit else pairs:
        ct, ctd = pairs[s]
        yield s, open(ct, "rb").read(), json.load(open(ctd))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("cache"); ap.add_argument("work")
    ap.add_argument("--limit", type=int, default=0, help="scans per set (0 = all)")
    ap.add_argument("--sets", default="verse19validation,verse20validation",
                    help="comma-separated: verse19training, verse19validation, verse19test, verse20training, ...")
    ap.add_argument("--local", help="an unpacked VerSe folder to use instead of downloading")
    ap.add_argument("--minutes", type=float, default=0,
                    help="stop starting new downloads after this many minutes and score what is ready (0 = no limit)")
    a = ap.parse_args()
    os.makedirs(a.cache, exist_ok=True); os.makedirs(a.work, exist_ok=True)
    for f in os.listdir(a.work):
        if f.endswith((".raw", ".json")):
            os.remove(os.path.join(a.work, f))
    sources = [cases_from_folder(a.local, a.limit)] if a.local else \
        [cases_from_zip(s.strip(), a.cache, a.limit, time.time() + 60 * a.minutes if a.minutes else None) for s in a.sets.split(",") if s.strip()]
    done, skipped = 0, []
    for src in sources:
        for case, data, ctd in src:
            try:
                arr, aff = read_nifti(data)
                shape_ijk = (arr.shape[2], arr.shape[1], arr.shape[0])
                gt = centroids_lps(ctd, aff, shape_ijk)
                if len(gt) < 2:
                    skipped.append((case, "fewer than two labelled vertebrae")); continue
                b, sp, origin = to_lps(arr, aff)
                b, sp, origin = shrink(b, sp, origin)
                hu = bone_check(b, sp, origin, gt)
                if hu < 100:
                    skipped.append((case, "CT value at the expert centroids is %.0f, not bone" % hu)); continue
                base = os.path.join(a.work, case)
                np.clip(np.rint(b), -1024, 32767).astype("<i2").tofile(base + ".raw")
                json.dump({"nx": b.shape[2], "ny": b.shape[1], "nz": b.shape[0], "sp": sp, "origin": origin,
                           "dirs": [[1, 0, 0], [0, 1, 0], [0, 0, 1]]}, open(base + ".json", "w"))
                info = {"source": "VerSe (CC BY-SA 4.0)", "oblique_deg": round(oblique(aff), 1),
                        "orientation": "".join(axcodes(aff)), "bone_hu": round(hu)}
                json.dump({"levels": [{"name": n, "c": [round(v, 1) for v in c]} for n, c in gt], "info": info},
                          open(base + "_gt.json", "w"), indent=1)
                done += 1
                print("  %s: %s to %s, %d levels" % (case, gt[0][0], gt[-1][0], len(gt)))
            except Exception as e:
                skipped.append((case, "could not read: %s" % e))
    for c, why in skipped:
        print("  left out %s: %s" % (c, why))
    print("%d scans ready, %d left out" % (done, len(skipped)))
    if done == 0 and not skipped:
        sys.exit("No scans were downloaded in the time allowed, so nothing was scored.")
    if done == 0 or len(skipped) > done:
        sys.exit("Most scans failed the checks, so the conversion is probably wrong. Nothing was scored.")


if __name__ == "__main__":
    main()
