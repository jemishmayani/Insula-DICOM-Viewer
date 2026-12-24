/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Automatic vertebra and rib labels on CT (assistive, not validated):
 *  1. a small neural network (SpineNet) finds the centre of each vertebra and how much it looks like each level;
 *  2. the vertebrae are numbered together, so that each is one level below the one above it, with the spacing a spine
 *     has; the count says how sure it is of every name. Names it isn't sure of carry a "?", and below that a vertebra
 *     is shown without a name, because a wrong level is worse than none;
 *  3. ribs: long thin bones whose inner end lies beside a thoracic vertebra, traced on the segmented 3D volume (Vol3D,
 *     bone from Seg).
 * Unusual anatomy (cervical or lumbar ribs, 11 or 13 pairs, transitional vertebrae) can shift the count, so the viewer
 * lets you move every label up or down by one level.
 */
final class Spine {
    static final class Level {
        String name;
        /** Body centre in patient mm; halfH: half the height (mm) along the body axis. */
        double[] c;
        double halfH;
        boolean ribs;
        /** Place in the spine (SpineNet.nameOf), and how sure the count is of it, 0 to 1. */
        int pos;
        double sure;
    }

    static final class Rib {
        String name;
        /** Points along the rib, patient mm, x y z triplets, from the spine outwards. */
        float[] pts;
        int level;
        boolean left;
    }

    static final class Result {
        /** True when at least one name carries a "?". */
        boolean uncertain;
        final List<Level> levels = new ArrayList<>();
        final List<Rib> ribs = new ArrayList<>();
        String anchor = "", note = "";
        /** Ribs were traced on both sides of the vertebra counted as L1. */
        boolean ribsOnL1;
        /** T11 has a rib and T12, seen whole with L1 below it, has none. */
        boolean noRibOnT12;
        /** Moves every name by whole levels (the viewer's "up one / down one"). */
        int shift;
    }

    interface Progress { void update(String msg, int pct); }

    private Spine() { }

    /** A name is shown plainly from the first of these on, with a "?" from the second, and not at all below it. */
    static double PLAIN = 0.99, ASK = 0.7;
    static boolean DEBUG = Boolean.getBoolean("spine.debug");

    // ---------------- names ----------------
    /** Names every level from its place, moved by r.shift, and the ribs after their vertebrae. */
    static void name(Result r) {
        // the vertebrae this spine has, in order: T13 only if it was found
        List<Integer> order = new ArrayList<>();
        boolean t13 = false;
        for (Level l : r.levels) t13 |= l.pos == SpineNet.T13;
        for (int i = 0; i < SpineNet.NPOS; i++) if (i != SpineNet.T13 || t13) order.add(i);
        r.uncertain = false;
        int v = 0;
        for (Level l : r.levels) {
            v++;
            int o = order.indexOf(l.pos) + r.shift;
            if (l.sure < ASK) { l.name = "V" + v; continue; }
            boolean ask = l.sure < PLAIN;
            r.uncertain |= ask;
            l.name = (o < 0 ? "C?" : o >= order.size() ? "S" : SpineNet.nameOf(order.get(o))) + (ask && o >= 0 ? "?" : "");
        }
        for (Rib b : r.ribs) {
            String vn = r.levels.get(b.level).name;
            String side = b.left ? "L" : "R";
            // "Rib 8R": written so a left rib can't be read as a lumbar vertebra (L8)
            String q = vn.endsWith("?") ? "?" : "";
            vn = vn.replace("?", "");
            b.name = vn.startsWith("T") ? "Rib " + vn.substring(1) + side + q : "Rib " + side + " (" + vn + q + ")";
        }
    }

    /** Moves every label by d levels: +1 moves each name to the vertebra above (T12 goes where T11 was). */
    static void shift(Result r, int d) {
        r.shift += d;
        name(r);
    }

