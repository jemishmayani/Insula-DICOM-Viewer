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
        /** The scan starts just below the carina (both main bronchi in its first slices). */
        boolean carinaAbove;
        final List<Level> levels = new ArrayList<>();
        final List<Rib> ribs = new ArrayList<>();
        String anchor = "", note = "";
        /** For checking: canal and body tracks (voxel units), the density profile, and the discs (slice indices). */
        double[] dbgCx, dbgCy, dbgBy, dbgProf;
        List<Integer> dbgDiscs;
        /** Moves every name by whole levels (the viewer's "up one / down one"). */
        int shift, anchorLevel = -1, anchorOrd;
        /** The level found to be the sacrum (much wider than the vertebra above it), or -1. Only it is named S. */
        int sacrumLevel = -1;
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
        int sIdx = ORDER.length - 1;
        for (int i = 0; i < r.levels.size(); i++) {
            int o = oi + (i - li) + r.shift;
            String n;
            if (i == r.sacrumLevel) n = "S";                          // found as the sacrum by its shape, whatever the count
            else if (o < 0) n = "C?";
            else if (o >= sIdx && r.sacrumLevel >= 0) n = "L" + (o - ordinal("L1") + 1);   // a sixth lumbar vertebra above the sacrum, not "S"
            else n = o >= sIdx ? "S" : ORDER[o];
            r.levels.get(i).name = n + (r.uncertain ? "?" : "");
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
        // Share of bone in a 12 × 20 mm patch in the middle of the vertebral body, laid across the spine's own axis
        // rather than flat in the slice: the column curves (kyphosis, lordosis), and a disc tilted against the slice
        // would otherwise be smeared over the slices above and below. Near 1 in a body, near 0 in a disc.
        int dk = Math.max(2, (int) Math.round(10 / s));
        double ra = 6 / s, rb = 10 / s;
        for (int k = k0; k <= k1; k++) {
            int ka = Math.max(k0, k - dk), kb = Math.min(k1, k + dk);
            double tx = (cx[kb] - cx[ka]) / Math.max(1, kb - ka), ty = (by[kb] - by[ka]) / Math.max(1, kb - ka), tz = 1;
            double tl = Math.sqrt(tx * tx + ty * ty + tz * tz);
            tx /= tl; ty /= tl; tz /= tl;
            // u: left-right, made square to the axis; w = axis × u: front-back across the axis
            double ux = 1 - tx * tx, uy = -tx * ty, uz = -tx * tz, ul = Math.sqrt(ux * ux + uy * uy + uz * uz);
            ux /= ul; uy /= ul; uz /= ul;
            double wx = ty * uz - tz * uy, wy = tz * ux - tx * uz, wz = tx * uy - ty * ux;
            int hit = 0, n = 0;
            for (int bi = -(int) Math.ceil(rb); bi <= (int) Math.ceil(rb); bi++) for (int ai = -(int) Math.ceil(ra); ai <= (int) Math.ceil(ra); ai++) {
                int ii = (int) Math.round(cx[k] + ai * ux + bi * wx), jj = (int) Math.round(by[k] + ai * uy + bi * wy), kk = (int) Math.round(k + ai * uz + bi * wz);
                if (ii < 0 || jj < 0 || kk < 0 || ii >= nx || jj >= ny || kk >= nz) continue;
                int x = kk * sxy + jj * nx + ii, h = H[x];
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
        // Fill a missed side peak: two levels' worth of gap between peaks gets one in the middle (at the strongest
        // lateral bone between them would be better, but the gap itself is the evidence).
        if (lat.size() >= 4) {
            List<Integer> gs = new ArrayList<>();
            for (int i = 1; i < lat.size(); i++) gs.add(lat.get(i) - lat.get(i - 1));
            Collections.sort(gs);
            double mg = gs.get(gs.size() / 2);
            for (int i = 1; i < lat.size(); i++) {
                int gap = lat.get(i) - lat.get(i - 1);
                int n = (int) Math.round(gap / mg);
                if (gap >= 1.55 * mg && n >= 2) {
                    for (int q = 1; q < n; q++) lat.add(i - 1 + q, lat.get(i - 1) + gap * q / n);
                    i += n - 1;
                }
            }
        }
        double[] eArr = new double[1];
        // The disc chain wins when it is regular (its levels within about 15% of each other): it is measured along
        // the spine's curve and sits on the discs themselves. Otherwise the side peaks lead and the chain fills in.
        List<Integer> chainFirst = discChain(v, sm, depth, lat, k0, k1, s, eArr);
        boolean regular = false;
        if (chainFirst != null && chainFirst.size() >= 4) {
            double sum = 0, sq = 0;
            int ng = chainFirst.size() - 1;
            for (int i = 1; i < chainFirst.size(); i++) { double g = chainFirst.get(i) - chainFirst.get(i - 1); sum += g; sq += g * g; }
            double mean = sum / ng, sd = Math.sqrt(Math.max(0, sq / ng - mean * mean));
            regular = sd / mean <= 0.15;
            if (DEBUG) System.out.println("chain regularity " + Math.round(100 * sd / mean) + "%");
        }
        if (!regular && lat.size() >= Math.max(4, discs.size() - 1)) {
            // A peak (transverse processes, rib necks) lies in the upper part of its vertebra, just below the disc
            // above it. The disc between two peaks is where the body's bone profile dips, looked for in the lower
            // two thirds of the gap; without a clear dip it is taken a third of the way up.
            int nl = lat.size();
            int[] disc = new int[nl + 1];   // disc[i]: lower boundary of the level at peak i; disc[nl]: top
            for (int i = 1; i < nl; i++) {
                int a = lat.get(i - 1), b = lat.get(i), gap = b - a;
                int lo = a + (int) Math.round(0.15 * gap), hi = a + (int) Math.round(0.65 * gap), bk = a + (int) Math.round(0.35 * gap);
                double mn = 1e9, edge = Math.min(sm[a], sm[b]);
                for (int k = lo; k <= hi; k++) if (sm[k] < mn) { mn = sm[k]; bk = k; }
                disc[i] = mn < edge - 0.03 ? bk : a + (int) Math.round(0.35 * gap);
            }
            int g0 = nl > 1 ? lat.get(1) - lat.get(0) : (int) Math.round(25 / s), gN = nl > 1 ? lat.get(nl - 1) - lat.get(nl - 2) : g0;
            disc[0] = Math.max(k0, lat.get(0) - (int) Math.round(0.65 * g0));
            disc[nl] = Math.min(k1, lat.get(nl - 1) + (int) Math.round(0.35 * gN));
            for (int i = nl - 1; i >= 0; i--) segs.add(new int[]{disc[i], Math.max(disc[i] + 1, disc[i + 1])});
            // where the side peaks run out (or skip a level), the disc chain carries on
            List<Integer> dl = discChain(v, sm, depth, lat, k0, k1, s, eArr);
            if (dl != null) mergeChain(segs, dl, sm, s);
            r.method = "side";
        } else {
            List<Integer> dl = discChain(v, sm, depth, lat, k0, k1, s, eArr);
            if (dl == null) throw new Exception("Too few discs were found to separate the vertebrae.");
            double e = eArr[0];
            for (int i = dl.size() - 1; i > 0; i--) segs.add(new int[]{dl.get(i - 1), dl.get(i)});
            if ((k1 - dl.get(dl.size() - 1)) * s >= 0.6 * e) segs.add(0, new int[]{dl.get(dl.size() - 1), Math.min(k1, dl.get(dl.size() - 1) + (int) Math.round(e / s))});
            if ((dl.get(0) - k0) * s >= 0.6 * e) segs.add(new int[]{Math.max(k0, dl.get(0) - (int) Math.round(e / s)), dl.get(0)});
            r.method = "discs";
        }
        splitTall(segs, sm, s);
        for (int[] g : segs) {
            int kc = (g[0] + g[1]) / 2;
            Level lv = new Level();
            double bodyY = bodyCentre(v, g, cx, cy);
            lv.c = new double[]{v.origin[0] + cx[kc] * s, v.origin[1] + (Double.isNaN(bodyY) ? by[kc] : bodyY) * s, v.origin[2] + kc * s};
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
        // A level cut by the top or bottom of the scan may have its ribs outside it, so it is no evidence of a
        // rib-free vertebra (a chest scan ending halfway down T11 once gave a "last rib" at T10).
        int edge = Math.max(1, (int) Math.round(3 / v.sx));
        boolean[] free = new boolean[n];
        for (int i = 0; i < n; i++) free[i] = !r.levels.get(i).ribs && segs.get(i)[1] < v.nz - 1 - edge && segs.get(i)[0] > edge && ribsVisible(v, r.levels.get(i));
        // a sacrum (much wider bone at body level) at the bottom: it alone is named S
        if (n > 1) {
            double wLast = width(v, r.levels.get(n - 1)), wPrev = width(v, r.levels.get(n - 2));
            if (wLast > 90 && wLast > 1.4 * wPrev) r.sacrumLevel = n - 1;
        }
        // Ribs are found by bone reaching 80 mm or more out from the spine. In a scan cropped closer than that round
        // the spine (as many spine reformats are) they can't be counted, so they can't number the vertebrae either.
        boolean ribsInView = false;
        for (int i = 0; i < n; i++) ribsInView |= ribsVisible(v, r.levels.get(i));
        int top = -1;
        for (int i = 0; i < n && ribsInView; i++) if (r.levels.get(i).ribs) { top = i; break; }
        if (top >= 0) {
            // the uppermost change from ribs to no ribs is T12/L1 (iliac wings low down can look like ribs)
            int t12 = -1;
            for (int i = top; i + 1 < n; i++) if (r.levels.get(i).ribs && free[i + 1] && (i + 2 >= n || !r.levels.get(i + 2).ribs)) { t12 = i; break; }
            int bot = -1;
            for (int i = 0; i < n; i++) if (r.levels.get(i).ribs) bot = i;
            // Rib tracing can miss the short 11th and 12th ribs, or take a clavicle for a first rib, so each
            // boundary found is checked against the tracheal carina (whose usual level is the T4/T5 disc, T4 to T6).
            double carPos = carinaPos(v, r, cx, by, segs);          // in level units from the top, or NaN
            if (!Double.isNaN(carPos)) {
                // The carina lies at T4/T5, among rib-bearing vertebrae. Air found at a level with no ribs on it or
                // beside it is in the neck (pharynx, larynx) or the abdomen (bowel), not the airway: on public CT
                // scans with expert labels, such air numbered whole scans 3 to 16 levels off.
                int li = (int) Math.max(0, Math.min(n - 1, Math.round(carPos)));
                boolean ribsNear = false;
                for (int i = Math.max(0, li - 1); i <= Math.min(n - 1, li + 1); i++) ribsNear |= r.levels.get(i).ribs;
                if (!ribsNear) { carPos = Double.NaN; r.carinaAbove = false; }
            }
            double target = ordinal("T4") + 0.5;
            List<Object[]> cands = new ArrayList<>();             // {level, ordinal, text}
            if (t12 >= 0) cands.add(new Object[]{t12, ordinal("T12"), "Last rib-bearing vertebra above ones without ribs: T12."});
            // T1 needs T2 below it with ribs too: a single "rib" low in a lumbar scan is an iliac wing (on VerSe it
            // made a lumbar scan's L5 into T1, 16 levels off)
            boolean t1ok = top > 0 && free[top - 1] && top + 1 < n && r.levels.get(top + 1).ribs;
            if (t1ok) cands.add(new Object[]{top, ordinal("T1"), "First rib-bearing vertebra below one without ribs (C7): T1."});
            Object[] pick = null;
            double off = Double.NaN;
            // A count is shown without a question mark only when a second landmark settles the exact level (below). The
            // carina can't: it lies anywhere from T4 to T6, so a count one level off agrees with it too. On 35 VerSe
            // CTs, 21 of the 25 wrong names that 1.23.0 showed without a "?" were on two scans it had agreed with.
            for (Object[] c : cands) {
                double d = Double.isNaN(carPos) ? 0 : Math.abs((Integer) c[1] + carPos - (Integer) c[0] - target);
                if (pick == null || d < off) { pick = c; off = d; }
            }
            if (pick != null && !Double.isNaN(carPos) && off > 3.5) {
                // The carina varies between T3 and T7; a count from the ribs that puts it further away than that
                // means the air tubes were not the carina (the ribs can be wrong by a level, not by four).
                name(r, (Integer) pick[0], (Integer) pick[1]);
                r.anchor = (String) pick[2] + " Air tubes taken for the carina were too far from where it lies on this count, so they were not used.";
            } else if (pick != null && (Double.isNaN(carPos) || off <= 1.6)) {
                name(r, (Integer) pick[0], (Integer) pick[1]);
                r.anchor = (String) pick[2] + (Double.isNaN(carPos) ? "" : " The tracheal carina agrees to within a level or two.");
            } else if (pick != null && r.carinaAbove) {
                // Air tubes in the first slices are weaker evidence than a change from ribs to none: the carina
                // above the scan is only seen as two tubes at its edge, so here it checks the ribs but doesn't overrule them.
                name(r, (Integer) pick[0], (Integer) pick[1]);
                r.anchor = (String) pick[2] + " Two air tubes at the top of the scan looked like the main bronchi just below the carina, but they don't fit this count, so they were not used. Check the count.";
            } else if (!Double.isNaN(carPos)) {
                int li = (int) Math.max(0, Math.min(n - 1, Math.round(carPos)));
                // the carina at the T4/T5 disc: the level holding it is T4 if it's in its lower half, else T5
                name(r, li, carPos - li >= 0 ? ordinal("T4") : ordinal("T5"));
                r.anchor = (r.carinaAbove ? "The scan starts just below the tracheal carina; numbered from it" : "Numbered from the tracheal carina") + ", taken as the T4/T5 disc (usually T4 to T6)" + (pick != null ? ", because the ribs gave a count that doesn't fit it (a rib may have been missed)." : ": the first and last ribs aren't both in the scan.") + " Check against T1 or T12 if the scan shows them.";
            } else if (r.sacrumLevel >= 1) {
                name(r, r.sacrumLevel - 1, ordinal("L5"));
                r.anchor = "Sacrum at the bottom of the scan: the vertebra above it is L5 (neither the first rib, the last rib, nor the carina is in the scan).";
            } else { r.uncertain = true; name(r, bot, ordinal("T12")); r.anchor = "Every vertebra in the scan carries ribs and neither the first rib, the last rib, nor the carina is in it, so the numbers are a guess (marked ?)."; }
            int count = 0;
            for (int i = 0; i < n; i++) if (r.levels.get(i).ribs) count++;
            if (!r.uncertain && r.anchorLevel >= 0) {
                // second landmarks that settle the level: both rib boundaries 12 levels apart, or the sacrum five
                // rib-free levels below the last rib
                boolean ribsAgree = t12 >= 0 && t1ok && count == 12 && t12 - top == 11 && r.anchorOrd + (t12 - r.anchorLevel) == ordinal("T12");
                boolean sacrumAgrees = t12 >= 0 && r.sacrumLevel >= 1 && r.sacrumLevel - t12 - 1 == 5 && r.anchorOrd + (t12 - r.anchorLevel) == ordinal("T12");
                if (ribsAgree && !r.anchor.contains("First rib")) r.anchor += " The first rib agrees.";
                if (sacrumAgrees) r.anchor += " The sacrum agrees.";
                if (!ribsAgree && !sacrumAgrees) {
                    r.uncertain = true;
                    name(r, r.anchorLevel, r.anchorOrd);
                    r.anchor += " No second landmark settles the exact level, so every name carries a question mark: count the vertebrae yourself.";
                }
            }
            List<String> notes = new ArrayList<>();
            if (t12 >= 0 && t1ok && count != 12)
                notes.add(count + " rib-bearing vertebrae were found instead of 12 (an extra or missing rib, a transitional vertebra, or a rib that wasn't detected). Check the numbering.");
            lumbarCheck(r, t12, notes);
            StringBuilder sb = new StringBuilder();               // not String.join: the phone app builds against Android 6 (API 23)
            for (String t : notes) sb.append(sb.length() > 0 ? " " : "").append(t);
            r.note = sb.toString();
            return;
        }
        // no ribs: a sacrum at the bottom makes the one above L5
        if (r.sacrumLevel >= 1) { fromSacrum(r); return; }
        for (int i = 0; i < n; i++) r.levels.get(i).name = "V" + (i + 1);
        r.anchor = ribsInView ? "No ribs or sacrum in the scan, so the vertebrae couldn't be numbered (shown as V1, V2… from the top)."
                : "The scan is cropped too close round the spine to show the ribs, and has no sacrum, so the vertebrae couldn't be numbered (shown as V1, V2… from the top).";
    }

    /**
     * Counts up from the sacrum alone. One landmark: a missed or split vertebra, or a sixth lumbar one, moves every name
     * above it, so the names carry a question mark (on VerSe, one scan had T1 to T4 a level off and L5 to T6 right).
     */
    static void fromSacrum(Result r) {
        r.uncertain = true;
        name(r, r.sacrumLevel - 1, ordinal("L5"));
        r.anchor = "Sacrum at the bottom of the scan: the vertebra above it is L5. No second landmark settles the exact level, so every name carries a question mark: count the vertebrae yourself.";
    }

    /**
     * Whether ribs on this level would be inside the scan: the rib search reaches 95 mm to each side of the canal and
     * from 25 mm in front of it to 35 mm behind. Scans cropped close round the spine (as many reformats are) cut the
     * ribs off, and a vertebra with its ribs outside the scan was taken for a rib-free one (a neck scan's T2 for L1).
     */
    static boolean ribsVisible(Vol3D v, Level lv) {
        double x0 = v.origin[0], x1 = v.origin[0] + (v.nx - 1) * v.sx, y0 = v.origin[1], y1 = v.origin[1] + (v.ny - 1) * v.sy;
        return lv.c[0] - 95 >= x0 && lv.c[0] + 95 <= x1 && lv.c[1] - 45 >= y0 && lv.c[1] + 45 <= y1;
    }

    /**
     * With the sacrum in the scan, the vertebra just above it is normally L5. When the numbering from the ribs or the
     * carina gives it another name, or there aren't 5 rib-free vertebrae between the last rib and the sacrum, the
     * lumbar count is in doubt (a sixth lumbar vertebra, a sacralized L5, 11 or 13 pairs of ribs, or a missed short
     * rib). Lumbar levels are where a wrong count matters most for surgery, so the note says so plainly.
     */
    static void lumbarCheck(Result r, int t12, List<String> notes) {
        int sl = r.sacrumLevel;
        if (sl < 1) return;
        String above = r.levels.get(sl - 1).name.replace("?", "");
        int free = t12 >= 0 ? sl - t12 - 1 : -1;
        if (!above.equals("L5") || (free >= 0 && free != 5))
            notes.add("The vertebra above the sacrum is labelled " + above + ", not L5" + (free >= 0 && free != 5 ? ", and " + free + " vertebrae without ribs lie between the last rib-bearing one and the sacrum instead of 5" : "")
                    + " (a transitional vertebra, 11 or 13 pairs of ribs, or a rib that wasn't detected). Counting up from the sacrum would name the lumbar levels differently: check the count before naming a lumbar level.");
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
        // just above the top level or below the bottom one: carry the level height on
        int[] top = segs.get(0), bot = segs.get(segs.size() - 1);
        if (k > top[1]) return -0.5 - (k - top[1]) / (double) Math.max(1, top[1] - top[0]);
        if (k < bot[0]) return segs.size() - 0.5 + (bot[0] - k) / (double) Math.max(1, bot[1] - bot[0]);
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
        int xr = (int) Math.round(35 / s), yA = (int) Math.round(90 / s), yB = (int) Math.round(10 / s), grow = Math.max(1, (int) Math.round(3 / s));
        double px2 = s * s;
        // the trachea runs above the top of the canal track (often just past it): carry the last position on
        cx = cx.clone(); by = by.clone();
        int first = -1, last = -1;
        for (int k = 0; k < v.nz; k++) if (!Double.isNaN(cx[k]) && !Double.isNaN(by[k])) { if (first < 0) first = k; last = k; }
        if (first < 0) return -1;
        for (int k = last + 1; k < v.nz; k++) { cx[k] = cx[last]; by[k] = by[last]; }
        for (int k = 0; k < first; k++) { cx[k] = cx[first]; by[k] = by[first]; }
        // Follow the trachea down from the top: a round air tube in front of the spine. Each slice keeps the air
        // pieces that overlap it (slightly widened); where two pieces of bronchus size overlap it for 4 mm, that is
        // the carina. Lung apices and the oesophagus lie beside it and never overlap it, so they don't count.
        int[] lab = new int[sxy], stack = new int[sxy];
        boolean[] tr = null;
        int splitRun = 0, splitTop = -1, singles = 0, tcx = 0, tcy = 0;
        int need = Math.max(2, (int) Math.round(4 / s));
        for (int k = v.nz - 1; k >= 0; k--) {
            int ic = (int) Math.round(cx[k]), jb = (int) Math.round(by[k]);
            java.util.Arrays.fill(lab, 0);
            int j0 = Math.max(0, jb - yA), j1 = Math.min(ny - 1, jb - yB), i0 = Math.max(0, ic - xr), i1 = Math.min(nx - 1, ic + xr);
            for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) if (v.hu[k * sxy + j * nx + i] < -850) lab[j * nx + i] = -1;
            List<int[]> comps = new ArrayList<>();   // {label, area px, overlaps trachea, w, h}
            int id = 0;
            for (int y0 = 0; y0 < sxy; y0++) {
                if (lab[y0] != -1) continue;
                id++;
                int cnt = 0, sp = 1, ov = 0, mnI = nx, mxI = 0, mnJ = ny, mxJ = 0;
                long sI = 0, sJ = 0;
                stack[0] = y0; lab[y0] = id;
                while (sp > 0) {
                    int yy = stack[--sp], yi = yy % nx, yj = yy / nx;
                    cnt++; sI += yi; sJ += yj;
                    if (tr != null && tr[yy]) ov++;
                    mnI = Math.min(mnI, yi); mxI = Math.max(mxI, yi); mnJ = Math.min(mnJ, yj); mxJ = Math.max(mxJ, yj);
                    int[] nb = {yy - 1, yy + 1, yy - nx, yy + nx};
                    for (int z : nb) if (z >= 0 && z < sxy && lab[z] == -1 && Math.abs(z % nx - yi) <= 1) { lab[z] = id; stack[sp++] = z; }
                }
                boolean cut = mnI == i0 || mxI == i1 || mnJ == j0 || mxJ == j1;   // runs out of the search window: lung, not a bronchus
                comps.add(new int[]{id, cnt, ov, mxI - mnI + 1, mxJ - mnJ + 1, (int) (sI / cnt), (int) (sJ / cnt), cut ? 1 : 0});
            }
            if (k >= v.nz - 1 - Math.max(1, (int) Math.round(3 / s)) && splitAtTop(comps, ic, px2, s)) {
                // the scan starts below the carina: both main bronchi are already there, one each side
                if (!lungsBeside(v, k, ic)) return -1;
                r.carinaAbove = true;
                if (DEBUG) System.out.println("carina just above the scan");
                return v.nz - 1;
            }
            if (tr == null) {
                // a trachea to start from: one round tube of 80-600 mm2 on the midline
                int[] t = null;
                for (int[] c : comps) {
                    double area = c[1] * px2, asp = Math.max(c[3], c[4]) / (double) Math.min(c[3], c[4]);
                    if (Math.abs(c[5] - ic) * s > 15) continue;
                    if (area >= 80 && area <= 600 && asp < 2.2) { if (t != null) { t = null; break; } t = c; }
                }
                if (t != null) { tr = mask(lab, t[0], grow, nx, ny); singles = 1; tcx = t[5]; tcy = t[6]; }
                continue;
            }
            // pieces over the trachea: bronchus-sized and close to its centre (a lung apex touching it is neither)
            List<int[]> on = new ArrayList<>();
            int[] main = null;
            for (int[] c : comps) {
                if (c[2] == 0 || c[1] * px2 < 12) continue;
                if (main == null || c[2] > main[2]) main = c;
                if (c[1] * px2 <= 450 && Math.hypot(c[5] - tcx, c[6] - tcy) * s <= 22) on.add(c);
            }
            if (main == null) { tr = null; splitRun = 0; continue; }       // lost it: look for it again
            boolean split = false;
            if (on.size() >= 2 && singles * s >= 4) {
                // two of them on either side of the trachea's centre line
                int[] a1 = on.get(0), a2 = on.get(1);
                split = (a1[5] - tcx) * (a2[5] - tcx) < 0 || Math.abs(a1[5] - a2[5]) * s >= 8;
            }
            if (split) {
                if (splitRun++ == 0) splitTop = k;
                if (splitRun >= need) {
                    boolean lungs = lungsBeside(v, splitTop, ic);
                    if (DEBUG) System.out.println("carina at z=" + Math.round(v.origin[2] + splitTop * s) + (lungs ? "" : " (no lungs beside it: not used)"));
                    return lungs ? splitTop : -1;
                }
                boolean[] nt = new boolean[sxy];
                for (int[] c : on) { boolean[] m = mask(lab, c[0], grow, nx, ny); for (int q = 0; q < sxy; q++) if (m[q]) nt[q] = true; }
                tr = nt;
            } else {
                splitRun = 0;
                if (main[1] * px2 > 700) { tr = null; continue; }           // merged with lung: start again lower down
                singles++;
                tr = mask(lab, main[0], grow, nx, ny);
                tcx = main[5]; tcy = main[6];
            }
        }
        return -1;
    }

    /**
     * Lungs on both sides at slice k: at least 1500 mm2 of air 40 to 170 mm either side of the midline. At the carina
     * each lung is far larger; in the neck and below the diaphragm there is none or only a sliver of lung base.
     */
    static boolean lungsBeside(Vol3D v, int k, int ic) {
        double s = v.sx, px2 = v.sx * v.sy;
        int nx = v.nx, ny = v.ny, sxy = nx * ny, a = (int) Math.round(40 / s), b = (int) Math.round(170 / s);
        // air counts only inside the body: tissue on both sides of it along its row and along its column
        int[] rLo = new int[ny], rHi = new int[ny], cLo = new int[nx], cHi = new int[nx];
        java.util.Arrays.fill(rLo, nx); java.util.Arrays.fill(rHi, -1); java.util.Arrays.fill(cLo, ny); java.util.Arrays.fill(cHi, -1);
        for (int j = 0; j < ny; j++)
            for (int i = 0; i < nx; i++)
                if (v.hu[k * sxy + j * nx + i] > -500) { rLo[j] = Math.min(rLo[j], i); rHi[j] = i; cLo[i] = Math.min(cLo[i], j); cHi[i] = Math.max(cHi[i], j); }
        long left = 0, right = 0;
        for (int j = 0; j < ny; j++)
            for (int i = Math.max(0, ic - b); i <= Math.min(nx - 1, ic + b); i++) {
                int d = i - ic;
                if (Math.abs(d) < a || v.hu[k * sxy + j * nx + i] >= -850) continue;
                if (i <= rLo[j] || i >= rHi[j] || j <= cLo[i] || j >= cHi[i]) continue;
                if (d > 0) left++; else right++;
            }
        return left * px2 >= 1500 && right * px2 >= 1500;
    }

    /**
     * Two bronchus-sized air tubes, one each side of the midline (5–35 mm out), and nothing tracheal between them.
     * A tube lies wholly inside the search window and is roundish (an oblique bronchus is at most about 3 times as
     * long as it is wide): lung reaching into the window from the side is cut by its edge, and in the lower chest
     * those cut pieces once passed for the two main bronchi, so a scan starting at T9 was numbered from a carina.
     */
    static boolean splitAtTop(List<int[]> comps, int ic, double px2, double s) {
        boolean left = false, right = false;
        for (int[] c : comps) {
            double area = c[1] * px2, dx = (c[5] - ic) * s;
            if (area < 30 || area > 400 || c[7] != 0) continue;
            if (Math.max(c[3], c[4]) > 3.0 * Math.min(c[3], c[4])) continue;
            if (Math.abs(dx) < 5) return false;
            if (Math.abs(dx) > 35) continue;
            if (dx > 0) left = true; else right = true;
        }
        return left && right;
    }

    /** The pixels of one labelled piece, widened by g pixels. */
    static boolean[] mask(int[] lab, int id, int g, int nx, int ny) {
        boolean[] m = new boolean[nx * ny];
        for (int q = 0; q < lab.length; q++) {
            if (lab[q] != id) continue;
            int qi = q % nx, qj = q / nx;
            for (int dj = -g; dj <= g; dj++) for (int di = -g; di <= g; di++) {
                int i = qi + di, j = qj + dj;
                if (i >= 0 && j >= 0 && i < nx && j < ny) m[j * nx + i] = true;
            }
        }
        return m;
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

    /**
     * Discs from both signals in one chain (see detect): returns the disc slices from the feet up, or null; eOut[0]
     * gets the expected level height in mm.
     */
    static List<Integer> discChain(Vol3D v, double[] sm, double[] depth, List<Integer> lat, int k0, int k1, double s, double[] eOut) {
        // Discs from both signals in one chain. Candidates: dips of the body profile (sampled across the spine's
        // own axis, so tilted endplates still give sharp dips), and, from the side, the point a third of the way up
        // between two transverse-process peaks (each peak lies just below the disc above its vertebra). One
        // dynamic-programming pass picks the chain that best balances strong candidates against an even spacing; a
        // gap of about two levels is allowed (a disc that showed in neither signal) and filled in afterwards, so a
        // missed disc no longer merges two vertebrae into one tall level.
        List<double[]> cs = new ArrayList<>();   // {slice, score}
        int dipWin = (int) Math.round(6 / s);
        for (int k = k0 + 1; k < k1; k++) {
            if (!(sm[k] <= sm[k - 1] && sm[k] <= sm[k + 1])) continue;
            double lmax = -1e9, rmax = -1e9;
            for (int t = 1; t <= dipWin * 2; t++) { if (k - t >= k0) lmax = Math.max(lmax, sm[k - t]); if (k + t <= k1) rmax = Math.max(rmax, sm[k + t]); }
            double prom = Math.min(lmax, rmax) - sm[k];
            if (prom < 0.05) continue;
            cs.add(new double[]{k, Math.min(1.2, prom * 4)});
        }
        for (int i = 1; i < lat.size(); i++) {
            int lo = lat.get(i - 1), hi = lat.get(i);
            cs.add(new double[]{lo + 0.35 * (hi - lo), 0.6});
        }
        Collections.sort(cs, new java.util.Comparator<double[]>() { public int compare(double[] x, double[] y) { return Double.compare(x[0], y[0]); } });
        List<double[]> merged = new ArrayList<>();          // candidates within 5 mm are one
        for (double[] c : cs) {
            double[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && (c[0] - last[0]) * s < 5) {
                // keep the dip position (it is measured), add up the evidence
                if (c[1] > last[1]) last[0] = c[0];
                last[1] = Math.min(2, last[1] + c[1]);
            } else merged.add(c.clone());
        }
        // expected level height: the spacing of the side peaks when there are enough, else from the body's depth
        double e;
        {
            List<Double> gaps = new ArrayList<>();
            for (int i = 1; i < lat.size(); i++) gaps.add((lat.get(i) - lat.get(i - 1)) * s);
            if (gaps.size() >= 3) { Collections.sort(gaps); e = gaps.get(gaps.size() / 2); }
            else { List<Double> ds = new ArrayList<>(); for (int k = k0; k <= k1; k++) if (!Double.isNaN(depth[k])) ds.add(depth[k]); Collections.sort(ds); e = ds.isEmpty() ? 25 : Math.max(16, ds.get(ds.size() / 2) * HEIGHT_FACTOR); }
            e = Math.max(14, Math.min(40, e));
        }
        // the level height grows down the column with the body's depth (lumbar vertebrae are taller)
        double dMed;
        { List<Double> ds = new ArrayList<>(); for (int k = k0; k <= k1; k++) if (!Double.isNaN(depth[k])) ds.add(depth[k]); Collections.sort(ds); dMed = ds.isEmpty() ? 30 : ds.get(ds.size() / 2); }
        int nm = merged.size();
        List<Integer> chain = new ArrayList<>();
        if (nm >= 2) {
            double[] bestS = new double[nm];
            int[] from = new int[nm];
            for (int bI = 0; bI < nm; bI++) {
                bestS[bI] = merged.get(bI)[1];
                from[bI] = -1;
                for (int aI = 0; aI < bI; aI++) {
                    double g = (merged.get(bI)[0] - merged.get(aI)[0]) * s;
                    int mid = (int) Math.round((merged.get(aI)[0] + merged.get(bI)[0]) / 2);
                    double dl0 = Double.isNaN(depth[mid]) ? dMed : depth[mid];
                    double el = e * Math.max(0.8, Math.min(1.35, dl0 / dMed));
                    if (g < 0.6 * el || g > 2.7 * el) continue;
                    int levels = Math.max(1, (int) Math.round(g / el));
                    double dev = (g / levels - el) / el, cost = 6 * dev * dev + (levels - 1) * 0.7 + 0.35;
                    double v2 = bestS[aI] + merged.get(bI)[1] - cost;
                    if (v2 > bestS[bI]) { bestS[bI] = v2; from[bI] = aI; }
                }
            }
            int endI = 0;
            for (int bI = 1; bI < nm; bI++) if (bestS[bI] > bestS[endI]) endI = bI;
            for (int bI = endI; bI >= 0; bI = from[bI]) chain.add(0, (int) Math.round(merged.get(bI)[0]));
        }
        if (chain.size() < 2) return null;
        // fill a gap of two (or more) levels with evenly spaced discs
        List<Integer> dl = new ArrayList<>();
        for (int i = 0; i < chain.size(); i++) {
            if (i > 0) {
                int a0 = chain.get(i - 1), b0 = chain.get(i);
                int mid = (a0 + b0) / 2;
                double el = e * Math.max(0.8, Math.min(1.35, (Double.isNaN(depth[mid]) ? dMed : depth[mid]) / dMed));
                int levels = Math.max(1, (int) Math.round((b0 - a0) * s / el));
                for (int q = 1; q < levels; q++) dl.add(a0 + (b0 - a0) * q / levels);
            }
            dl.add(chain.get(i));
        }
        if (DEBUG) { StringBuilder dd = new StringBuilder("disc chain (e=" + Math.round(e) + " mm):"); for (int k : dl) dd.append(' ').append(Math.round(v.origin[2] + k * s)); System.out.println(dd); }
        eOut[0] = e;
        return dl;
    }

    /**
     * Side levels (segs, from the head down) refined with the disc chain dl (from the feet up): a level more than
     * 1.45 times the usual height is split at a chain disc in its middle half, and chain levels beyond the first
     * or last side level are added (the side peaks stop where the ribs and transverse processes leave the scan or
     * blur away, the discs may go on).
     */
    static void mergeChain(List<int[]> segs, List<Integer> dl, double[] sm, double s) {
        if (segs.isEmpty()) return;
        List<Integer> hs = new ArrayList<>();
        for (int[] g : segs) hs.add(g[1] - g[0]);
        Collections.sort(hs);
        double med = hs.get(hs.size() / 2);
        for (int i = 0; i < segs.size(); i++) {
            int[] g = segs.get(i);
            int h = g[1] - g[0];
            if (h < 1.45 * med) continue;
            int best = -1;
            for (int d : dl) if (d > g[0] + h / 4 && d < g[1] - h / 4 && (best < 0 || Math.abs(d - (g[0] + g[1]) / 2) < Math.abs(best - (g[0] + g[1]) / 2))) best = d;
            if (best < 0) continue;
            segs.set(i, new int[]{best, g[1]});
            segs.add(i + 1, new int[]{g[0], best});
            i++;
        }
        // below the lowest side level
        int bottom = segs.get(segs.size() - 1)[0];
        for (int i = dl.size() - 1; i > 0; i--) {
            int hi = dl.get(i), lo = dl.get(i - 1);
            if (hi > bottom + 0.5 * med) continue;
            if (Math.abs(hi - bottom) > 0.5 * med) break;
            if (hi - lo < 0.6 * med || hi - lo > 1.6 * med) break;
            segs.get(segs.size() - 1)[0] = Math.max(segs.get(segs.size() - 1)[0], hi);
            segs.add(new int[]{lo, hi});
            bottom = lo;
        }
        // above the highest side level
        int top = segs.get(0)[1];
        for (int i = 0; i + 1 < dl.size(); i++) {
            int lo = dl.get(i), hi = dl.get(i + 1);
            if (lo < top - 0.5 * med) continue;
            if (Math.abs(lo - top) > 0.5 * med) break;
            if (hi - lo < 0.6 * med || hi - lo > 1.6 * med) break;
            segs.get(0)[1] = Math.min(segs.get(0)[1], lo);
            segs.add(0, new int[]{lo, hi});
            top = hi;
        }
    }

    /**
     * A level much taller than its neighbours is two vertebrae whose separating disc was missed (a small field of
     * view, a vacuum disc, a disc tilted by the spine's curve): it is split at the deepest dip of the body profile in
     * its middle, or in half when it is twice the usual height without a clear dip.
     */
    static void splitTall(List<int[]> segs, double[] sm, double s) {
        for (int pass = 0; pass < 4; pass++) {
            if (segs.size() < 2) return;
            List<Integer> hs = new ArrayList<>();
            for (int[] g : segs) hs.add(g[1] - g[0]);
            Collections.sort(hs);
            double med = hs.get(hs.size() / 2);
            boolean changed = false;
            for (int i = 0; i < segs.size(); i++) {
                int[] g = segs.get(i);
                int h = g[1] - g[0];
                if (h < 1.6 * med || h * s < 30) continue;
                int lo = g[0] + (int) Math.round(0.25 * h), hi = g[1] - (int) Math.round(0.25 * h), cut = -1;
                double best = 1e9;
                for (int k = lo; k <= hi; k++) if (sm[k] < best && sm[k] <= sm[k - 1] && sm[k] <= sm[k + 1]) { best = sm[k]; cut = k; }
                double edge = Math.min(maxIn(sm, g[0], (g[0] + g[1]) / 2), maxIn(sm, (g[0] + g[1]) / 2, g[1]));
                if (cut < 0 || edge - best < 0.04) {
                    if (h < 1.85 * med) continue;
                    cut = (g[0] + g[1]) / 2;
                }
                segs.set(i, new int[]{cut, g[1]});
                segs.add(i + 1, new int[]{g[0], cut});
                changed = true;
                i++;
            }
            if (!changed) return;
        }
    }

    static double maxIn(double[] a, int lo, int hi) { double m = -1e9; for (int k = Math.max(0, lo); k <= Math.min(a.length - 1, hi); k++) m = Math.max(m, a[k]); return m; }

    /**
     * Width (mm) of the bone at a level's middle, along rows through the body centre: the run of bone that the body
     * belongs to, gaps of up to 2 mm bridged. The sacrum's alae carry on from its body; beside L5 the iliac wings are
     * separate bones (across the sacroiliac joints and soft tissue), so they don't make L5 look as wide as a sacrum.
     */
    static double width(Vol3D v, Level lv) {
        int i0 = (int) Math.round((lv.c[0] - v.origin[0]) / v.sx), j0 = (int) Math.round((lv.c[1] - v.origin[1]) / v.sy), k = (int) Math.round((lv.c[2] - v.origin[2]) / v.sz);
        if (k < 0 || k >= v.nz || j0 < 0 || j0 >= v.ny || i0 < 0 || i0 >= v.nx) return 0;
        int gap = Math.max(1, (int) Math.round(2 / v.sx));
        double best = 0;
        for (int dj = -3; dj <= 3; dj++) {
            int j = j0 + dj;
            if (j < 0 || j >= v.ny) continue;
            int lo = -1, hi = -1;
            for (int dir = -1; dir <= 1; dir += 2) {
                int last = -1, miss = 0;
                for (int t = 0; t < v.nx; t++) {
                    int i = i0 + dir * t;
                    if (i < 0 || i >= v.nx) break;
                    if (bone(v.labels[v.idx(i, j, k)])) { last = i; miss = 0; }
                    else if (last >= 0 && ++miss > gap) break;
                    else if (last < 0 && t * v.sx > 25) break;   // the row must meet bone within the body (marrow can be below bone level)
                }
                if (dir < 0) lo = last; else hi = last;
            }
            if (lo >= 0 && hi >= 0) best = Math.max(best, (hi - lo + 1) * v.sx);
        }
        return best;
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
        Volume full = Volume.shared(se, new Library.Progress() { public void update(int d, int t, String m) { if (p != null) p.update("Reading the series", t > 0 ? d * 30 / t : 0); } });
        Vol3D v = Vol3D.from(full, 2);
        full = null;
        Result r = label(v, p);
        synchronized (CACHE) { CACHE.put(se.uid, r); }
        return r;
    }

    /**
     * Bone separation, then the labels, on a volume made for them (30–100% of the progress bar). Without contrast,
     * bone cores need 500 HU and marrow 300 HU. On thick slices across the spine, or soft bone, the cortex averages out
     * below that and the marrow too, so almost nothing is bone and the canal isn't found: on public CT scans with
     * expert labels, 11 of 35 spine scans failed this way. Then the bone is found again with lower thresholds (no
     * contrast means nothing else in the body is that dense except calcification and oral contrast).
     */
    static Result label(Vol3D v, final Progress p) throws Exception {
        Seg.Params prm = Seg.estimate(v, false);                  // without the head-vessel rules: see Params.headVessels
        Seg.segment(v, prm, new Seg.Progress() { public void update(String m, int pct) { if (p != null) p.update("Finding bone", 30 + pct * 30 / 100); } });
        Progress q = new Progress() { public void update(String m, int pct) { if (p != null) p.update(m, 60 + pct * 40 / 100); } };
        try {
            return detect(v, q);
        } catch (Exception e) {
            if (!prm.ct || prm.contrast) throw e;
            prm.vessel = 180; prm.boneSeed = 300; prm.calcium = 400;
            Seg.segment(v, prm, null);
            Result r;
            try { r = detect(v, q); } catch (Exception e2) { throw e; }
            // At these thresholds transverse processes and the pelvis pass for ribs (on VerSe, ribs found this way
            // put one scan 17 levels off), so only the sacrum numbers the vertebrae; otherwise they are shown unnamed.
            r.uncertain = false; r.note = ""; r.ribs.clear();
            for (Level l : r.levels) l.ribs = false;
            if (r.sacrumLevel >= 1) {
                fromSacrum(r);
            } else {
                for (int i = 0; i < r.levels.size(); i++) r.levels.get(i).name = "V" + (i + 1);
                r.anchor = "No sacrum in the scan, so the vertebrae couldn't be numbered (shown as V1, V2… from the top).";
            }
            r.anchor += " Bone in this scan is fainter than usual (thick slices or soft bone), so it was found with lower CT thresholds and the ribs weren't used.";
            return r;
        }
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
