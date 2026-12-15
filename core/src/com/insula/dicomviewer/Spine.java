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
 * Automatic vertebra and rib labels on CT (assistive, not validated). Rule-based, on the segmented 3D volume (Vol3D,
 * bone from Seg):
 *  1. the spinal canal: in each axial slice, a soft-tissue space enclosed by bone, with a vertebral body in front;
 *  2. vertebral bodies in front of the canal; intervertebral discs are dips in the bone density along the column;
 *  3. ribs: long thin bones whose inner end lies beside the spine, outside a cylinder around it;
 *  4. numbering: vertebrae carrying ribs are thoracic. The first rib-bearing vertebra below a rib-free one is T1;
 *     otherwise the last one above a rib-free one is T12; with no ribs, the sacrum (wide) makes the one above L5.
 * Unusual anatomy (cervical or lumbar ribs, 11 or 13 pairs, transitional vertebrae) shifts the count, so the result
 * says which anchor it used, and the viewer lets you move every label up or down by one level.
 */
final class Spine {
    static final class Level {
        String name;
        /** Body centre in patient mm; halfH: half the height (mm) along the body axis. */
        double[] c;
        double halfH;
        boolean ribs;
    }

    static final class Rib {
        String name;
        /** Points along the rib, patient mm, x y z triplets, from the spine outwards. */
        float[] pts;
        int level;
        boolean left;
    }

    static final class Result {
        /** How the levels were separated: "side" (rib necks / transverse processes) or "discs". */
        String method = "discs";
        /** True when no anatomical anchor was found: names carry a "?" and the note says so. */
        boolean uncertain;
        final List<Level> levels = new ArrayList<>();
        final List<Rib> ribs = new ArrayList<>();
        String anchor = "", note = "";
        /** For checking: canal and body tracks (voxel units), the density profile, and the discs (slice indices). */
        double[] dbgCx, dbgCy, dbgBy, dbgProf;
        List<Integer> dbgDiscs;
        /** Moves every name by whole levels (the viewer's "up one / down one"). */
        int shift, anchorLevel = -1, anchorOrd;
    }

    interface Progress { void update(String msg, int pct); }

    private Spine() { }

    static double PROM = Double.parseDouble(System.getProperty("spine.prom", "0.05")), HEIGHT_FACTOR = Double.parseDouble(System.getProperty("spine.hf", "1.05")), LAMBDA = Double.parseDouble(System.getProperty("spine.lambda", "3"));
    static int PROF_MAX = Integer.getInteger("spine.max", 500);
    static double SIGMA = Double.parseDouble(System.getProperty("spine.sigma", "1.5"));
    static boolean DEBUG = Boolean.getBoolean("spine.debug");

    // ---------------- names ----------------
    static final String[] ORDER;
    static {
        List<String> l = new ArrayList<>();
        for (int i = 1; i <= 7; i++) l.add("C" + i);
        for (int i = 1; i <= 12; i++) l.add("T" + i);
        for (int i = 1; i <= 5; i++) l.add("L" + i);
        l.add("S");
        ORDER = l.toArray(new String[0]);
    }

    static int ordinal(String n) { for (int i = 0; i < ORDER.length; i++) if (ORDER[i].equals(n)) return i; return -1; }

    /** Names every level from an anchor: level index li gets ORDER[oi], the rest follow. */
    static void name(Result r, int li, int oi) {
        r.anchorLevel = li; r.anchorOrd = oi;
        for (int i = 0; i < r.levels.size(); i++) {
            int o = oi + (i - li) + r.shift;
            r.levels.get(i).name = (o < 0 ? "C?" : o >= ORDER.length ? "S" : ORDER[o]) + (r.uncertain ? "?" : "");
        }
        for (Rib b : r.ribs) {
            String vn = r.levels.get(b.level).name;
            String side = b.left ? "L" : "R";
            // "Rib 8R": written so a left rib can't be read as a lumbar vertebra (L8)
            b.name = vn.startsWith("T") ? "Rib " + vn.substring(1) + side : "Rib " + side + " (" + vn + ")";
        }
    }