    // ---------------- detection ----------------
    /** Turns the numbered vertebrae into levels and finds their ribs on the volume, whose bone is already separated. */
    static Result build(Vol3D v, List<SpineNet.Named> ch, Progress p) {
        Result r = new Result();
        // a vertebra passed over keeps its place between its neighbours, so the ribs beside it aren't given to them
        for (int i = 0; i < ch.size(); i++) {
            SpineNet.Named a = ch.get(i);
            add(r, a.peak.c, a.pos, a.sure);
            if (i + 1 == ch.size()) break;
            SpineNet.Named b = ch.get(i + 1);
            int pos = a.pos;
            for (int q = 1; q <= a.skipped; q++) {
                double t = q / (a.skipped + 1.0);
                pos++;
                if (pos == SpineNet.T13 && b.pos != SpineNet.T13) pos++;
                double[] c = new double[3];
                for (int d = 0; d < 3; d++) c[d] = a.peak.c[d] + t * (b.peak.c[d] - a.peak.c[d]);
                add(r, c, pos, Math.min(PLAIN - 1e-6, Math.min(a.sure, b.sure)));
            }
        }
        int n = r.levels.size();
        double s = v.sx;
        // each level reaches halfway to its neighbours
        List<int[]> segs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double z = r.levels.get(i).c[2];
            double up = i > 0 ? (r.levels.get(i - 1).c[2] - z) / 2 : (z - r.levels.get(1).c[2]) / 2, dn = i + 1 < n ? (z - r.levels.get(i + 1).c[2]) / 2 : up;
            int lo = (int) Math.round((z - dn - v.origin[2]) / s), hi = (int) Math.round((z + up - v.origin[2]) / s);
            segs.add(new int[]{Math.max(0, Math.min(v.nz - 1, lo)), Math.max(0, Math.min(v.nz - 1, Math.max(hi, lo + 1)))});
            r.levels.get(i).halfH = (up + dn) / 2;
        }
        int k0 = segs.get(n - 1)[0], k1 = segs.get(0)[1];
        // the canal and the middle of the bodies, slice by slice: measured where the bone shows them close to the
        // vertebrae found, and otherwise taken from those
        double[] cx = new double[v.nz], cy = new double[v.nz], by = new double[v.nz];
        canal(v, cx, cy);
        java.util.Arrays.fill(by, Double.NaN);
        double[] nx = new double[v.nz], ny = new double[v.nz];
        java.util.Arrays.fill(nx, Double.NaN); java.util.Arrays.fill(ny, Double.NaN);
        for (Level l : r.levels) {
            int k = Math.max(k0, Math.min(k1, (int) Math.round((l.c[2] - v.origin[2]) / s)));
            nx[k] = (l.c[0] - v.origin[0]) / s; ny[k] = (l.c[1] - v.origin[1]) / s;
        }
        interpolate(nx, k0, k1); interpolate(ny, k0, k1);
        for (int k = k0; k <= k1; k++)
            if (Double.isNaN(cx[k]) || Math.abs(cx[k] - nx[k]) * s > 15 || (cy[k] - ny[k]) * s < -3 || (cy[k] - ny[k]) * s > 38) cx[k] = cy[k] = Double.NaN;
        int seen = 0;
        for (int k = k0; k <= k1; k++) if (!Double.isNaN(cx[k])) seen++;
        for (int k = k0; k <= k1 && seen * 3 < k1 - k0; k++) if (Double.isNaN(cx[k])) { cx[k] = nx[k]; cy[k] = ny[k] + 17 / s; }
        interpolate(cx, k0, k1); interpolate(cy, k0, k1);
        for (int i = 0; i < n; i++) {
            Level l = r.levels.get(i);
            int k = Math.max(k0, Math.min(k1, (int) Math.round((l.c[2] - v.origin[2]) / s)));
            double b = bodyCentre(v, segs.get(i), cx, cy);
            if (!Double.isNaN(b) && Math.abs(b - ny[k]) * s < 15) { by[k] = b; l.c[1] = v.origin[1] + b * s; }
            else by[k] = ny[k];
        }
        interpolate(by, k0, k1);
        if (p != null) p.update("Finding the ribs", 40);
        findRibs(v, r, cx, cy, by, k0, k1, segs);
        // ribs on both sides of the vertebra counted as L1: a thirteenth pair, or a count one level too low from there on
        int l1 = -1, sides = 0;
        for (int i = 0; i < n; i++) if (r.levels.get(i).pos == SpineNet.L1) l1 = i;
        for (Rib b : r.ribs) if (b.level == l1 && length(b) >= 90) sides++;
        r.ribsOnL1 = sides >= 2;
        // ribs down to T11 and none on T12: a short last rib missed, or a count one level too high (six lumbar vertebrae)
        int t11 = -1, t12 = -1;
        for (int i = 0; i < n; i++) { if (r.levels.get(i).pos == SpineNet.T12 - 1) t11 = i; if (r.levels.get(i).pos == SpineNet.T12) t12 = i; }
        boolean on11 = false, on12 = false;
        for (Rib b : r.ribs) { on11 |= b.level == t11; on12 |= b.level == t12; }
        r.noRibOnT12 = t11 >= 0 && t12 >= 0 && t12 + 1 < n && on11 && !on12;
        // eleven or thirteen thoracic vertebrae, or six lumbar ones: a count one level off looks the same
        int l6 = -1, t13 = -1;
        for (int i = 0; i < n; i++) { if (r.levels.get(i).pos == SpineNet.L1 + 5) l6 = i; if (r.levels.get(i).pos == SpineNet.T13) t13 = i; }
        boolean odd = l6 >= 0 || t13 >= 0 || t11 >= 0 && t12 < 0 && l1 >= 0;
        // names counted down from the neck hold whatever the last ribs and lumbar vertebrae say
        boolean neck = r.levels.get(0).pos < 7 && r.levels.get(0).sure >= PLAIN;
        for (int i = 0; i < n && (r.ribsOnL1 || r.noRibOnT12 || odd); i++) {
            Level l = r.levels.get(i);
            if (r.ribsOnL1 || !neck || l.pos >= SpineNet.T12 - 1) l.sure = Math.min(l.sure, PLAIN - 1e-6);
        }
        // only thoracic vertebrae carry ribs; bone traced from another is a transverse process, a scapula or the pelvis
        for (int i = r.ribs.size() - 1; i >= 0; i--) {
            int q = r.levels.get(r.ribs.get(i).level).pos;
            if (q < 7 || q > SpineNet.T13) r.ribs.remove(i);
        }
        name(r);
        if (p != null) p.update("Done", 100);
        return r;
    }

    /** Length of a rib's path, mm. */
    static double length(Rib b) {
        double l = 0;
        for (int i = 3; i + 2 < b.pts.length; i += 3) l += Math.sqrt(Math.pow(b.pts[i] - b.pts[i - 3], 2) + Math.pow(b.pts[i + 1] - b.pts[i - 2], 2) + Math.pow(b.pts[i + 2] - b.pts[i - 1], 2));
        return l;
    }

    private static void add(Result r, double[] c, int pos, double sure) {
        Level l = new Level();
        l.c = c.clone(); l.pos = pos; l.sure = sure;
        r.levels.add(l);
    }

    /**
     * The spinal canal's centre in each axial slice (voxels), or NaN where it wasn't found: a soft-tissue space enclosed
     * by bone, with a vertebral body in front.
     */
    static void canal(Vol3D v, double[] cx, double[] cy) {
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny;
        double s = v.sx;
        byte[] L = v.labels;
        short[] H = v.hu;
        java.util.Arrays.fill(cx, Double.NaN);
        java.util.Arrays.fill(cy, Double.NaN);
        int rayMax = (int) Math.ceil(22 / s), minGap = Math.max(1, (int) Math.round(3 / s));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        byte[] mark = new byte[sxy];
        int[] stack = new int[sxy];
        for (int k = 0; k < nz; k++) {
            int off = k * sxy;
            // body extent in this slice (for a rough midline)
            int bx0 = nx, bx1 = -1;
            for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) if ((L[off + j * nx + i] & 0x7F) != Seg.BG && (L[off + j * nx + i] & 0x7F) != Seg.LUNG) { if (i < bx0) bx0 = i; if (i > bx1) bx1 = i; }
            if (bx1 < 0) continue;
            double mid = (bx0 + bx1) / 2.0;
            int n = 0;
            int xr = (int) Math.ceil(45 / s);
            for (int j = 1; j < ny - 1; j++) {
                for (int i = Math.max(1, (int) mid - xr); i < Math.min(nx - 1, (int) mid + xr); i++) {
                    int x = off + j * nx + i;
                    int c = L[x] & 0x7F;
                    if (c == Seg.BONE || c == Seg.CALCIUM || H[x] < -40 || H[x] > 90) continue;   // CSF, cord, epidural fat; not marrow
                    int hits = 0, minD = rayMax + 1;
                    for (int[] d : dirs) {
                        for (int t = 1; t <= rayMax; t++) {
                            int ii = i + d[0] * t, jj = j + d[1] * t;
                            if (ii < 0 || jj < 0 || ii >= nx || jj >= ny) break;
                            int cc = L[off + jj * nx + ii] & 0x7F;
                            if (cc == Seg.BONE || cc == Seg.CALCIUM) { hits++; minD = Math.min(minD, (int) Math.round(t * (d[0] != 0 && d[1] != 0 ? 1.414 : 1))); break; }
                        }
                    }
                    if (hits < 7 || minD < minGap) continue;
                    // a vertebral body (thick bone) directly in front (anterior = -y)
                    int t0 = -1, thick = 0;
                    for (int t = 1; t <= (int) (40 / s) && j - t >= 0; t++) {
                        int cc = L[off + (j - t) * nx + i] & 0x7F;
                        boolean b = cc == Seg.BONE || cc == Seg.CALCIUM;
                        if (b && t0 < 0) t0 = t;
                        if (t0 >= 0) { if (b || H[off + (j - t) * nx + i] > 150) thick++; else if (t - t0 > 4) break; }
                    }
                    if (t0 < 0 || t0 * s > 12 || thick * s < 12) continue;
                    mark[j * nx + i] = 1; n++;
                }
            }
            // the largest connected patch of such pixels is the canal
            if (n > 0) {
                int bestN = 0; double bx = 0, byy = 0;
                for (int y0 = 0; y0 < sxy; y0++) {
                    if (mark[y0] != 1) continue;
                    int cnt = 0; double ax = 0, ay = 0;
                    stack[0] = y0; int sp = 1; mark[y0] = 2;
                    while (sp > 0) {
                        int yy = stack[--sp], yi = yy % nx, yj = yy / nx;
                        cnt++; ax += yi; ay += yj;
                        int[] nb = {yy - 1, yy + 1, yy - nx, yy + nx};
                        for (int z : nb) if (z >= 0 && z < sxy && mark[z] == 1 && Math.abs(z % nx - yi) <= 1) { mark[z] = 2; stack[sp++] = z; }
                    }
                    if (cnt > bestN) { bestN = cnt; bx = ax / cnt; byy = ay / cnt; }
                }
                java.util.Arrays.fill(mark, (byte) 0);
                if (bestN * s * s >= 12) { cx[k] = bx; cy[k] = byy; }
            }
        }
        // 2. keep the longest consistent run; remove outliers against a running median; fill small gaps
        smoothTrack(cx, cy, s);
        int k0 = -1, k1 = -1, bestLen = 0, runStart = -1, lastGood = -1;
        // a gap is bridged if the canal comes back within 60 mm, close to where it left (it moves slowly)
        int maxGap = (int) Math.round(60 / s);
        for (int k = 0; k <= nz; k++) {
            boolean ok = k < nz && !Double.isNaN(cx[k]);
            if (ok) {
                boolean jump = lastGood >= 0 && Math.hypot(cx[k] - cx[lastGood], cy[k] - cy[lastGood]) * s > 25;
                if (runStart < 0 || k - lastGood > maxGap || jump) runStart = k;
                lastGood = k; if (lastGood - runStart + 1 > bestLen) { bestLen = lastGood - runStart + 1; k0 = runStart; k1 = lastGood; } }
        }
        for (int k = 0; k < nz; k++) if (k < k0 || k > k1) cx[k] = cy[k] = Double.NaN;
    }

    /**
     * Ribs, level by level and side by side: bone just outside the spine (28–42 mm from its axis, beside or behind the
     * canal) that continues outwards, within the level's height, to more than 85 mm from the axis. Transverse processes
     * end before that; the pelvis and scapula are much bulkier.
     */
    static void findRibs(Vol3D v, Result r, double[] cx, double[] cy, double[] by, int k0, int k1, List<int[]> segs) {
        ribsByTracking(v, r, cx, cy, by, k0, k1, segs);
        ribsByComponent(v, r, cx, cy, by, k0, k1, segs);
        ribsNearSpine(v, r, cx, cy, by, k0, k1, segs);
        for (Rib b : r.ribs) r.levels.get(b.level).ribs = true;
    }

    /**
     * Whole ribs, followed one by one: beside each vertebra (30–55 mm to the side, at the rib necks) the tracker
     * steps 4 mm at a time along the rib, re-centring on the rib's bone in a small disc across its course, out round
     * the chest wall to the costal cartilage. It is then followed back towards the spine, and the vertebra beside its
     * inner end is the one it belongs to (a lower rib passing a lumbar transverse process is not taken for its rib).
     */
    static void ribsByTracking(Vol3D v, Result r, double[] cx, double[] cy, double[] by, int k0, int k1, List<int[]> segs) {
        double s = v.sx;
        for (int li = 0; li < segs.size(); li++) {
            int[] g = segs.get(li);
            for (int side = -1; side <= 1; side += 2) {
                double[] seed = ribSeed(v, cx, cy, g, side, k0, k1);
                if (seed == null) continue;
                List<double[]> out = trackRib(v, seed, new double[]{side, 0.35, -0.15}, cx, cy, by, k0, k1, 380);
                List<double[]> back = trackRib(v, seed, new double[]{-side, -0.2, 0.1}, cx, cy, by, k0, k1, 45);
                List<double[]> pts = new ArrayList<>();
                for (int i = back.size() - 1; i >= 1; i--) pts.add(back.get(i));
                pts.addAll(out);
                if (pts.size() < 3) continue;
                double len = 0, maxLat = 0;
                for (int i = 1; i < pts.size(); i++) len += dist(pts.get(i), pts.get(i - 1)) * s;
                double[] in = pts.get(0);
                int kin = Math.max(k0, Math.min(k1, (int) Math.round(in[2])));
                for (double[] q : pts) maxLat = Math.max(maxLat, Math.abs(q[0] - cx[kin]) * s);
                if (len < 70 || maxLat < 60) continue;
                if (Math.abs(in[0] - cx[kin]) * s > 45) continue;          // inner end must be beside the spine
                double highZ = -1e9;
                for (double[] q : pts) highZ = Math.max(highZ, q[2]);
                if ((highZ - in[2]) * s > 12) continue;                      // ribs run down from the spine (an iliac crest runs up)
                double[] end = pts.get(pts.size() - 1);
                int kend = Math.max(k0, Math.min(k1, (int) Math.round(end[2])));
                if ((end[1] - by[kend]) * s > 50) continue;                // and round to the side or front, not back (the pelvis)
                int level = -1; double bestD = 1e9;
                for (int i = 0; i < segs.size(); i++) {
                    int[] h = segs.get(i);
                    double dz = in[2] < h[0] ? h[0] - in[2] : in[2] > h[1] ? in[2] - h[1] : 0;
                    if (dz < bestD) { bestD = dz; level = i; }
                }
                if (level < 0 || bestD * s > 10) continue;
                boolean left = side > 0;
                if (hasRib(r, level, left) || sameAsTraced(r, pts, v)) continue;
                Rib b = new Rib();
                b.left = left; b.level = level;
                b.pts = new float[pts.size() * 3];
                for (int i = 0; i < pts.size(); i++) {
                    double[] q = pts.get(i);
                    b.pts[3 * i] = (float) (v.origin[0] + q[0] * s); b.pts[3 * i + 1] = (float) (v.origin[1] + q[1] * s); b.pts[3 * i + 2] = (float) (v.origin[2] + q[2] * s);
                }
                r.ribs.add(b);
            }
        }
    }

    static double dist(double[] a, double[] b) { return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2])); }

    /** True when most of the path runs along a rib already traced (two seeds that found the same rib). */
    static boolean sameAsTraced(Result r, List<double[]> pts, Vol3D v) {
        double s = v.sx;
        for (Rib b : r.ribs) {
            int near = 0;
            for (double[] q : pts) {
                double px = v.origin[0] + q[0] * s, py = v.origin[1] + q[1] * s, pz = v.origin[2] + q[2] * s, best = 1e9;
                for (int i = 0; i + 2 < b.pts.length; i += 3) {
                    double d = (b.pts[i] - px) * (b.pts[i] - px) + (b.pts[i + 1] - py) * (b.pts[i + 1] - py) + (b.pts[i + 2] - pz) * (b.pts[i + 2] - pz);
                    if (d < best) best = d;
                }
                if (best < 36) near++;
            }
            if (near * 2 > pts.size()) return true;
        }
        return false;
    }

    /** Rib bone beside a level: the bone-richest slice in a box 30–55 mm to one side, from 10 mm in front of the canal to 25 mm behind it. */
    static double[] ribSeed(Vol3D v, double[] cx, double[] cy, int[] g, int side, int k0, int k1) {
        double s = v.sx;
        int nx = v.nx, ny = v.ny, sxy = nx * ny;
        int bestK = -1, bestN = 0;
        double[] acc = null;
        for (int k = Math.max(0, g[0]); k <= Math.min(v.nz - 1, g[1]); k++) {
            int kc = Math.max(k0, Math.min(k1, k));
            if (Double.isNaN(cx[kc])) continue;
            int n = 0; double sx = 0, sy = 0;
            for (int dx = (int) (30 / s); dx <= (int) (55 / s); dx++) for (int dj = (int) (-10 / s); dj <= (int) (25 / s); dj++) {
                int i = (int) Math.round(cx[kc]) + side * dx, j = (int) Math.round(cy[kc]) + dj;
                if (i < 0 || j < 0 || i >= nx || j >= ny) continue;
                int x = k * sxy + j * nx + i;
                if (ribBone(v.labels[x], v.hu[x])) { n++; sx += i; sy += j; }
            }
            if (n > bestN) { bestN = n; bestK = k; acc = new double[]{sx / n, sy / n, k}; }
        }
        return bestN * s * s >= 20 ? acc : null;
    }

    /**
     * Follows rib bone from p (voxel coordinates) in direction d0 for at most maxMm: 4 mm steps, each re-centred
     * (twice) on the rib bone within 6 mm across the course and 2.5 mm along it; up to two steps without bone are
     * bridged. Stops inside the spine, at the edge of the volume, or when the rib turns back towards the midline in
     * front (the cartilage).
     */
    static List<double[]> trackRib(Vol3D v, double[] p0, double[] d0, double[] cx, double[] cy, double[] by, int k0, int k1, double maxMm) {
        double s = v.sx, step = 4 / s, rad = 6 / s, half = 2.5 / s;
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny;
        List<double[]> out = new ArrayList<>();
        double[] p = p0.clone(), d = norm(d0.clone());
        out.add(p.clone());
        int miss = 0;
        double len = 0, side = Math.signum(d0[0]);
        while (len < maxMm) {
            double[] q = {p[0] + d[0] * step, p[1] + d[1] * step, p[2] + d[2] * step};
            double[] c = null;
            for (int it = 0; it < 2; it++) {
                int n = 0; double ax = 0, ay = 0, az = 0;
                int r0 = (int) Math.ceil(rad);
                for (int k = (int) q[2] - r0; k <= (int) q[2] + r0 + 1; k++) for (int j = (int) q[1] - r0; j <= (int) q[1] + r0 + 1; j++) for (int i = (int) q[0] - r0; i <= (int) q[0] + r0 + 1; i++) {
                    if (i < 0 || j < 0 || k < 0 || i >= nx || j >= ny || k >= nz) continue;
                    double ex = i - q[0], ey = j - q[1], ez = k - q[2], along = ex * d[0] + ey * d[1] + ez * d[2];
                    if (Math.abs(along) > half) continue;
                    double px = ex - along * d[0], py = ey - along * d[1], pz = ez - along * d[2];
                    if (px * px + py * py + pz * pz > rad * rad) continue;
                    int x = k * sxy + j * nx + i;
                    if (!ribBone(v.labels[x], v.hu[x])) continue;
                    if (inSpine(i, j, k, cx, cy, by, k0, k1, 18 / s)) continue;
                    n++; ax += i; ay += j; az += k;
                }
                if (n * s * s * s < 12) { c = null; break; }
                c = new double[]{ax / n, ay / n, az / n};
                q = c;
            }
            if (q[0] < 1 || q[1] < 1 || q[2] < 1 || q[0] >= nx - 2 || q[1] >= ny - 2 || q[2] >= nz - 2) break;
            if (c == null) {
                if (++miss > 2) break;
                p = q; len += 4;
                continue;
            }
            miss = 0;
            double[] nd = norm(new double[]{c[0] - p[0], c[1] - p[1], c[2] - p[2]});
            // the rib bends smoothly; a sudden turn means it jumped to other bone
            if (nd[0] * d[0] + nd[1] * d[1] + nd[2] * d[2] < 0.5) break;
            // ribs run round the chest, sloping down gently: a steep step means it slid onto the rib below
            if (len > 60 && Math.abs(nd[2]) > 0.75) break;
            d = norm(new double[]{0.5 * d[0] + 0.5 * nd[0], 0.5 * d[1] + 0.5 * nd[1], 0.5 * d[2] + 0.5 * nd[2]});
            len += dist(c, p) * s;
            p = c;
            out.add(p.clone());
            int kc = Math.max(k0, Math.min(k1, (int) Math.round(p[2])));
            if (!Double.isNaN(cx[kc]) && maxMm > 100 && (p[0] - cx[kc]) * side * s < 25 && (p[1] - by[kc]) * s < -40) break;   // reached the front
        }
        return out;
    }

    static double[] norm(double[] a) { double l = Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); if (l > 0) { a[0] /= l; a[1] /= l; a[2] /= l; } return a; }

    static boolean hasRib(Result r, int level, boolean left) { for (Rib b : r.ribs) if (b.level == level && b.left == left) return true; return false; }

    /**
     * Whole ribs: connected bone outside a cylinder around the spine, after peeling one voxel off every bone surface
     * so that ribs lying against the scapula, each other, or ECG leads come apart. A rib is long, thin, and its inner
     * end lies beside the spine.
     */
    static void ribsByComponent(Vol3D v, Result r, double[] cx, double[] cy, double[] by, int k0, int k1, List<int[]> segs) {
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny;
        double s = v.sx;
        byte[] L = v.labels;
        short[] H = v.hu;
        double ex = 26 / s;
        int kk0 = Math.max(1, k0 - (int) (60 / s)), kk1 = Math.min(nz - 2, k1 + (int) (20 / s));
        java.util.BitSet m = new java.util.BitSet(), seen = new java.util.BitSet();
        for (int k = kk0; k <= kk1; k++) for (int j = 1; j < ny - 1; j++) for (int i = 1; i < nx - 1; i++) {
            int x = k * sxy + j * nx + i;
            if (!ribBone(L[x], H[x])) continue;
            if (!ribBone(L[x - 1], H[x - 1]) || !ribBone(L[x + 1], H[x + 1]) || !ribBone(L[x - nx], H[x - nx]) || !ribBone(L[x + nx], H[x + nx])
                    || !ribBone(L[x - sxy], H[x - sxy]) || !ribBone(L[x + sxy], H[x + sxy])) continue;
            if (inSpine(i, j, k, cx, cy, by, k0, k1, ex)) continue;
            m.set(x);
        }
        Seg.IntQueue q = new Seg.IntQueue(1 << 14);
        List<int[]> comp = new ArrayList<>();
        for (int x0 = m.nextSetBit(0); x0 >= 0; x0 = m.nextSetBit(x0 + 1)) {
            if (seen.get(x0)) continue;
            comp.clear();
            seen.set(x0); q.add(x0);
            int minI = nx, maxI = -1, minJ = ny, maxJ = -1, minK = nz, maxK = -1;
            while (!q.isEmpty()) {
                int y = q.poll();
                int yi = y % nx, yj = (y / nx) % ny, yk = y / sxy;
                comp.add(new int[]{yi, yj, yk});
                minI = Math.min(minI, yi); maxI = Math.max(maxI, yi); minJ = Math.min(minJ, yj); maxJ = Math.max(maxJ, yj); minK = Math.min(minK, yk); maxK = Math.max(maxK, yk);
                int[] nb = {y - 1, y + 1, y - nx, y + nx, y - sxy, y + sxy};
                for (int z : nb) if (z >= 0 && m.get(z) && !seen.get(z)) { seen.set(z); q.add(z); }
            }
            double extent = Math.max((maxI - minI) * s, Math.max((maxJ - minJ) * s, (maxK - minK) * s));
            double vol = comp.size() * s * s * s;
            if (extent < 70 || vol < 300 || vol / extent > 200) continue;
            int[] in = null; double dmin = 1e9;
            for (int[] c : comp) {
                int kc = Math.max(k0, Math.min(k1, c[2]));
                double d = Math.hypot(c[0] - cx[kc], c[1] - (cy[kc] + by[kc]) / 2) * s;
                if (d < dmin) { dmin = d; in = c; }
            }
            if (in == null || dmin > 48) continue;
            int kin = Math.max(k0, Math.min(k1, in[2]));
            if ((in[1] - by[kin]) * s < -12) continue;
            int[] out = in; double dmax = -1;
            for (int[] c : comp) { double d = Math.hypot(c[0] - in[0], c[1] - in[1]); if (d > dmax) { dmax = d; out = c; } }
            if (Math.abs(out[0] - cx[kin]) * s < 50) continue;
            int level = -1; double bestD = 1e9;
            for (int li = 0; li < segs.size(); li++) {
                int[] g = segs.get(li);
                double dz = in[2] < g[0] ? g[0] - in[2] : in[2] > g[1] ? in[2] - g[1] : 0;
                if (dz < bestD) { bestD = dz; level = li; }
            }
            if (level < 0 || bestD * s > 12) continue;
            boolean left = out[0] - cx[kin] > 0;
            if (hasRib(r, level, left)) continue;
            Rib b = new Rib();
            b.left = left; b.level = level;
            b.pts = path(comp, in, s, v);
            r.ribs.add(b);
        }
    }

    /** Fallback for ribs not found whole: bone leaving the spine sideways that reaches 80 mm out, thin and not bulky. */
    static void ribsNearSpine(Vol3D v, Result r, double[] cx, double[] cy, double[] by, int k0, int k1, List<int[]> segs) {
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny;
        double s = v.sx;
        byte[] L = v.labels;
        short[] H = v.hu;
        Seg.IntQueue q = new Seg.IntQueue(1 << 14);
        java.util.BitSet seen = new java.util.BitSet();
        for (int li = 0; li < segs.size(); li++) {
            int[] g = segs.get(li);
            int h = g[1] - g[0];
            int zc0 = g[0] + (int) Math.round(0.15 * h), zc1 = g[1] - (int) Math.round(0.15 * h);
            // ribs run down as they go round the chest: room below the level, little above it
            int zw0 = Math.max(0, g[0] - (int) Math.round(60 / s)), zw1 = Math.min(nz - 1, g[1] + (int) Math.round(20 / s));
            for (int side = -1; side <= 1; side += 2) {
                if (hasRib(r, li, side > 0)) continue;
                seen.clear();
                List<int[]> reached = new ArrayList<>();
                for (int k = zc0; k <= zc1; k++) {
                    int kc = Math.max(k0, Math.min(k1, k));
                    double ax = cx[kc], ay = (cy[kc] + by[kc]) / 2;
                    for (int j = 0; j < ny; j++) {
                        if ((j - cy[kc]) * s < -15 || (j - cy[kc]) * s > 25) continue;
                        for (int i = 0; i < nx; i++) {
                            if ((i - ax) * side <= 0) continue;
                            double d = Math.hypot(i - ax, j - ay) * s;
                            if (d < 28 || d > 42) continue;
                            int x = k * sxy + j * nx + i;
                            if (!ribBone(L[x], H[x]) || seen.get(x)) continue;
                            seen.set(x); q.add(x);
                        }
                    }
                }
                double far = 0;
                while (!q.isEmpty()) {
                    int y = q.poll();
                    int yi = y % nx, yj = (y / nx) % ny, yk = y / sxy;
                    reached.add(new int[]{yi, yj, yk});
                    int kc = Math.max(k0, Math.min(k1, yk));
                    far = Math.max(far, Math.hypot(yi - cx[kc], yj - (cy[kc] + by[kc]) / 2) * s);
                    if (reached.size() > 200000) break;
                    for (int d = 0; d < 6; d++) {
                        int ii = yi + (d == 0 ? 1 : d == 1 ? -1 : 0), jj = yj + (d == 2 ? 1 : d == 3 ? -1 : 0), kq = yk + (d == 4 ? 1 : d == 5 ? -1 : 0);
                        if (ii < 0 || jj < 0 || ii >= nx || jj >= ny || kq < zw0 || kq > zw1) continue;
                        int kk = Math.max(k0, Math.min(k1, kq));
                        if ((ii - cx[kk]) * side < 0) continue;
                        double dd = Math.hypot(ii - cx[kk], jj - (cy[kk] + by[kk]) / 2) * s;
                        // the back half of the chest only: ribs curve round it, while leads and the scapula sit elsewhere
                        if (dd < 26 || dd > 120 || (jj - by[kk]) * s < -20) continue;
                        int z = kq * sxy + jj * nx + ii;
                        if (seen.get(z) || !ribBone(L[z], H[z])) continue;
                        seen.set(z); q.add(z);
                    }
                }
                double vol = reached.size() * s * s * s;
                if (DEBUG) { int nr = 0; for (int[] c : reached) { int kc = Math.max(k0, Math.min(k1, c[2])); double dd = Math.hypot(c[0] - cx[kc], c[1] - (cy[kc] + by[kc]) / 2) * s; if (dd >= 45 && dd < 75) nr++; } System.out.printf("  level %d side %d: far %.0f vol %.0f near %.0f%n", li, side, far, vol, nr * s * s * s); }
                if (far < 80 || vol > 40000 || reached.isEmpty()) continue;
                // the part that leaves the spine must be thin: bone within 45–75 mm of the axis is a rib's cross-section, not a plate
                int near = 0;
                for (int[] c : reached) { int kc = Math.max(k0, Math.min(k1, c[2])); double dd = Math.hypot(c[0] - cx[kc], c[1] - (cy[kc] + by[kc]) / 2) * s; if (dd >= 45 && dd < 75) near++; }
                if (near * s * s * s > 6000) continue;
                Rib b = new Rib();
                b.left = side > 0;   // +x = patient left
                b.level = li;
                b.pts = pathFromAxis(reached, cx, cy, by, k0, k1, s, v);
                r.ribs.add(b);
            }
        }
    }

    /** Bone for rib tracing: cortex and marrow, not metal (ECG leads, implants). */
    static boolean ribBone(byte l, short h) { return bone(l) && h < 2200; }

    /** A polyline along the rib: centroids of its voxels in 8 mm steps of distance from the spine axis. */
    static float[] pathFromAxis(List<int[]> comp, double[] cx, double[] cy, double[] by, int k0, int k1, double s, Vol3D v) {
        int bins = 24;
        double[][] acc = new double[bins][4];
        for (int[] c : comp) {
            int kc = Math.max(k0, Math.min(k1, c[2]));
            double d = Math.hypot(c[0] - cx[kc], c[1] - (cy[kc] + by[kc]) / 2) * s;
            int b = (int) ((d - 26) / 8);
            if (b < 0 || b >= bins) continue;
            acc[b][0] += c[0]; acc[b][1] += c[1]; acc[b][2] += c[2]; acc[b][3]++;
        }
        List<Float> pts = new ArrayList<>();
        for (double[] a : acc) if (a[3] > 0) {
            pts.add((float) (v.origin[0] + a[0] / a[3] * s)); pts.add((float) (v.origin[1] + a[1] / a[3] * s)); pts.add((float) (v.origin[2] + a[2] / a[3] * s));
        }
        float[] f = new float[pts.size()];
        for (int i = 0; i < f.length; i++) f[i] = pts.get(i);
        return f;
    }

    static boolean bone(byte l) { int c = l & 0x7F; return (l & Seg.REMOVED) == 0 && (c == Seg.BONE || c == Seg.CALCIUM); }

    static boolean inSpine(int i, int j, int k, double[] cx, double[] cy, double[] by, int k0, int k1, double ex) {
        int kc = Math.max(k0, Math.min(k1, k));
        if (Double.isNaN(cx[kc])) return false;
        double my = (cy[kc] + by[kc]) / 2, ry = Math.max(ex, Math.abs(cy[kc] - by[kc]) / 2 + ex * 0.6);
        double dx = (i - cx[kc]) / ex, dy = (j - my) / ry;
        return dx * dx + dy * dy <= 1 && k >= k0 - 15 && k <= k1 + 15;
    }

    /** A polyline along the rib: voxel centroids binned by distance from the inner end (every 8 mm). */
    static float[] path(List<int[]> comp, int[] in, double s, Vol3D v) {
        int bins = 40;
        double[][] acc = new double[bins][4];
        for (int[] c : comp) {
            double d = Math.sqrt((c[0] - in[0]) * (c[0] - in[0]) + (c[1] - in[1]) * (c[1] - in[1]) + (c[2] - in[2]) * (c[2] - in[2])) * s;
            int b = (int) (d / 8);
            if (b >= bins) continue;
            acc[b][0] += c[0]; acc[b][1] += c[1]; acc[b][2] += c[2]; acc[b][3]++;
        }
        List<Float> pts = new ArrayList<>();
        for (double[] a : acc) if (a[3] > 0) {
            pts.add((float) (v.origin[0] + a[0] / a[3] * s)); pts.add((float) (v.origin[1] + a[1] / a[3] * s)); pts.add((float) (v.origin[2] + a[2] / a[3] * s));
        }
        float[] f = new float[pts.size()];
        for (int i = 0; i < f.length; i++) f[i] = pts.get(i);
        return f;
    }

    /**
     * Front-to-back middle of the vertebral body on the level's middle slices: from the canal forwards along the
     * midline, the body starts at the first bone and ends where bone stops (marrow included, gaps of 2 mm bridged).
     * The median over the slices, or NaN. Contrast-filled vessels touching the body are not bone, so they don't count.
     */
    static double bodyCentre(Vol3D v, int[] g, double[] cx, double[] cy) {
        double s = v.sx;
        int nx = v.nx, ny = v.ny, sxy = nx * ny, gap = Math.max(1, (int) Math.round(2 / s));
        List<Double> mids = new ArrayList<>();
        int q = (g[1] - g[0]) / 4;
        for (int k = g[0] + q; k <= g[1] - q; k++) {
            if (k < 0 || k >= v.nz || Double.isNaN(cx[k]) || Double.isNaN(cy[k])) continue;
            int i = (int) Math.round(cx[k]), j = (int) Math.round(cy[k]), front = -1, back = -1, miss = 0;
            if (i < 0 || i >= nx) continue;
            for (int t = 1; t <= (int) (70 / s) && j - t >= 0; t++) {
                int x = k * sxy + (j - t) * nx + i;
                boolean b = bone(v.labels[x]);
                if (back < 0) { if (b) back = j - t; else if (t * s > 25) break; continue; }
                if (b) { front = j - t; miss = 0; } else if (++miss > gap) break;
            }
            if (back >= 0 && front >= 0 && (back - front) * s >= 15) mids.add((back + front) / 2.0);
        }
        if (mids.isEmpty()) return Double.NaN;
        Collections.sort(mids);
        return mids.get(mids.size() / 2);
    }

    // ---------------- track helpers ----------------
    static void smoothTrack(double[] cx, double[] cy, double s) {
        // wide enough to bridge stretches where the canal isn't closed in bone on every slice (lower thorax)
        int w = Math.max(3, (int) Math.round(30 / s));
        double[] mx = new double[cx.length], my = new double[cy.length];
        for (int k = 0; k < cx.length; k++) {
            List<Double> a = new ArrayList<>(), b = new ArrayList<>();
            for (int t = -w; t <= w; t++) { int q = k + t; if (q >= 0 && q < cx.length && !Double.isNaN(cx[q])) { a.add(cx[q]); b.add(cy[q]); } }
            if (a.size() < 3) { mx[k] = my[k] = Double.NaN; continue; }
            Collections.sort(a); Collections.sort(b);
            mx[k] = a.get(a.size() / 2); my[k] = b.get(b.size() / 2);
        }
        double tol = 8 / s;
        for (int k = 0; k < cx.length; k++) {
            if (Double.isNaN(cx[k])) continue;
            if (Double.isNaN(mx[k]) || Math.hypot(cx[k] - mx[k], cy[k] - my[k]) > tol) { cx[k] = cy[k] = Double.NaN; }
        }
    }

    static void interpolate(double[] a, int k0, int k1) {
        int last = -1;
        for (int k = k0; k <= k1; k++) {
            if (Double.isNaN(a[k])) continue;
            if (last < 0) for (int t = k0; t < k; t++) a[t] = a[k];
            else for (int t = last + 1; t < k; t++) a[t] = a[last] + (a[k] - a[last]) * (t - last) / (double) (k - last);
            last = k;
        }
        if (last >= 0) for (int t = last + 1; t <= k1; t++) a[t] = a[last];
    }

    // ---------------- running from a series ----------------
    /** Results per series UID, for the session. */
    static final java.util.Map<String, Result> CACHE = new java.util.HashMap<>();

    /** Labels a series and keeps the result for the session. */
    static Result run(Library.Series se, final Progress p) throws Exception {
        if (!"CT".equals(se.modality)) throw new Exception("Spine and rib labels need a CT series.");
        if (se.slices().size() < 20) throw new Exception("Spine labels need a stack of at least 20 slices.");
        Volume full = Volume.shared(se, new Library.Progress() { public void update(int d, int t, String m) { if (p != null) p.update("Reading the series", t > 0 ? d * 30 / t : 0); } });
        List<SpineNet.Named> ch = recognize(SpineNet.grid(full), new Progress() { public void update(String m, int pct) { if (p != null) p.update(m, 30); } });
        Vol3D v = Vol3D.from(full, 2);
        full = null;
        Result r = label(v, ch, new Progress() { public void update(String m, int pct) { if (p != null) p.update(m, 60 + pct * 40 / 100); } });
        synchronized (CACHE) { CACHE.put(se.uid, r); }
        return r;
    }

    /** The vertebrae in a scan, numbered. */
    static List<SpineNet.Named> recognize(SpineNet.Grid g, Progress p) throws Exception {
        if (p != null) p.update("Recognizing the vertebrae", 0);
        return SpineNet.count(SpineNet.peaks(g, SpineNet.run(g)));
    }

    /** Levels and ribs from the numbered vertebrae and the 3D volume (which needs no labels yet). */
    static Result label(Vol3D v, List<SpineNet.Named> ch, final Progress p) throws Exception {
        if (!v.ct) throw new Exception("Spine labels need a CT series.");
        if (ch.size() < 2) throw new Exception("No spine was recognized in this scan. Spine labels need a CT with at least two whole vertebrae in it.");
        Seg.Params prm = Seg.estimate(v, false);                  // without the head-vessel rules: see Params.headVessels
        Seg.segment(v, prm, new Seg.Progress() { public void update(String m, int pct) { if (p != null) p.update("Finding bone", pct * 40 / 100); } });
        Result r = build(v, ch, p);
        explain(r);
        return r;
    }

    /** Says how the numbers were found and how far to trust them (Result.anchor and note). */
    static void explain(Result r) {
        int plain = 0, ask = 0, none = 0;
        boolean t11 = false, t12 = false, t13 = false, l1 = false, l5 = false, l6 = false;
        for (Level l : r.levels) {
            if (l.sure >= PLAIN) plain++; else if (l.sure >= ASK) ask++; else none++;
            if (l.sure < ASK) continue;
            t11 |= l.pos == SpineNet.T12 - 1; t12 |= l.pos == SpineNet.T12; t13 |= l.pos == SpineNet.T13;
            l1 |= l.pos == SpineNet.L1; l5 |= l.pos == SpineNet.L1 + 4; l6 |= l.pos == SpineNet.L1 + 5;
        }
        StringBuilder a = new StringBuilder("Each vertebra was recognized by how it and its surroundings look, and all were counted together.");
        if (ask + none == 0) a.append(" The count fits well at every level.");
        else {
            if (ask > 0) a.append(plain == 0 ? " No name is certain, so they carry a question mark:" : " Names that are less certain carry a question mark:").append(" count those vertebrae yourself.");
            if (none > 0) a.append(none == r.levels.size() ? " The level couldn't be told, so the vertebrae are shown as V1, V2… from the top."
                    : " Vertebrae whose level couldn't be told are shown as V and their place from the top.");
        }
        r.anchor = a.toString();
        StringBuilder n = new StringBuilder();
        if (t13) n.append("There may be a thirteenth thoracic vertebra (T13). ");
        if (r.ribsOnL1) n.append("The vertebra counted as L1 seems to carry ribs: it may be a thirteenth thoracic vertebra, or the count may be a level off. ");
        if (r.noRibOnT12) n.append("No rib was found on the vertebra counted as T12, but T11 has one: the short last rib may have been missed, or the count may be a level off. ");
        if (t11 && l1 && !t12) n.append("There may be only eleven thoracic vertebrae: L1 follows T11. ");
        if (l6) n.append("There may be a sixth lumbar vertebra (L6). ");
        if (n.length() > 0) n.append("Counting from another landmark names the lumbar levels differently: check the count before naming a lumbar level.");
        r.note = n.toString();
    }

    static Result cached(String seriesUid) { synchronized (CACHE) { return CACHE.get(seriesUid); } }

    // ---------------- drawing support ----------------
    /**
     * Labels to draw on one image: {x, y (image pixels), name} for every vertebra whose body the image plane passes
     * through, and every rib crossing it. pos/orient/spacing are the image's DICOM geometry.
     */
    /** Rib labels only this far (mm) or more to the side of the vertebra's midline: past the transverse process tips. */
    static final double RIB_LABEL_MIN_MM = 40;

    static List<Object[]> labelsOn(Result r, double[] pos, double[] orient, double rowSp, double colSp, double thick) {
        List<Object[]> out = new ArrayList<>();
        if (r == null || pos == null || orient == null || orient.length < 6 || rowSp <= 0 || colSp <= 0) return out;
        double[] u = {orient[0], orient[1], orient[2]}, w = {orient[3], orient[4], orient[5]};
        double[] n = {u[1] * w[2] - u[2] * w[1], u[2] * w[0] - u[0] * w[2], u[0] * w[1] - u[1] * w[0]};
        double half = Math.max(1.5, thick / 2);
        for (Level lv : r.levels) {
            double[] d = {lv.c[0] - pos[0], lv.c[1] - pos[1], lv.c[2] - pos[2]};
            double dist = d[0] * n[0] + d[1] * n[1] + d[2] * n[2];
            // the body as a box of 30 × 30 mm by its height: how far it reaches along the plane's normal
            double reach = Math.abs(n[2]) * lv.halfH + (Math.abs(n[0]) + Math.abs(n[1])) * 15 + (Math.abs(n[2]) > 0.9 ? 0 : half);
            if (Math.abs(dist) > reach || (Math.abs(n[2]) > 0.9 && dist == -reach)) continue;   // a slice on a boundary belongs to one level
            double x = (d[0] * u[0] + d[1] * u[1] + d[2] * u[2]) / colSp, y = (d[0] * w[0] + d[1] * w[1] + d[2] * w[2]) / rowSp;
            out.add(new Object[]{(float) x, (float) y, lv.name, Boolean.TRUE});
        }
        for (Rib b : r.ribs) {
            float[] p = b.pts;
            // midline of this rib's vertebra: crossings close to it are the lamina, transverse process or rib head,
            // where a "Rib" label would sit on the vertebra itself
            double mid = b.level >= 0 && b.level < r.levels.size() ? r.levels.get(b.level).c[0] : Double.NaN;
            for (int i = 0; i + 5 < p.length; i += 3) {
                double d0 = (p[i] - pos[0]) * n[0] + (p[i + 1] - pos[1]) * n[1] + (p[i + 2] - pos[2]) * n[2];
                double d1 = (p[i + 3] - pos[0]) * n[0] + (p[i + 4] - pos[1]) * n[1] + (p[i + 5] - pos[2]) * n[2];
                if (Math.signum(d0) == Math.signum(d1) && Math.min(Math.abs(d0), Math.abs(d1)) > half) continue;
                double t = Math.abs(d0 - d1) < 1e-6 ? 0.5 : Math.max(0, Math.min(1, d0 / (d0 - d1)));
                double px = p[i] + t * (p[i + 3] - p[i]) - pos[0], py = p[i + 1] + t * (p[i + 4] - p[i + 1]) - pos[1], pz = p[i + 2] + t * (p[i + 5] - p[i + 2]) - pos[2];
                if (!Double.isNaN(mid) && Math.abs(px + pos[0] - mid) < RIB_LABEL_MIN_MM) continue;
                double x = (px * u[0] + py * u[1] + pz * u[2]) / colSp, y = (px * w[0] + py * w[1] + pz * w[2]) / rowSp;
                out.add(new Object[]{(float) x, (float) y, b.name, Boolean.FALSE});
                i += 9;   // one label per crossing
            }
        }
        return out;
    }
}