    /** Moves every label by d levels: +1 moves each name to the vertebra above (T12 goes where T11 was). */
    static void shift(Result r, int d) {
        if (r.anchorLevel < 0) return;
        r.shift += d;
        name(r, r.anchorLevel, r.anchorOrd);
    }

    // ---------------- detection ----------------
    static Result detect(Vol3D v, Progress p) throws Exception {
        if (!v.ct) throw new Exception("Spine labels need a CT series.");
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny;
        double s = v.sx;
        byte[] L = v.labels;
        short[] H = v.hu;
        // 1. canal centre per slice
        double[] cx = new double[nz], cy = new double[nz];
        java.util.Arrays.fill(cx, Double.NaN);
        java.util.Arrays.fill(cy, Double.NaN);
        int rayMax = (int) Math.ceil(22 / s), minGap = Math.max(1, (int) Math.round(3 / s));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        byte[] mark = new byte[sxy];
        int[] stack = new int[sxy];
        for (int k = 0; k < nz; k++) {
            if (p != null && k % 10 == 0) p.update("Finding the spinal canal", k * 40 / nz);
            int off = k * sxy;
            // body extent in this slice (for a rough midline)
            int bx0 = nx, bx1 = -1;
            for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) if ((L[off + j * nx + i] & 0x7F) != Seg.BG && (L[off + j * nx + i] & 0x7F) != Seg.LUNG) { if (i < bx0) bx0 = i; if (i > bx1) bx1 = i; }
            if (bx1 < 0) continue;
            double mid = (bx0 + bx1) / 2.0, best = -1;
            double sumX = 0, sumY = 0;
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
            if (best < 0) best = 0;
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
        if (k0 < 0 || bestLen * s < 60) throw new Exception("The spinal canal wasn't found. Spine labels need a CT that includes the spine, with bone visible.");
        interpolate(cx, k0, k1);
        interpolate(cy, k0, k1);
        // 3. body centre in front of the canal, and the bone density profile along the column
        double[] by = new double[nz], prof = new double[nz], depth = new double[nz];
        java.util.Arrays.fill(depth, Double.NaN);
        java.util.Arrays.fill(by, Double.NaN);
        List<Double> depths = new ArrayList<>();
        for (int k = k0; k <= k1; k++) {
            int i = (int) Math.round(cx[k]), j = (int) Math.round(cy[k]), off = k * sxy;
            int t0 = -1, t1 = -1;
            for (int t = 1; t <= (int) (70 / s) && j - t >= 0; t++) {
                int cc = L[off + (j - t) * nx + i] & 0x7F;
                int xx = off + (j - t) * nx + i, hh = H[xx], lc = L[xx] & 0x7F;
                boolean b = (bone(L[xx]) || (hh > 110 && lc != Seg.VESSEL)) && hh < 2200;   // cortex or marrow, not contrast in the aorta
                if (b && t0 < 0) t0 = t;
                if (b) t1 = t;
                else if (t0 >= 0 && t - t1 > 3) break;
            }
            if (t0 >= 0 && (t1 - t0) * s >= 15) { by[k] = j - (t0 + t1) / 2.0; depths.add((t1 - t0) * s); depth[k] = (t1 - t0) * s; }
        }
        smooth1(by, k0, k1, (int) Math.round(20 / s));
        smooth1(depth, k0, k1, (int) Math.round(30 / s));
        interpolate(depth, k0, k1);
        interpolate(by, k0, k1);
        if (Double.isNaN(by[k0])) throw new Exception("Vertebral bodies weren't found in front of the spinal canal.");
        // share of bone in a box in the middle of the vertebral body (12 × 20 mm): near 1 in a body, near 0 in a disc
        int bx = Math.max(1, (int) Math.round(6 / s)), byr = Math.max(1, (int) Math.round(10 / s));
        for (int k = k0; k <= k1; k++) {
            int ic = (int) Math.round(cx[k]), jc = (int) Math.round(by[k]), off = k * sxy;
            int hit = 0, n = 0;
            for (int dj = -byr; dj <= byr; dj++) for (int di = -bx; di <= bx; di++) {
                int ii = ic + di, jj = jc + dj;
                if (ii < 0 || jj < 0 || ii >= nx || jj >= ny) continue;
                int x = off + jj * nx + ii, h = H[x];
                if ((L[x] & 0x7F) == Seg.VESSEL || h >= 2200) continue;
                n++;
                if (bone(L[x]) || h > 130) hit++;
            }
            prof[k] = n == 0 ? 0 : hit / (double) n;
        }
        double[] sm = gauss(prof, k0, k1, SIGMA / s);
        if (DEBUG) { StringBuilder dd = new StringBuilder("depth:"); for (int k = k1; k >= k0; k -= 4) dd.append(String.format(java.util.Locale.ROOT, " %d:%.0f", Math.round(v.origin[2] + k * s), depth[k])); System.out.println(dd); }
        if (DEBUG) { StringBuilder db = new StringBuilder("profile:"); for (int k = k1; k >= k0; k--) db.append(String.format(java.util.Locale.ROOT, " %d:%.2f", Math.round(v.origin[2] + k * s), sm[k])); System.out.println(db); }
        // 4. discs: dips in density at least 12 mm apart
        if (p != null) p.update("Finding the discs", 50);
        // candidates: every local minimum, scored by how deep it is. The discs are then the chain of candidates that
        // best balances deep dips against regular spacing: a vertebra (with its disc) is about as tall as its body is
        // deep, so a dip in the middle of a body or a missed disc both cost.
        List<Integer> cand = new ArrayList<>();
        List<Double> score = new ArrayList<>();
        int win = (int) Math.round(9 / s);
        for (int k = k0 + 1; k < k1; k++) {
            if (!(sm[k] <= sm[k - 1] && sm[k] <= sm[k + 1])) continue;
            double lmax = -1e9, rmax = -1e9;
            for (int t = 1; t <= win; t++) { if (k - t >= k0) lmax = Math.max(lmax, sm[k - t]); if (k + t <= k1) rmax = Math.max(rmax, sm[k + t]); }
            double prom = Math.min(lmax, rmax) - sm[k];
            if (prom < PROM) continue;
            cand.add(k);
            score.add(prom);
        }
        int nc = cand.size();
        double[] best = new double[nc];
        int[] prev = new int[nc];
        for (int b = 0; b < nc; b++) {
            best[b] = score.get(b);
            prev[b] = -1;
            for (int a = 0; a < b; a++) {
                double g = (cand.get(b) - cand.get(a)) * s;
                double dep = depth[(cand.get(a) + cand.get(b)) / 2];
                double e = Math.max(14, (Double.isNaN(dep) ? 25 : dep) * HEIGHT_FACTOR);
                if (g < 0.55 * e || g > 1.7 * e) continue;
                double dev = (g - e) / e, v2 = best[a] + score.get(b) - LAMBDA * dev * dev;
                if (v2 > best[b]) { best[b] = v2; prev[b] = a; }
            }
        }
        int end = -1;
        for (int b = 0; b < nc; b++) if (end < 0 || best[b] > best[end]) end = b;
        List<Integer> discs = new ArrayList<>();
        for (int b = end; b >= 0; b = prev[b]) discs.add(0, cand.get(b));
        // 4b. Levels from the side: rib necks and transverse processes, one pair per vertebra, just beside the canal.
        // In the chest this is far clearer than the thin thoracic discs (especially with thick slices).
        List<Integer> lat = lateralPeaks(v, cx, cy, depth, k0, k1);
        Result r = new Result();
        r.dbgCx = cx; r.dbgCy = cy; r.dbgBy = by; r.dbgProf = sm; r.dbgDiscs = discs;
        List<int[]> segs = new ArrayList<>();
        if (lat.size() >= Math.max(4, discs.size())) {
            // a vertebra around each peak; boundaries half-way between peaks
            for (int i = lat.size() - 1; i >= 0; i--) {
                int c = lat.get(i);
                int lo = i > 0 ? (lat.get(i - 1) + c) / 2 : Math.max(k0, c - (lat.size() > 1 ? (lat.get(1) - lat.get(0)) / 2 : 5));
                int hi = i + 1 < lat.size() ? (c + lat.get(i + 1)) / 2 : Math.min(k1, c + (lat.size() > 1 ? (lat.get(i) - lat.get(i - 1)) / 2 : 5));
                segs.add(new int[]{lo, hi});
            }
            r.method = "side";
        } else {
            if (discs.size() < 2) throw new Exception("Too few discs were found to separate the vertebrae.");
            // levels between discs, from the head down (z grows towards the head, so iterate downwards)
            for (int i = discs.size() - 1; i > 0; i--) segs.add(new int[]{discs.get(i - 1), discs.get(i)});
            double medianH = 0;
            { List<Integer> hs = new ArrayList<>(); for (int[] g : segs) hs.add(g[1] - g[0]); Collections.sort(hs); medianH = hs.get(hs.size() / 2); }
            if (k1 - discs.get(discs.size() - 1) >= 0.6 * medianH) segs.add(0, new int[]{discs.get(discs.size() - 1), k1});
            if (discs.get(0) - k0 >= 0.6 * medianH) segs.add(new int[]{k0, discs.get(0)});
            r.method = "discs";
        }
        for (int[] g : segs) {
            int kc = (g[0] + g[1]) / 2;
            Level lv = new Level();
            lv.c = new double[]{v.origin[0] + cx[kc] * s, v.origin[1] + by[kc] * s, v.origin[2] + kc * s};
            lv.halfH = (g[1] - g[0]) * s / 2;
            r.levels.add(lv);
        }
        // 5. ribs
        if (p != null) p.update("Finding the ribs", 60);
        findRibs(v, r, cx, cy, by, k0, k1, segs);
        // 6. numbering
        number(v, r, cx, by, segs);
        if (p != null) p.update("Done", 100);
        return r;
    }

    /**
     * Ribs, level by level and side by side: bone just outside the spine (28–42 mm from its axis, beside or behind the
     * canal) that continues outwards, within the level's height, to more than 85 mm from the axis. Transverse processes
     * end before that; the pelvis and scapula are much bulkier.
     */
    static void findRibs(Vol3D v, Result r, double[] cx, double[] cy, double[] by, int k0, int k1, List<int[]> segs) {
        ribsByComponent(v, r, cx, cy, by, k0, k1, segs);
        ribsNearSpine(v, r, cx, cy, by, k0, k1, segs);
        for (Rib b : r.ribs) r.levels.get(b.level).ribs = true;
    }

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

    /**
     * Rib necks and transverse processes beside the canal (28–50 mm to each side, from 8 mm in front of the canal to
     * 22 mm behind it): their bone comes and goes once per vertebra. Peaks of that profile (both sides together),
     * chained with a spacing prior, give one level each. Returns slice indices from the feet up.
     */
    static List<Integer> lateralPeaks(Vol3D v, double[] cx, double[] cy, double[] depth, int k0, int k1) {
        double s = v.sx;
        int nx = v.nx, ny = v.ny, sxy = nx * ny;
        int x0 = (int) Math.round(28 / s), x1 = (int) Math.round(50 / s), y0 = (int) Math.round(-8 / s), y1 = (int) Math.round(22 / s);
        double[] f = new double[v.nz];
        double area = 2.0 * (x1 - x0 + 1) * (y1 - y0 + 1);
        for (int k = k0; k <= k1; k++) {
            int ic = (int) Math.round(cx[k]), jc = (int) Math.round(cy[k]), c = 0;
            for (int side = -1; side <= 1; side += 2) for (int dx = x0; dx <= x1; dx++) for (int dj = y0; dj <= y1; dj++) {
                int i = ic + side * dx, j = jc + dj;
                if (i < 0 || j < 0 || i >= nx || j >= ny) continue;
                int x = k * sxy + j * nx + i;
                if (bone(v.labels[x]) && v.hu[x] < 2200) c++;
            }
            f[k] = c / area;
        }
        double[] g = gauss(f, k0, k1, 2.0 / s);
        List<Integer> cand = new ArrayList<>();
        List<Double> score = new ArrayList<>();
        int win = (int) Math.round(9 / s);
        for (int k = k0 + 1; k < k1; k++) {
            if (!(g[k] >= g[k - 1] && g[k] >= g[k + 1]) || g[k] <= 0) continue;
            double lmin = 1e9, rmin = 1e9;
            for (int t = 1; t <= win; t++) { if (k - t >= k0) lmin = Math.min(lmin, g[k - t]); if (k + t <= k1) rmin = Math.min(rmin, g[k + t]); }
            double prom = g[k] - Math.max(lmin == 1e9 ? 0 : lmin, rmin == 1e9 ? 0 : rmin);
            if (prom < 0.015) continue;
            cand.add(k);
            score.add(Math.min(1, prom * 10));
        }
        int nc = cand.size();
        double[] best = new double[nc];
        int[] prev = new int[nc];
        for (int b = 0; b < nc; b++) {
            best[b] = score.get(b);
            prev[b] = -1;
            for (int a = 0; a < b; a++) {
                double gap = (cand.get(b) - cand.get(a)) * s;
                double dep = depth[(cand.get(a) + cand.get(b)) / 2];
                double e = Math.max(16, (Double.isNaN(dep) ? 25 : dep) * 0.95);
                if (gap < 0.55 * e || gap > 1.6 * e) continue;
                double dev = (gap - e) / e, v2 = best[a] + score.get(b) - 1.5 * dev * dev;
                if (v2 > best[b]) { best[b] = v2; prev[b] = a; }
            }
        }
        int end = -1;
        for (int b = 0; b < nc; b++) if (end < 0 || best[b] > best[end]) end = b;
        List<Integer> out = new ArrayList<>();
        for (int b = end; b >= 0; b = prev[b]) out.add(0, cand.get(b));
        if (DEBUG) { StringBuilder d = new StringBuilder("lateral peaks:"); for (int k : out) d.append(' ').append(Math.round(v.origin[2] + k * s)); System.out.println(d); }
        return out;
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

    static void number(Vol3D v, Result r, double[] cx, double[] by, List<int[]> segs) {
        int n = r.levels.size();
        // A level carries ribs if a rib was traced from it, or rib bone lies well out to its side and behind
        // (the rib angles; lumbar transverse processes end sooner).
        // Only fills gaps between rib-bearing levels: ribs slope down as they run out, so rib bone to the side of a
        // vertebra may belong to the one above (that would push T12 down a level).
        for (int i = 1; i + 1 < n; i++)
            if (!r.levels.get(i).ribs && r.levels.get(i - 1).ribs && r.levels.get(i + 1).ribs && farRibs(v, segs.get(i), cx, by)) r.levels.get(i).ribs = true;
        int top = -1;
        for (int i = 0; i < n; i++) if (r.levels.get(i).ribs) { top = i; break; }
        if (top >= 0) {
            // the uppermost change from ribs to no ribs is T12/L1 (iliac wings low down can look like ribs)
            int t12 = -1;
            for (int i = top; i + 1 < n; i++) if (r.levels.get(i).ribs && !r.levels.get(i + 1).ribs && (i + 2 >= n || !r.levels.get(i + 2).ribs)) { t12 = i; break; }
            int bot = -1;
            for (int i = 0; i < n; i++) if (r.levels.get(i).ribs) bot = i;
            // Rib tracing can miss the short 11th and 12th ribs, or take a clavicle for a first rib, so each
            // boundary found is checked against the tracheal carina (whose usual level is the T4/T5 disc, T4 to T6).
            double carPos = carinaPos(v, r, cx, by, segs);          // in level units from the top, or NaN
            double target = ordinal("T4") + 0.5;
            List<Object[]> cands = new ArrayList<>();             // {level, ordinal, text}
            if (t12 >= 0) cands.add(new Object[]{t12, ordinal("T12"), "Last rib-bearing vertebra above ones without ribs: T12."});
            if (top > 0) cands.add(new Object[]{top, ordinal("T1"), "First rib-bearing vertebra below one without ribs (C7): T1."});
            Object[] pick = null;
            double off = Double.NaN;
            for (Object[] c : cands) {
                double d = Double.isNaN(carPos) ? 0 : Math.abs((Integer) c[1] + carPos - (Integer) c[0] - target);
                if (pick == null || d < off) { pick = c; off = d; }
            }
            if (pick != null && (Double.isNaN(carPos) || off <= 1.6)) {
                name(r, (Integer) pick[0], (Integer) pick[1]);
                r.anchor = (String) pick[2] + (Double.isNaN(carPos) ? "" : " The tracheal carina agrees.");
            } else if (!Double.isNaN(carPos)) {
                int li = (int) Math.max(0, Math.min(n - 1, Math.round(carPos)));
                // the carina at the T4/T5 disc: the level holding it is T4 if it's in its lower half, else T5
                name(r, li, carPos - li >= 0 ? ordinal("T4") : ordinal("T5"));
                r.anchor = "Numbered from the tracheal carina, taken as the T4/T5 disc (usually T4 to T6)" + (pick != null ? ", because the ribs gave a count that doesn't fit it (a rib may have been missed)." : ": the first and last ribs aren't both in the scan.") + " Check against T1 or T12 if the scan shows them.";
            } else { r.uncertain = true; name(r, bot, ordinal("T12")); r.anchor = "Every vertebra in the scan carries ribs and neither the first rib, the last rib, nor the carina is in it, so the numbers are a guess (marked ?)."; }
            int count = 0;
            for (int i = 0; i < n; i++) if (r.levels.get(i).ribs) count++;
            if (t12 >= 0 && top > 0 && count > 12)
                r.note = count + " rib-bearing vertebrae were found instead of 12 (an extra or missing rib, a transitional vertebra, or a rib that wasn't detected). Check the numbering.";
            return;
        }
        // no ribs: a sacrum (much wider bone at body level) at the bottom makes the one above L5
        int last = n - 1;
        double wLast = width(v, r.levels.get(last)), wPrev = n > 1 ? width(v, r.levels.get(last - 1)) : 0;
        if (n > 1 && wLast > 90 && wLast > 1.4 * wPrev) { name(r, last - 1, ordinal("L5")); r.levels.get(last).name = "S"; r.anchor = "Sacrum at the bottom of the scan: the vertebra above it is L5."; return; }
        for (int i = 0; i < n; i++) r.levels.get(i).name = "V" + (i + 1);
        r.anchor = "No ribs or sacrum in the scan, so the vertebrae couldn't be numbered (shown as V1, V2… from the top).";
    }

    /**
     * Rib bone 55–95 mm to either side of the canal and from 25 mm in front of it to 35 mm behind, over the middle
     * of the level, as thin pieces (a rib's cross-section), not a broad plate (an iliac wing or a scapula).
     */
    static boolean farRibs(Vol3D v, int[] seg, double[] cx, double[] by) {
        double s = v.sx;
        int nx = v.nx, ny = v.ny, sxy = nx * ny;
        int k0 = seg[0] + (seg[1] - seg[0]) / 4, k1 = seg[1] - (seg[1] - seg[0]) / 4;
        int x0 = (int) Math.round(55 / s), x1 = (int) Math.round(95 / s);
        int sides = 0;
        for (int side = -1; side <= 1; side += 2) {
            int slices = 0, total = 0;
            for (int k = Math.max(0, k0); k <= Math.min(v.nz - 1, k1); k++) {
                if (Double.isNaN(cx[k]) || Double.isNaN(by[k])) continue;
                int ic = (int) Math.round(cx[k]), jb = (int) Math.round(by[k]);
                int canal = jb + (int) Math.round(25 / s);   // roughly the canal, behind the body centre
                int c = 0;
                for (int dx = x0; dx <= x1; dx++) for (int dj = (int) Math.round(-25 / s); dj <= (int) Math.round(35 / s); dj++) {
                    int i = ic + side * dx, j = canal + dj;
                    if (i < 0 || j < 0 || i >= nx || j >= ny) continue;
                    int x = k * sxy + j * nx + i;
                    if (bone(v.labels[x]) && v.hu[x] < 2200) c++;
                }
                double mm2 = c * s * s;
                if (mm2 >= 40 && mm2 <= 900) slices++;
                total++;
            }
            if (total > 0 && slices * 2 >= total) sides++;
        }
        return sides >= 1;
    }

    /** The carina's height in level units: i at the middle of level i (levels from the head down), or NaN. */
    static double carinaPos(Vol3D v, Result r, double[] cx, double[] by, List<int[]> segs) {
        int k = carina(v, r, cx, by, segs);
        if (k < 0) return Double.NaN;
        for (int i = 0; i < segs.size(); i++) {
            int lo = segs.get(i)[0], hi = segs.get(i)[1];
            if (k >= lo && k <= hi) return i - 0.5 + (hi - k) / (double) Math.max(1, hi - lo);
        }
        return Double.NaN;
    }

    /**
     * The tracheal carina: going down, the first slice where the air column in front of the spine (within 30 mm of
     * the midline, 15 to 90 mm in front of the vertebral body) splits into two tubes (the main bronchi) for at least
     * 4 mm. Returns its slice, or -1 (not in the scan, or no single trachea above it).
     */
    static int carina(Vol3D v, Result r, double[] cx, double[] by, List<int[]> segs) {
        double s = v.sx;
        int nx = v.nx, ny = v.ny, sxy = nx * ny;
        int xr = (int) Math.round(30 / s), yA = (int) Math.round(90 / s), yB = (int) Math.round(15 / s);
        int minArea = Math.max(2, (int) Math.round(20 / (s * s)));
        int[] comps = new int[v.nz];
        java.util.Arrays.fill(comps, -1);
        byte[] mark = new byte[sxy];
        int[] stack = new int[sxy];
        // the trachea runs above the top of the canal track (often just past it): carry the last position on
        cx = cx.clone(); by = by.clone();
        int first = -1, last = -1;
        for (int k = 0; k < v.nz; k++) if (!Double.isNaN(cx[k]) && !Double.isNaN(by[k])) { if (first < 0) first = k; last = k; }
        if (first < 0) return -1;
        for (int k = last + 1; k < v.nz; k++) { cx[k] = cx[last]; by[k] = by[last]; }
        for (int k = 0; k < first; k++) { cx[k] = cx[first]; by[k] = by[first]; }
        for (int k = 0; k < v.nz; k++) {
            if (Double.isNaN(cx[k]) || Double.isNaN(by[k])) continue;
            int ic = (int) Math.round(cx[k]), jb = (int) Math.round(by[k]);
            java.util.Arrays.fill(mark, (byte) 0);
            for (int j = Math.max(0, jb - yA); j <= Math.min(ny - 1, jb - yB); j++)
                for (int i = Math.max(0, ic - xr); i <= Math.min(nx - 1, ic + xr); i++) if (v.hu[k * sxy + j * nx + i] < -850) mark[j * nx + i] = 1;
            int n = 0;
            for (int y0 = 0; y0 < sxy; y0++) {
                if (mark[y0] != 1) continue;
                int cnt = 0, sp = 1;
                stack[0] = y0; mark[y0] = 2;
                while (sp > 0) {
                    int yy = stack[--sp], yi = yy % nx;
                    cnt++;
                    int[] nb = {yy - 1, yy + 1, yy - nx, yy + nx};
                    for (int z : nb) if (z >= 0 && z < sxy && mark[z] == 1 && Math.abs(z % nx - yi) <= 1) { mark[z] = 2; stack[sp++] = z; }
                }
                if (cnt >= minArea) n++;
            }
            comps[k] = n;
        }
        int need = Math.max(2, (int) Math.round(4 / s)), above = Math.max(2, (int) Math.round(10 / s));
        for (int k = v.nz - 1 - above; k >= need; k--) {
            boolean split = true, single = true;
            for (int t = 0; t < need; t++) if (comps[k - t] != 2) split = false;
            for (int t = 1; t <= above; t++) if (comps[k + t] != 1) single = false;
            if (split && single) {
                if (DEBUG) System.out.println("carina at z=" + Math.round(v.origin[2] + k * s));
                return k;
            }
        }
        return -1;
    }

    /** Width (mm) of the bone across the body centre row at a level's middle. */
    static double width(Vol3D v, Level lv) {
        int i0 = (int) Math.round((lv.c[0] - v.origin[0]) / v.sx), j0 = (int) Math.round((lv.c[1] - v.origin[1]) / v.sy), k = (int) Math.round((lv.c[2] - v.origin[2]) / v.sz);
        if (k < 0 || k >= v.nz || j0 < 0 || j0 >= v.ny) return 0;
        int lo = i0, hi = i0;
        for (int dj = -3; dj <= 3; dj++) {
            int j = j0 + dj;
            if (j < 0 || j >= v.ny) continue;
            for (int i = 0; i < v.nx; i++) if (bone(v.labels[v.idx(i, j, k)])) { lo = Math.min(lo, i); hi = Math.max(hi, i); }
        }
        return (hi - lo) * v.sx;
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

    static void smooth1(double[] a, int k0, int k1, int w) {
        double[] o = a.clone();
        for (int k = k0; k <= k1; k++) {
            List<Double> l = new ArrayList<>();
            for (int t = -w; t <= w; t++) { int q = k + t; if (q >= k0 && q <= k1 && !Double.isNaN(a[q])) l.add(a[q]); }
            if (l.size() >= 3) { Collections.sort(l); o[k] = l.get(l.size() / 2); }
        }
        System.arraycopy(o, k0, a, k0, k1 - k0 + 1);
    }

    static double[] gauss(double[] a, int k0, int k1, double sigma) {
        double[] o = new double[a.length];
        int w = (int) Math.ceil(3 * sigma);
        for (int k = k0; k <= k1; k++) {
            double sum = 0, ws = 0;
            for (int t = -w; t <= w; t++) { int q = k + t; if (q < k0 || q > k1) continue; double g = Math.exp(-t * t / (2 * sigma * sigma)); sum += g * a[q]; ws += g; }
            o[k] = sum / ws;
        }
        return o;
    }

    // ---------------- running from a series ----------------
    /** Results per series UID, for the session. */
    static final java.util.Map<String, Result> CACHE = new java.util.HashMap<>();

    /** Builds a light 3D volume (about 2 mm voxels), separates bone, and labels it. */
    static Result run(Library.Series se, final Progress p) throws Exception {
        if (!"CT".equals(se.modality)) throw new Exception("Spine and rib labels need a CT series.");
        if (se.slices().size() < 20) throw new Exception("Spine labels need a stack of at least 20 slices.");
        Volume full = Volume.build(se, new Library.Progress() { public void update(int d, int t, String m) { if (p != null) p.update("Reading the series", t > 0 ? d * 30 / t : 0); } });
        Vol3D v = Vol3D.from(full, 2);
        full = null;
        Seg.Params prm = Seg.estimate(v);
        Seg.segment(v, prm, new Seg.Progress() { public void update(String m, int pct) { if (p != null) p.update("Finding bone", 30 + pct * 30 / 100); } });
        Result r = detect(v, new Progress() { public void update(String m, int pct) { if (p != null) p.update(m, 60 + pct * 40 / 100); } });
        synchronized (CACHE) { CACHE.put(se.uid, r); }
        return r;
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
            double reach = Math.abs(n[2]) * lv.halfH + (Math.abs(n[0]) + Math.abs(n[1])) * 15 + half;
            if (Math.abs(dist) > reach) continue;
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
