/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.List;

/**
 * Rule-based tissue separation for 3D rendering, plus the manual edits users make afterwards.
 * CT: thresholds are estimated from each study's histogram. Bone is cortical bone plus what it encloses in the axial
 * cross-section (marrow), so vessels pressed against bone stay vessels; small isolated dense spots are calcium; remaining
 * contrast-dense tissue is vessel.
 * Other modalities use intensity bands. It separates tissue types, not individual organs.
 */
final class Seg {
    static final int BG = 0, SKIN = 1, ORGAN = 2, VESSEL = 3, BONE = 4, LUNG = 5, CALCIUM = 6, SELECT = 7;
    static final int REMOVED = 0x80;
    // Temporary codes used only while segmenting
    static final byte OUT = 100, DENSE = 101, CORE = 102;
    /** Layers (through dense tissue) around bone that go to bone unless a vessel reaches them first. */
    static int BAND = 3;

    static final class Params {
        double air = -400, fat = -40, vessel = 200, boneSeed = 650, calcium = 800;
        double softPeak = Double.NaN, bloodPeak = Double.NaN;
        boolean contrast, ct = true;
        String summary = "";
        /** MR working masks from estimate(), reused by segment() while they fit the volume (not saved). */
        byte[] mrObjects, mrBrain;
        boolean mrThin;
        /**
         * The rules for small contrast-filled vessels and the cranium (1.22.1, for head and neck CT angiograms). The
         * spine labels switch them off: they are tuned to colour vessels, and on VerSe scans of the trunk they changed
         * which bone was found, and with it the vertebrae and ribs. Not saved.
         */
        boolean headVessels = true;
    }

    interface Progress { void update(String msg, int pct); }

    // ---------------- threshold estimation ----------------
    static Params estimate(Vol3D v) { return estimate(v, true); }

    static Params estimate(Vol3D v, boolean headVessels) {
        Params p = new Params();
        p.headVessels = headVessels;
        p.ct = v.ct;
        int n = v.n(), stride = Math.max(1, n / 2_000_000);
        if (!v.ct) {
            // Intensity bands for MR and other modalities: background by Otsu, bright structures at the 97th percentile.
            int lo = v.huMin, hi = v.huMax, bins = 512;
            long[] h = new long[bins];
            for (int i = 0; i < n; i += stride) h[Math.min(bins - 1, Math.max(0, (int) ((v.hu[i] - lo) * (long) bins / Math.max(1, hi - lo + 1))))]++;
            int otsu = otsu(h);
            double tOtsu = lo + (otsu + 0.5) * (hi - lo) / bins;
            long above = 0; for (int b = otsu; b < bins; b++) above += h[b];
            long acc = 0; int p97 = bins - 1;
            for (int b = bins - 1; b >= otsu; b--) { acc += h[b]; if (acc >= above * 0.03) { p97 = b; break; } }
            p.air = tOtsu;
            p.fat = tOtsu;
            p.vessel = lo + (p97 + 0.5) * (hi - lo) / bins;
            p.boneSeed = Double.MAX_VALUE;
            p.calcium = Double.MAX_VALUE;
            p.summary = String.format("Intensity bands: tissue above %.0f, bright structures above %.0f", p.air, p.vessel);
            mrEstimate(v, p);
            return p;
        }
        // CT histogram of body tissue, 5 HU bins from -200 to 1300
        int base = -200, bins = 300;
        long[] h = new long[bins];
        long total = 0;
        for (int i = 0; i < n; i += stride) {
            int x = v.hu[i];
            if (x < base || x >= base + bins * 5) continue;
            h[(x - base) / 5]++; total++;
        }
        long[] s = smooth(h);
        int soft = argmax(s, bin(-20), bin(100)), blood = argmax(s, bin(150), bin(650));
        int valley = argmin(s, soft, blood);
        p.softPeak = base + soft * 5 + 2.5;
        p.bloodPeak = base + blood * 5 + 2.5;
        p.contrast = s[blood] > 1.6 * Math.max(1, s[valley]) && s[blood] > total * 0.0015 && blood > soft;
        // In real scans the blood-pool peak is broad and low, and spongy bone fills the dip before it. Contrast-filled
        // blood is uniform and bone is speckled, so look again counting only voxels whose 3 x 3 x 3 neighbourhood
        // varies by less than 35 HU (SD): there the blood pool stands well clear of the dip.
        long[] hu2 = uniformHistogram(v, base, bins);
        long[] s2 = smooth(hu2);
        long tot2 = 0; for (long c : hu2) tot2 += c;
        int soft2 = argmax(s2, bin(-20), bin(100)), blood2 = argmax(s2, bin(150), bin(650));
        int valley2 = argmin(s2, soft2, blood2);
        boolean contrast2 = tot2 > 0 && blood2 > soft2 + bin(60) - bin(0) && s2[blood2] > 2.5 * Math.max(1, s2[valley2]) && s2[blood2] > tot2 * 0.0004;
        if (contrast2 && !p.contrast) { p.contrast = true; p.bloodPeak = base + blood2 * 5 + 2.5; p.softPeak = base + soft2 * 5 + 2.5; }
        else if (contrast2) { p.bloodPeak = base + blood2 * 5 + 2.5; }
        if (headVessels && !p.contrast && tot2 > 0) {
            // Head, neck, and limb scans: the contrast-filled vessels (venous sinuses, carotids, an arterial CTA of the
            // circle of Willis) are too small a share of the scan to make a histogram peak. Look for them directly.
            double sp = base + soft2 * 5 + 2.5, bp = probeVessels(v, sp);
            if (!Double.isNaN(bp)) { p.contrast = true; p.softPeak = sp; p.bloodPeak = bp; }
        }
        if (p.contrast) {
            // Between the peaks (not at the valley, which partial-volume blur fills in): 45% of the way to the blood pool.
            p.vessel = clamp(p.softPeak + 0.45 * (p.bloodPeak - p.softPeak), 130, 300);
            p.boneSeed = Math.max(650, p.bloodPeak + 250);
            p.calcium = Math.max(p.boneSeed, p.bloodPeak + 350);
            p.summary = String.format("Contrast detected: blood pool about %.0f HU, soft tissue about %.0f HU. Vessels from %.0f HU, bone cores from %.0f HU.", p.bloodPeak, p.softPeak, p.vessel, p.boneSeed);
        } else {
            p.vessel = 300;
            p.boneSeed = 500;
            p.calcium = 600;
            p.summary = "No contrast enhancement detected: vessels cannot be told apart from soft tissue, so dense structures are treated as bone and the vessel class stays empty. Adjust the thresholds if this is a contrast study.";
        }
        return p;
    }

    /**
     * Finds contrast-filled vessels that are too small to show in the histogram: uniform regions between 150 and 650 HU,
     * at least 30 mm3, longer than they are wide (a vessel or venous sinus, not a calcified lump), and wrapped in soft
     * tissue rather than in a brighter rim (marrow inside cortex). Returns their mean density, the blood-pool level, or
     * NaN when there is less than 0.8 mL of them (a scan without contrast).
     */
    static double probeVessels(Vol3D v, double soft) {
        final short[] H = v.hu;
        final int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        double voxMm3 = v.sx * v.sy * v.sz;
        int floor = 130, ceil = 650;
        byte[] mark = new byte[n];
        for (int k = 1; k < nz - 1; k++) for (int j = 1; j < ny - 1; j++) for (int i = 1; i < nx - 1; i++) {
            int x = (k * ny + j) * nx + i, c = H[x];
            if (c < 150 || c >= ceil) continue;
            double sum = 0, sum2 = 0;
            boolean ok = true;
            for (int dk = -1; dk <= 1 && ok; dk++) for (int dj = -1; dj <= 1 && ok; dj++) {
                int row = x + dk * sxy + dj * nx;
                for (int di = -1; di <= 1; di++) {
                    int q = H[row + di];
                    if (q < floor || q >= ceil) { ok = false; break; }
                    sum += q; sum2 += (double) q * q;
                }
            }
            if (!ok) continue;
            double m = sum / 27;
            if (sum2 / 27 - m * m < 45 * 45) mark[x] = 1;
        }
        IntQueue q = new IntQueue(1 << 12);
        IntList comp = new IntList(1 << 12);
        double keptMl = 0, keptSum = 0;
        long keptN = 0;
        for (int s0 = 0; s0 < n; s0++) {
            if (mark[s0] != 1) continue;
            comp.clear();
            mark[s0] = 2; q.add(s0);
            int[] mn = {nx, ny, nz}, mx = {-1, -1, -1};
            double hs = 0;
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                comp.add(x); hs += H[x];
                mn[0] = Math.min(mn[0], i); mx[0] = Math.max(mx[0], i); mn[1] = Math.min(mn[1], j); mx[1] = Math.max(mx[1], j); mn[2] = Math.min(mn[2], k); mx[2] = Math.max(mx[2], k);
                if (i > 0 && mark[x - 1] == 1) { mark[x - 1] = 2; q.add(x - 1); }
                if (i < nx - 1 && mark[x + 1] == 1) { mark[x + 1] = 2; q.add(x + 1); }
                if (j > 0 && mark[x - nx] == 1) { mark[x - nx] = 2; q.add(x - nx); }
                if (j < ny - 1 && mark[x + nx] == 1) { mark[x + nx] = 2; q.add(x + nx); }
                if (k > 0 && mark[x - sxy] == 1) { mark[x - sxy] = 2; q.add(x - sxy); }
                if (k < nz - 1 && mark[x + sxy] == 1) { mark[x + sxy] = 2; q.add(x + sxy); }
            }
            if (comp.size * voxMm3 < 30) continue;
            double ex = (mx[0] - mn[0] + 1) * v.sx, ey = (mx[1] - mn[1] + 1) * v.sy, ez = (mx[2] - mn[2] + 1) * v.sz;
            double big = Math.max(ex, Math.max(ey, ez)), small = Math.min(ex, Math.min(ey, ez));
            if (big < 20 || big < 2.5 * small) continue;                       // compact: a calcified mass, not a vessel
            double mean = hs / comp.size;
            double[] sur = rays(v, mark, comp, soft + 0.45 * (mean - soft), Math.max(650, mean + 250), mean, 8);
            if (DEBUG) System.out.println(String.format("    probe region %.2f mL, %.0fx%.0fx%.0f mm, %.0f HU: soft %.0f%%, rim %.0f%%", comp.size * voxMm3 / 1000, ex, ey, ez, mean, sur[0] * 100, sur[1] * 100));
            if (sur[0] < SEED_SOFT || sur[1] > SEED_RIM) continue;
            keptMl += comp.size * voxMm3 / 1000; keptSum += hs; keptN += comp.size;
        }
        if (DEBUG) System.out.println(String.format("    probe: %.2f mL of vessel-like regions", keptMl));
        return keptMl >= 0.8 ? keptSum / keptN : Double.NaN;
    }

    /** {soft share, rim share} as in surround(), judged by density alone (no labels yet): bone is at or above boneHu. */
    static double[] rays(Vol3D v, byte[] mark, IntList comp, double softHu, double boneHu, double mean, int maxSteps) {
        int nx = v.nx, ny = v.ny, nz = v.nz;
        long soft = 0, bone = 0, rim = 0, rays = 0;
        int stepC = Math.max(1, comp.size / 40000);
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int c = 0; c < comp.size; c += stepC) {
            int x = comp.a[c], i = x % nx, j = (x / nx) % ny, k = x / (nx * ny);
            for (int[] e : dirs) {
                int ii = i + e[0], jj = j + e[1], kk = k + e[2];
                if (ii < 0 || jj < 0 || kk < 0 || ii >= nx || jj >= ny || kk >= nz) continue;
                if (mark[(kk * ny + jj) * nx + ii] != 0) continue;
                int peak = Integer.MIN_VALUE;
                for (int st = 0; st < maxSteps; st++) {
                    if (ii < 0 || jj < 0 || kk < 0 || ii >= nx || jj >= ny || kk >= nz) break;
                    int h = v.hu[(kk * ny + jj) * nx + ii];
                    if (h >= boneHu) { bone++; break; }
                    if (h < softHu) { soft++; rays++; if (peak >= mean + 120) rim++; break; }
                    peak = Math.max(peak, h);
                    ii += e[0]; jj += e[1]; kk += e[2];
                }
            }
        }
        return new double[]{soft + bone == 0 ? 1 : soft / (double) (soft + bone), rays == 0 ? 0 : rim / (double) rays};
    }

    /** Histogram (5 HU bins from base) of voxels in uniform tissue: neighbourhood SD under 35 HU. Sampled. */
    static long[] uniformHistogram(Vol3D v, int base, int bins) {
        long[] h = new long[bins];
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny;
        short[] H = v.hu;
        int step = Math.max(1, (int) Math.round(Math.cbrt(v.n() / 1_500_000.0)));
        for (int k = 1; k < nz - 1; k += step) for (int j = 1; j < ny - 1; j += step) for (int i = 1; i < nx - 1; i += step) {
            int x = (k * ny + j) * nx + i, c = H[x];
            if (c < base || c >= base + bins * 5) continue;
            double sum = 0, sum2 = 0;
            for (int dk = -1; dk <= 1; dk++) for (int dj = -1; dj <= 1; dj++) {
                int row = x + dk * sxy + dj * nx;
                for (int di = -1; di <= 1; di++) { int q = H[row + di]; sum += q; sum2 += (double) q * q; }
            }
            double m = sum / 27, var = sum2 / 27 - m * m;
            if (var < 35 * 35) h[(c - base) / 5]++;
        }
        return h;
    }

    static int bin(int hu) { return (hu + 200) / 5; }
    static double clamp(double v, double a, double b) { return Math.max(a, Math.min(b, v)); }
    static long[] smooth(long[] h) {
        long[] s = new long[h.length];
        for (int i = 0; i < h.length; i++) { long a = 0; int c = 0; for (int k = -3; k <= 3; k++) if (i + k >= 0 && i + k < h.length) { a += h[i + k]; c++; } s[i] = a / c; }
        return s;
    }
    static int argmax(long[] s, int a, int b) { int m = a; for (int i = a; i <= b && i < s.length; i++) if (s[i] > s[m]) m = i; return m; }
    static int argmin(long[] s, int a, int b) { int m = a; for (int i = a; i <= b && i < s.length; i++) if (s[i] < s[m]) m = i; return m; }

    static int otsu(long[] h) {
        long total = 0; double sum = 0;
        for (int i = 0; i < h.length; i++) { total += h[i]; sum += i * (double) h[i]; }
        double sumB = 0, best = -1; long wB = 0; int t = 0;
        for (int i = 0; i < h.length; i++) {
            wB += h[i]; if (wB == 0) continue;
            long wF = total - wB; if (wF == 0) break;
            sumB += i * (double) h[i];
            double mB = sumB / wB, mF = (sum - sumB) / wF, between = (double) wB * wF * (mB - mF) * (mB - mF);
            if (between > best) { best = between; t = i; }
        }
        return t;
    }

    // ---------------- automatic separation ----------------
    static void segment(Vol3D v, Params p, Progress prog) {
        final byte[] L = v.labels;
        final short[] H = v.hu;
        final int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        java.util.Arrays.fill(L, (byte) 0);
        if (prog != null) prog.update("Finding the body outline", 5);
        if (!p.ct && mrSegment(v, p)) {
            if (prog != null) prog.update("Finding vessels", 80);
            dropSpecks(v, p, new IntQueue(1 << 16), new IntList(1 << 12));
            if (prog != null) prog.update("Done", 100);
            return;
        }
        // 1. Air outside the body: flood from the volume's faces through voxels below the air threshold.
        IntQueue q = new IntQueue(1 << 16);
        // CT: only true air (below -950 HU) or scanner padding counts as outside. Lung tissue (about -850 HU) stops the
        // flood, so lungs survive where a small field of view cuts through them.
        final double outside = p.ct ? -950 : p.air;
        for (int x = 0; x < n; x++) if (p.ct && H[x] <= -1100) L[x] = OUT;
        for (int x = 0; x < n; x++) if (L[x] == OUT) q.add(x);
        for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
            // Side faces only: lungs and airways often reach the top or bottom of a chest scan.
            if (i != 0 && j != 0 && i != nx - 1 && j != ny - 1) continue;
            int x = (k * ny + j) * nx + i;
            if (H[x] < outside && L[x] == 0) { L[x] = OUT; q.add(x); }
        }
        while (!q.isEmpty()) {
            int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
            if (i > 0) visitOut(L, H, x - 1, outside, q);
            if (i < nx - 1) visitOut(L, H, x + 1, outside, q);
            if (j > 0) visitOut(L, H, x - nx, outside, q);
            if (j < ny - 1) visitOut(L, H, x + nx, outside, q);
            if (k > 0) visitOut(L, H, x - sxy, outside, q);
            if (k < nz - 1) visitOut(L, H, x + sxy, outside, q);
        }
        if (prog != null) prog.update("Separating lungs, fat, and soft tissue", 25);
        // 2. Simple classes inside the body
        for (int x = 0; x < n; x++) {
            if (L[x] == OUT) continue;
            int hv = H[x];
            if (hv < p.air) L[x] = (byte) (p.ct ? LUNG : BG);
            else if (hv < p.fat) L[x] = (byte) SKIN;
            else if (hv < p.vessel) L[x] = (byte) ORGAN;
            else L[x] = DENSE;
        }
        if (prog != null) prog.update("Separating bone from vessels", 45);
        // 3. Cortical bone: very dense voxels. Small isolated dense spots are calcifications, not bone.
        double voxMm3 = v.sx * v.sy * v.sz;
        IntList comp = new IntList(1 << 12);
        for (int start = 0; start < n; start++) {
            if (L[start] != DENSE || H[start] < p.boneSeed) continue;
            comp.clear();
            L[start] = CORE; q.add(start);
            while (!q.isEmpty()) {
                int x = q.poll();
                comp.add(x);
                int i = x % nx, j = (x / nx) % ny, k = x / sxy;
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] == DENSE && H[y] >= p.boneSeed) { L[y] = CORE; q.add(y); }
            }
            // Calcifications are compact (under 15 mm across and 1 cm3); bones are extended.
            int[] lo = {nx, ny, nz}, hi = {-1, -1, -1};
            for (int c = 0; c < comp.size; c++) {
                int x = comp.a[c], ci = x % nx, cj = (x / nx) % ny, ck = x / sxy;
                lo[0] = Math.min(lo[0], ci); hi[0] = Math.max(hi[0], ci);
                lo[1] = Math.min(lo[1], cj); hi[1] = Math.max(hi[1], cj);
                lo[2] = Math.min(lo[2], ck); hi[2] = Math.max(hi[2], ck);
            }
            double extent = Math.max((hi[0] - lo[0] + 1) * v.sx, Math.max((hi[1] - lo[1] + 1) * v.sy, (hi[2] - lo[2] + 1) * v.sz));
            double mm3 = comp.size * voxMm3;
            byte cls = (byte) (mm3 < 60 || (mm3 < 1000 && extent < 15) ? CALCIUM : BONE);
            for (int c = 0; c < comp.size; c++) L[comp.a[c]] = cls;
        }
        if (prog != null) prog.update("Filling bone marrow", 60);
        // 4. Marrow: dense voxels enclosed by cortical bone in the axial cross-section. The cortex is thickened by one
        //    voxel first so small gaps don't open the ring. A vessel pressed against bone is not enclosed, so it stays a vessel.
        //    Body cavities walled by bone (the cranium) are not marrow: see cavities().
        byte[] cavity = cavities(v, p);
        byte[] ring = new byte[sxy];
        IntQueue q2 = new IntQueue(1 << 12);
        for (int k = 0; k < nz; k++) {
            int off = k * sxy;
            java.util.Arrays.fill(ring, (byte) 0);
            for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                if (L[off + j * nx + i] != BONE) continue;
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    int ii = i + di, jj = j + dj;
                    if (ii >= 0 && jj >= 0 && ii < nx && jj < ny) ring[jj * nx + ii] = 1;
                }
            }
            // flood the slice from its border through everything that isn't (thickened) cortex: unreached = enclosed
            for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                if (i != 0 && j != 0 && i != nx - 1 && j != ny - 1) continue;
                int x = j * nx + i;
                if (ring[x] == 0) { ring[x] = 2; q2.add(x); }
            }
            while (!q2.isEmpty()) {
                int x = q2.poll(), i = x % nx, j = x / nx;
                if (i > 0 && ring[x - 1] == 0) { ring[x - 1] = 2; q2.add(x - 1); }
                if (i < nx - 1 && ring[x + 1] == 0) { ring[x + 1] = 2; q2.add(x + 1); }
                if (j > 0 && ring[x - nx] == 0) { ring[x - nx] = 2; q2.add(x - nx); }
                if (j < ny - 1 && ring[x + nx] == 0) { ring[x + nx] = 2; q2.add(x + nx); }
            }
            for (int x = 0; x < sxy; x++) {
                if (L[off + x] != DENSE || ring[x] == 2 || (cavity != null && cavity[off + x] != 0)) continue;
                // Enclosed marrow, or a thickened-cortex voxel with no contact to the outside region.
                int i = x % nx, j = x / nx;
                boolean touchesOut = ring[x] == 1 && ((i > 0 && ring[x - 1] == 2) || (i < nx - 1 && ring[x + 1] == 2) || (j > 0 && ring[x - nx] == 2) || (j < ny - 1 && ring[x + nx] == 2));
                if (!touchesOut) L[off + x] = BONE;
            }
        }
        if (prog != null) prog.update("Finding vessels", 80);
        // 5. Remaining dense tissue: bone's blurred edge or contrast-filled vessel. Competitive region growing decides:
        //    bone grows from the cortex, vessel grows from dense tissue more than 2 voxels (through dense tissue) from
        //    any bone, one layer at a time, and each voxel joins whichever front reaches it first. Thin bone edges are
        //    reached by bone first; a vessel pressed against bone loses only its single contact layer.
        if (p.contrast && !Double.isNaN(p.bloodPeak)) { contrastVessels(v, p, q, comp, cavity); calciumNearVessels(v, q); }
        else if (p.ct) {
            // No contrast: blood is about 40 HU, the same as muscle, so nothing dense is a vessel. Spongy bone and the
            // blurred edges of cortex are what is left; they go to bone (calcifications were found above).
            for (int x = 0; x < n; x++) if (L[x] == DENSE) L[x] = BONE;
        } else {
            byte[] dist = new byte[n];                         // geodesic layers from bone through dense tissue (0 = not reached)
            IntQueue fb = new IntQueue(1 << 14);
            for (int x = 0; x < n; x++) if (L[x] == BONE) fb.add(x);
            for (int layer = 1; layer <= BAND && !fb.isEmpty(); layer++) {
                IntQueue next = new IntQueue(1 << 14);
                while (!fb.isEmpty()) {
                    int x = fb.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                    int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                    for (int y : nb) if (y >= 0 && L[y] == DENSE && dist[y] == 0) { dist[y] = (byte) layer; next.add(y); }
                }
                fb = next;
            }
            // Seeds: all bone, and dense voxels beyond the 2-layer band. Multi-source FIFO growth = nearest seed wins.
            IntQueue grow = new IntQueue(1 << 16);
            for (int x = 0; x < n; x++) {
                if (L[x] == BONE) grow.add(x);
                else if (L[x] == DENSE && dist[x] == 0) { L[x] = VESSEL; grow.add(x); }
            }
            while (!grow.isEmpty()) {
                int x = grow.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                byte c = L[x];
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] == DENSE) { L[y] = c; grow.add(y); }
            }
        }
        dropSpecks(v, p, q, comp);
        for (int x = 0; x < n; x++) if (L[x] == OUT) L[x] = BG;
        if (p.ct) removeExternal(v, prog);
        if (prog != null) prog.update("Done", 100);
    }

    /** Dense specks under 8 mm3 inside soft tissue are noise, not vessels. */
    static void dropSpecks(Vol3D v, Params p, IntQueue q, IntList comp) {
        final byte[] L = v.labels;
        final int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        double voxMm3 = v.sx * v.sy * v.sz;
        for (int start = 0; start < n; start++) {
            if (L[start] != VESSEL) continue;
            comp.clear();
            L[start] = CORE; q.add(start);
            while (!q.isEmpty()) {
                int x = q.poll();
                comp.add(x);
                int i = x % nx, j = (x / nx) % ny, k = x / sxy;
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] == VESSEL) { L[y] = CORE; q.add(y); }
            }
            byte cls = (byte) (comp.size * voxMm3 < 8 ? ORGAN : 0x70);   // 0x70: confirmed vessel (restored below)
            for (int c = 0; c < comp.size; c++) L[comp.a[c]] = cls;
        }
        for (int x = 0; x < n; x++) if (L[x] == 0x70) L[x] = VESSEL;
    }

    /**
     * Body cavities walled by bone, chiefly the cranium round the brain: 1 inside, 0 elsewhere (null without contrast). Their dense tissue is
     * vessels, venous sinuses, or calcification, never marrow, so the marrow and ring rules skip them and bone takes only
     * the blur of their wall. Found in each axial slice as regions enclosed by cortex (widened by 4 mm in 3D, so the
     * foramina and the thin, blurred plates of the skull base don't open the ring) that are mostly soft tissue. A region
     * over 40 cm2 is a cavity; smaller soft regions (the cranial fossae at the skull base, the foramen magnum) count when
     * they join one through the slices above or below, so the marrow of a vertebral body never does.
     */
    static byte[] cavities(Vol3D v, Params p) {
        final byte[] L = v.labels;
        final short[] H = v.hu;
        final int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        if (!p.headVessels || !p.ct || !p.contrast || Double.isNaN(p.bloodPeak)) return null;   // without contrast all dense tissue is bone anyway
        byte[] cav = new byte[n];
        // Walls: bone widened by WALL voxels along each axis in turn (a box).
        final int WALL = Math.max(2, (int) Math.round(4 / v.sx));
        byte[] wall = new byte[n];
        // Thin skull-base plates blur below the bone-core threshold, so anything clearly denser than the blood pool walls too.
        double wallHu = clamp(p.bloodPeak + 170, 400, p.boneSeed);
        for (int x = 0; x < n; x++) wall[x] = (byte) (L[x] == BONE || H[x] >= wallHu ? 1 : 0);
        int[] strides = {1, nx, sxy}, dims = {nx, ny, nz};
        byte[] line = new byte[Math.max(nx, Math.max(ny, nz))];
        for (int a = 0; a < 3; a++) {
            int st = strides[a], dim = dims[a];
            for (int x0 = 0; x0 < n; x0++) {
                if ((x0 / st) % dim != 0) continue;                    // one line along axis a starts at each such voxel
                for (int c = 0; c < dim; c++) line[c] = wall[x0 + c * st];
                for (int c = 0; c < dim; c++) {
                    if (line[c] == 0) continue;
                    for (int d = Math.max(0, c - WALL); d <= Math.min(dim - 1, c + WALL); d++) wall[x0 + d * st] = 1;
                }
            }
        }
        IntQueue q = new IntQueue(1 << 12);
        IntList hole = new IntList(1 << 12);
        byte[] m = new byte[sxy];
        IntQueue seeds = new IntQueue(1 << 16);
        double pxMm2 = v.sx * v.sy;
        for (int k = 0; k < nz; k++) {
            int off = k * sxy;
            for (int x = 0; x < sxy; x++) m[x] = wall[off + x];
            for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                if (i != 0 && j != 0 && i != nx - 1 && j != ny - 1) continue;
                int x = j * nx + i;
                if (m[x] == 0) { m[x] = 2; q.add(x); }
            }
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = x / nx;
                if (i > 0 && m[x - 1] == 0) { m[x - 1] = 2; q.add(x - 1); }
                if (i < nx - 1 && m[x + 1] == 0) { m[x + 1] = 2; q.add(x + 1); }
                if (j > 0 && m[x - nx] == 0) { m[x - nx] = 2; q.add(x - nx); }
                if (j < ny - 1 && m[x + nx] == 0) { m[x + nx] = 2; q.add(x + nx); }
            }
            for (int h0 = 0; h0 < sxy; h0++) {
                if (m[h0] != 0) continue;
                hole.clear();
                m[h0] = 3; q.add(h0);
                while (!q.isEmpty()) {
                    int x = q.poll(), i = x % nx, j = x / nx;
                    hole.add(x);
                    if (i > 0 && m[x - 1] == 0) { m[x - 1] = 3; q.add(x - 1); }
                    if (i < nx - 1 && m[x + 1] == 0) { m[x + 1] = 3; q.add(x + 1); }
                    if (j > 0 && m[x - nx] == 0) { m[x - nx] = 3; q.add(x - nx); }
                    if (j < ny - 1 && m[x + nx] == 0) { m[x + nx] = 3; q.add(x + nx); }
                }
                double mm2 = hole.size * pxMm2, sum = 0;
                long dense = 0;
                for (int c = 0; c < hole.size; c++) { int hv = H[off + hole.a[c]]; sum += hv; if (hv >= p.vessel) dense++; }
                if (mm2 < 200 || sum / hole.size < 15 || dense * 4 >= hole.size) continue;
                byte mark = (byte) (mm2 > CAVITY_MM2 ? 2 : 1);
                for (int c = 0; c < hole.size; c++) { int x = off + hole.a[c]; cav[x] = mark; if (mark == 2) seeds.add(x); }
            }
        }
        // Keep smaller regions only where they join a large one; then reach back over the widening to the bone.
        while (!seeds.isEmpty()) {
            int x = seeds.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
            int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
            for (int y : nb) if (y >= 0 && cav[y] == 1) { cav[y] = 2; seeds.add(y); }
        }
        for (int x = 0; x < n; x++) cav[x] = (byte) (cav[x] == 2 ? 1 : 0);
        for (int it = 0; it <= WALL; it++) {                      // 26-neighbour steps, matching the box
            for (int x = 0; x < n; x++) {
                if (cav[x] != 1) continue;
                int i = x % nx, j = (x / nx) % ny, k = x / sxy;
                if (i == 0 || j == 0 || k == 0 || i == nx - 1 || j == ny - 1 || k == nz - 1) continue;
                for (int dk = -1; dk <= 1; dk++) for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    int y = x + dk * sxy + dj * nx + di;
                    if (cav[y] == 0 && L[y] != BONE && L[y] != CALCIUM && L[y] != OUT && H[y] > -200) cav[y] = 3;
                }
            }
            for (int x = 0; x < n; x++) if (cav[x] == 3) cav[x] = 1;
        }
        if (DEBUG) { long c = 0; for (byte b : cav) c += b; System.out.println(String.format("    body cavities %.0f mL", c * v.sx * v.sy * v.sz / 1000)); }
        return cav;
    }

    /**
     * Contrast studies: decides each remaining dense voxel between vessel and bone. Vessels grow from seeds that look
     * like the blood pool (uniform, within the blood pool's density range, and surrounded by dense tissue: the aorta,
     * heart chambers, large arteries); bone grows from the cortex and marrow found so far. Both fronts advance one layer
     * at a time with no limit, and each voxel joins whichever reaches it first, so the spongy bone of ribs, vertebral
     * bodies, and the pelvis (lighter than cortex, and in the same range as contrast) goes to bone. Dense pieces that
     * neither front reaches are bone if large (a rib cut off by the field of view) and vessel if small (a vessel
     * fragment cut off by partial volume).
     */
    static void contrastVessels(Vol3D v, Params p, IntQueue q, IntList comp, byte[] cavity) {
        if (cavity == null) cavity = new byte[v.n()];             // no cavity rules: nothing counts as inside one
        final byte[] L = v.labels;
        final short[] H = v.hu;
        final int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        double voxMm3 = v.sx * v.sy * v.sz;
        double lo = Math.max(p.vessel + 30, p.bloodPeak - 130), hi = p.bloodPeak + 200;
        // Vessel seeds: blood-like voxels whose 3 x 3 x 3 neighbourhood is dense and uniform.
        IntQueue grow = new IntQueue(1 << 16);
        byte[] seed = new byte[n];
        for (int k = 1; k < nz - 1; k++) for (int j = 1; j < ny - 1; j++) for (int i = 1; i < nx - 1; i++) {
            int x = (k * ny + j) * nx + i;
            if (L[x] != DENSE || H[x] < lo || H[x] > hi) continue;
            double sum = 0, sum2 = 0;
            boolean ok = true;
            for (int dk = -1; dk <= 1 && ok; dk++) for (int dj = -1; dj <= 1 && ok; dj++) {
                int row = x + dk * sxy + dj * nx;
                for (int di = -1; di <= 1; di++) {
                    int y = row + di, c = H[y];
                    if (c < p.vessel || L[y] == BONE) { ok = false; break; }
                    sum += c; sum2 += (double) c * c;
                }
            }
            if (!ok) continue;
            double m = sum / 27, var = sum2 / 27 - m * m;
            if (var < 45 * 45) seed[x] = 1;
        }
        // Seed regions smaller than 30 mm3 are uniform patches of marrow, not blood.
        for (int s0 = 0; s0 < n; s0++) {
            if (seed[s0] != 1) continue;
            comp.clear();
            seed[s0] = 2; q.add(s0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                comp.add(x);
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && seed[y] == 1) { seed[y] = 2; q.add(y); }
            }
            boolean keep = comp.size * voxMm3 >= 30, cav = false;
            double[] sur = keep ? surround(v, p, seed, comp, 8) : new double[]{0, 1};
            double soft = sur[0];
            if (keep) {
                // A compact block (a vertebral body is about 40 x 30 x 25 mm) needs less rim to count as marrow than a
                // long vessel does.
                int[] mn = {nx, ny, nz}, mx = {-1, -1, -1};
                for (int c = 0; c < comp.size; c++) {
                    int x = comp.a[c], i = x % nx, j = (x / nx) % ny, k = x / sxy;
                    mn[0] = Math.min(mn[0], i); mx[0] = Math.max(mx[0], i); mn[1] = Math.min(mn[1], j); mx[1] = Math.max(mx[1], j); mn[2] = Math.min(mn[2], k); mx[2] = Math.max(mx[2], k);
                }
                double ex = (mx[0] - mn[0] + 1) * v.sx, ey = (mx[1] - mn[1] + 1) * v.sy, ez = (mx[2] - mn[2] + 1) * v.sz;
                double big = Math.max(ex, Math.max(ey, ez)), small = Math.min(ex, Math.min(ey, ez));
                boolean compact = big < 50 && big < 2.2 * small && comp.size * voxMm3 < 20000;
                long inCav = 0; double mean = 0;
                for (int c = 0; c < comp.size; c++) { inCav += cavity[comp.a[c]]; mean += H[comp.a[c]]; }
                mean /= comp.size;
                if (inCav * 2 > comp.size) {
                    // Inside a body cavity there is no marrow to mistake for blood, but the venous sinuses lie against
                    // the skull, whose blurred inner table reads as a rim. Judge these by density alone.
                    cav = true;
                    if (Math.abs(mean - p.bloodPeak) > 100) keep = false;
                } else if (soft < SEED_SOFT || sur[1] > SEED_RIM || (compact && sur[1] > 0.045)) keep = false;
            }
            if (DEBUG && comp.size * voxMm3 >= 500) {
                long ci = 0, cj = 0, ck = 0; double hs = 0, hs2 = 0;
                int[] mn = {nx, ny, nz}, mxx = {0, 0, 0};
                for (int c = 0; c < comp.size; c++) { int x = comp.a[c]; int i = x % nx, j = (x / nx) % ny, k = x / sxy; ci += i; cj += j; ck += k; hs += H[x]; hs2 += (double) H[x] * H[x];
                    mn[0] = Math.min(mn[0], i); mn[1] = Math.min(mn[1], j); mn[2] = Math.min(mn[2], k); mxx[0] = Math.max(mxx[0], i); mxx[1] = Math.max(mxx[1], j); mxx[2] = Math.max(mxx[2], k); }
                double mean = hs / comp.size, sd = Math.sqrt(Math.max(0, hs2 / comp.size - mean * mean));
                System.out.println(String.format("    seed region %6.1f mL at (%d,%d,%d) size %.0fx%.0fx%.0f mm, HU %.0f +- %.0f: %.0f%% soft around, rim %.0f%%%s", comp.size * voxMm3 / 1000,
                        ci / comp.size, cj / comp.size, ck / comp.size, (mxx[0] - mn[0] + 1) * v.sx, (mxx[1] - mn[1] + 1) * v.sy, (mxx[2] - mn[2] + 1) * v.sz, mean, sd, soft * 100, sur[1] * 100, keep ? "" : "  -> rejected"));
            }
            boolean marrow = !keep && !cav && comp.size * voxMm3 >= 30 && sur[1] > SEED_RIM;
            for (int c = 0; c < comp.size; c++) { int x = comp.a[c]; if (keep) { L[x] = VESSEL; grow.add(x); } else if (marrow) L[x] = BONE; }
        }
        // Second look for marrow, lighter than blood: uniform dense regions away from the vessel seeds that are wrapped
        // in a brighter rim (vertebral bodies whose cortex is too thin, at this resolution, to count as bone).
        java.util.Arrays.fill(seed, (byte) 0);
        for (int k = 2; k < nz - 2; k++) for (int j = 2; j < ny - 2; j++) for (int i = 2; i < nx - 2; i++) {
            int x = (k * ny + j) * nx + i;
            if (L[x] != DENSE || H[x] > hi || cavity[x] != 0) continue;
            double sum = 0, sum2 = 0;
            boolean ok = true;
            for (int dk = -2; dk <= 2 && ok; dk++) for (int dj = -2; dj <= 2 && ok; dj++) {
                int row = x + dk * sxy + dj * nx;
                for (int di = -2; di <= 2; di++) {
                    int y = row + di;
                    if (L[y] == VESSEL) { ok = false; break; }          // keep clear of the vessels found
                    if (Math.abs(dk) <= 1 && Math.abs(dj) <= 1 && Math.abs(di) <= 1) {
                        int c = H[y];
                        if (c < p.vessel) { ok = false; break; }
                        sum += c; sum2 += (double) c * c;
                    }
                }
            }
            if (!ok) continue;
            double m = sum / 27, var = sum2 / 27 - m * m;
            if (var < 45 * 45) seed[x] = 1;
        }
        for (int s0 = 0; s0 < n; s0++) {
            if (seed[s0] != 1) continue;
            comp.clear();
            seed[s0] = 2; q.add(s0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                comp.add(x);
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && seed[y] == 1) { seed[y] = 2; q.add(y); }
            }
            if (comp.size * voxMm3 < 30) continue;
            double[] sur = surround(v, p, seed, comp, 8);
            if (DEBUG && comp.size * voxMm3 >= 500) System.out.println(String.format("    marrow candidate %6.1f mL: rim %.0f%%%s", comp.size * voxMm3 / 1000, sur[1] * 100, sur[1] > SEED_RIM ? "  -> bone" : ""));
            if (sur[1] > SEED_RIM) for (int c = 0; c < comp.size; c++) L[comp.a[c]] = BONE;
        }
        // Thin cortex, at this resolution lighter than the bone-core threshold but clearly denser than blood: extended
        // pieces denser than the blood pool + 160 HU, away from the vessel seeds (so bright noise inside the aorta
        // doesn't count), are bone too. Small or compact pieces stay undecided (calcified plaque, dense contrast).
        double cortexLo = p.bloodPeak + 160;
        if (cortexLo < p.boneSeed) {
            java.util.Arrays.fill(seed, (byte) 0);
            for (int k = 2; k < nz - 2; k++) for (int j = 2; j < ny - 2; j++) for (int i = 2; i < nx - 2; i++) {
                int x = (k * ny + j) * nx + i;
                if (L[x] != DENSE || H[x] < cortexLo || cavity[x] != 0) continue;
                boolean nearVessel = false;
                for (int dk = -2; dk <= 2 && !nearVessel; dk++) for (int dj = -2; dj <= 2 && !nearVessel; dj++) {
                    int row = x + dk * sxy + dj * nx;
                    for (int di = -2; di <= 2; di++) if (L[row + di] == VESSEL) { nearVessel = true; break; }
                }
                if (!nearVessel) seed[x] = 1;
            }
            for (int s0 = 0; s0 < n; s0++) {
                if (seed[s0] != 1) continue;
                comp.clear();
                seed[s0] = 2; q.add(s0);
                int[] lo3 = {nx, ny, nz}, hi3 = {-1, -1, -1};
                while (!q.isEmpty()) {
                    int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                    comp.add(x);
                    lo3[0] = Math.min(lo3[0], i); hi3[0] = Math.max(hi3[0], i); lo3[1] = Math.min(lo3[1], j); hi3[1] = Math.max(hi3[1], j); lo3[2] = Math.min(lo3[2], k); hi3[2] = Math.max(hi3[2], k);
                    int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                    for (int y : nb) if (y >= 0 && seed[y] == 1) { seed[y] = 2; q.add(y); }
                }
                double extent = Math.max((hi3[0] - lo3[0] + 1) * v.sx, Math.max((hi3[1] - lo3[1] + 1) * v.sy, (hi3[2] - lo3[2] + 1) * v.sz));
                if (comp.size * voxMm3 >= 100 && extent >= 15) for (int c = 0; c < comp.size; c++) L[comp.a[c]] = BONE;
            }
        }
        // Rings: in each axial slice, dense tissue enclosing a lighter hole (at least 40 mm2) is bone around marrow: a
        // vertebral body or rib whose cortex is thin and whose marrow is lighter than contrast. Holes touching a vessel
        // seed are skipped (a thrombus inside an aneurysm wall). The dense voxels round the hole become bone seeds.
        byte[] m2 = new byte[sxy];
        IntQueue q3 = new IntQueue(1 << 12);
        IntList hole = new IntList(1 << 10);
        double pxMm2 = v.sx * v.sy;
        for (int k = 0; k < nz; k++) {
            int off = k * sxy;
            for (int x = 0; x < sxy; x++) { byte l = L[off + x]; m2[x] = (byte) (H[off + x] >= p.vessel && l != BG && l != OUT ? 1 : 0); }
            for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                if (i != 0 && j != 0 && i != nx - 1 && j != ny - 1) continue;
                int x = j * nx + i;
                if (m2[x] == 0) { m2[x] = 2; q3.add(x); }
            }
            while (!q3.isEmpty()) {
                int x = q3.poll(), i = x % nx, j = x / nx;
                if (i > 0 && m2[x - 1] == 0) { m2[x - 1] = 2; q3.add(x - 1); }
                if (i < nx - 1 && m2[x + 1] == 0) { m2[x + 1] = 2; q3.add(x + 1); }
                if (j > 0 && m2[x - nx] == 0) { m2[x - nx] = 2; q3.add(x - nx); }
                if (j < ny - 1 && m2[x + nx] == 0) { m2[x + nx] = 2; q3.add(x + nx); }
            }
            for (int h0 = 0; h0 < sxy; h0++) {
                if (m2[h0] != 0) continue;
                hole.clear();
                m2[h0] = 3; q3.add(h0);
                boolean nearVessel = false;
                while (!q3.isEmpty()) {
                    int x = q3.poll(), i = x % nx, j = x / nx;
                    hole.add(x);
                    for (int dj = -2; dj <= 2 && !nearVessel; dj++) for (int di = -2; di <= 2; di++) {
                        int ii = i + di, jj = j + dj;
                        if (ii >= 0 && jj >= 0 && ii < nx && jj < ny && L[off + jj * nx + ii] == VESSEL) { nearVessel = true; break; }
                    }
                    if (i > 0 && m2[x - 1] == 0) { m2[x - 1] = 3; q3.add(x - 1); }
                    if (i < nx - 1 && m2[x + 1] == 0) { m2[x + 1] = 3; q3.add(x + 1); }
                    if (j > 0 && m2[x - nx] == 0) { m2[x - nx] = 3; q3.add(x - nx); }
                    if (j < ny - 1 && m2[x + nx] == 0) { m2[x + nx] = 3; q3.add(x + nx); }
                }
                // Marrow holes are small; a larger hole is a body cavity, such as the cranium with the brain inside.
                // The circle of Willis rings a lighter hole too, so holes inside a body cavity are skipped.
                long holeInCav = 0;
                for (int c = 0; c < hole.size; c++) holeInCav += cavity[off + hole.a[c]];
                if (nearVessel || holeInCav * 2 > hole.size || hole.size * pxMm2 < 40 || (p.headVessels && hole.size * pxMm2 > CAVITY_MM2)) continue;
                for (int c = 0; c < hole.size; c++) {
                    int x = hole.a[c], i = x % nx, j = x / nx;
                    for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
                        int ii = i + di, jj = j + dj;
                        if (ii < 0 || jj < 0 || ii >= nx || jj >= ny) continue;
                        int y = off + jj * nx + ii;
                        if (L[y] == DENSE) L[y] = BONE;
                    }
                }
            }
        }
        // Competitive growth through dense tissue: bone from bone, vessel from the seeds, one layer at a time each.
        IntQueue boneFront = new IntQueue(1 << 16);
        for (int x = 0; x < n; x++) if (L[x] == BONE) boneFront.add(x);
        IntQueue[] fronts = {boneFront, grow};
        byte[] cls = {BONE, VESSEL};
        boolean moved = true;
        for (int layer = 1; moved; layer++) {
            moved = false;
            for (int f = 0; f < 2; f++) {
                IntQueue cur = fronts[f], next = new IntQueue(1 << 14);
                while (!cur.isEmpty()) {
                    int x = cur.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                    int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                    for (int y : nb) {
                        if (y < 0 || L[y] != DENSE) continue;
                        // In a cavity, bone takes the layer touching it, and a second layer only where that is a thin
                        // film on the brain (the blur of the inner table), not the inside of a sinus lying on the bone.
                        if (f == 0 && cavity[y] != 0 && !(layer == 1 || (layer == 2 && softNeighbour(L, y, nx, ny, nz)))) continue;
                        L[y] = cls[f]; next.add(y); moved = true;
                    }
                }
                fronts[f] = next;
            }
        }
        // Dense pieces neither front reached.
        for (int s0 = 0; s0 < n; s0++) {
            if (L[s0] != DENSE) continue;
            comp.clear();
            L[s0] = CORE; q.add(s0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                comp.add(x);
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] == DENSE) { L[y] = CORE; q.add(y); }
            }
            // Large pieces are bone (a rib cut off by the field of view). Smaller ones go with whatever lies closest
            // around them, bone or vessel (end plates of a vertebra beside the aorta are nearer the vertebra).
            long nb = 0, nv = 0, nearBone = 0;
            for (int c = 0; c < comp.size; c++) {
                int x = comp.a[c], i = x % nx, j = (x / nx) % ny, k = x / sxy;
                long nb0 = nb;
                for (int d = 1; d <= 3; d++) {
                    int[][] dirs = {{d, 0, 0}, {-d, 0, 0}, {0, d, 0}, {0, -d, 0}, {0, 0, d}, {0, 0, -d}};
                    for (int[] e : dirs) {
                        int ii = i + e[0], jj = j + e[1], kk = k + e[2];
                        if (ii < 0 || jj < 0 || kk < 0 || ii >= nx || jj >= ny || kk >= nz) continue;
                        byte l = L[(kk * ny + jj) * nx + ii];
                        if (l == BONE) nb++; else if (l == VESSEL) nv++;
                    }
                }
                if (nb > nb0) nearBone++;
            }
            long inCav = 0;
            for (int k = 0; k < comp.size; k++) inCav += cavity[comp.a[k]];
            // Inside a body cavity, a piece lying mostly clear of the bone is a vessel (an artery of the circle of Willis
            // whose lower part, in the skull base, went to bone); a piece hugging the bone (80% of it within 3 voxels)
            // is the blur of its wall.
            boolean inside = inCav * 2 > comp.size;
            byte c = (byte) (inside ? (nearBone < 0.8 * comp.size || nv >= nb ? VESSEL : BONE)
                    : nb > nv || comp.size * voxMm3 >= 1500 ? BONE : VESSEL);
            for (int k = 0; k < comp.size; k++) L[comp.a[k]] = c;
        }
    }

    static boolean DEBUG = Boolean.getBoolean("insula.seg.debug");
    /** A blood-pool seed region must be mostly (this share) surrounded by soft tissue or fat, as vessels are. */
    static double SEED_SOFT = 0.5;
    /** ...and not mostly wrapped in a brighter rim (cortex around marrow). */
    static double SEED_RIM = 0.08;
    /** An axial region enclosed by bone and larger than this (mm2) is a body cavity, not marrow. */
    static double CAVITY_MM2 = 4000;

    /**
     * Share of a region's surroundings that is soft tissue rather than bone: from its surface, step outwards along the
     * axes (through dense tissue) and note which comes first, soft tissue or fat (below the vessel threshold) or bone
     * found so far. The aorta and heart chambers are wrapped in soft tissue; a vertebral body's marrow is wrapped in
     * cortex.
     */
    static double surroundSoft(Vol3D v, Params p, byte[] mark, IntList comp, int maxSteps) { return surround(v, p, mark, comp, maxSteps)[0]; }

    /**
     * {soft share, rim share}: from the region's surface, steps outwards along the axes. Soft share: rays reaching soft
     * tissue or fat before any bone found so far. Rim share: rays crossing a rim at least 120 HU brighter than the region
     * before soft tissue, as cortex wraps marrow; a vessel's wall only fades outwards.
     */
    static double[] surround(Vol3D v, Params p, byte[] mark, IntList comp, int maxSteps) {
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny;
        double mean = 0;
        for (int c = 0; c < comp.size; c++) mean += v.hu[comp.a[c]];
        mean /= Math.max(1, comp.size);
        long soft = 0, bone = 0, rim = 0, rays = 0;
        int stepC = Math.max(1, comp.size / 40000);
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int c = 0; c < comp.size; c += stepC) {
            int x = comp.a[c], i = x % nx, j = (x / nx) % ny, k = x / sxy;
            for (int[] e : dirs) {
                int ii = i + e[0], jj = j + e[1], kk = k + e[2];
                if (ii < 0 || jj < 0 || kk < 0 || ii >= nx || jj >= ny || kk >= nz) continue;
                if (mark[(kk * ny + jj) * nx + ii] != 0) continue;   // not on the surface in this direction
                int peak = Integer.MIN_VALUE;
                for (int st = 0; st < maxSteps; st++) {
                    if (ii < 0 || jj < 0 || kk < 0 || ii >= nx || jj >= ny || kk >= nz) break;
                    int y = (kk * ny + jj) * nx + ii;
                    if (v.labels[y] == BONE) { bone++; break; }   // touching bone is not a rim (vessels lie on bones)
                    if (v.hu[y] < p.vessel) { soft++; rays++; if (peak >= mean + 120) rim++; break; }
                    peak = Math.max(peak, v.hu[y]);
                    ii += e[0]; jj += e[1]; kk += e[2];
                }
            }
        }
        return new double[]{soft + bone == 0 ? 1 : soft / (double) (soft + bone), rays == 0 ? 0 : rim / (double) rays};
    }

    static boolean isDense(byte b) { return b == DENSE || b == CORE; }

    /** Whether one of x's 6 neighbours is soft tissue, fat, or air (lighter than the vessel threshold). */
    static boolean softNeighbour(byte[] L, int x, int nx, int ny, int nz) {
        int sxy = nx * ny, i = x % nx, j = (x / nx) % ny, k = x / sxy;
        int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
        for (int y : nb) if (y >= 0 && (L[y] == ORGAN || L[y] == SKIN || L[y] == LUNG)) return true;
        return false;
    }

    static void visitOut(byte[] L, short[] H, int y, double air, IntQueue q) {
        if (L[y] == 0 && H[y] < air) { L[y] = OUT; q.add(y); }
    }

    // ---------------- external objects and heart isolation ----------------
    /**
     * Removes objects outside the body: the CT table (a thin, wide plate running the scan's length behind the patient)
     * and small disconnected items such as ECG leads. Large separate parts, such as arms, are kept.
     */
    /**
     * Removes thin shells outside the body: the table top, a curved head or body cradle, or a thin pad, whatever their
     * shape and even where they touch the patient. Solid material is eroded by about 4 mm; whatever is thicker
     * (the body, limbs) survives and is grown back by the same amount. Solid voxels that didn't come back and lie
     * outside the body's outline are removed. Thin structures inside the body (fine vessels, nodules) are kept.
     */
    static void removeThinShells(Vol3D v) {
        byte[] L = v.labels;
        short[] H = v.hu;
        int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        int r = Math.max(2, (int) Math.round(4 / Math.min(v.sx, Math.min(v.sy, v.sz))));
        // 1 = solid; erode r times (outside the volume counts as solid, so cut edges don't erode).
        byte[] m = new byte[n];
        for (int x = 0; x < n; x++) m[x] = (byte) (L[x] != BG && H[x] > -500 ? 1 : 0);
        byte[] e = m.clone();
        IntList peel = new IntList(1 << 14);
        for (int it = 0; it < r; it++) {
            peel.clear();
            for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                int x = (k * ny + j) * nx + i;
                if (e[x] == 0) continue;
                if ((i > 0 && e[x - 1] == 0) || (i < nx - 1 && e[x + 1] == 0) || (j > 0 && e[x - nx] == 0) || (j < ny - 1 && e[x + nx] == 0)
                        || (k > 0 && e[x - sxy] == 0) || (k < nz - 1 && e[x + sxy] == 0)) peel.add(x);
            }
            for (int c = 0; c < peel.size; c++) e[peel.a[c]] = 0;
        }
        // Keep thick parts (at least 20 cm3 after erosion): the body and any limbs.
        double vox = v.sx * v.sy * v.sz;
        java.util.BitSet keep = new java.util.BitSet(n), seen = new java.util.BitSet(n);
        IntQueue q = new IntQueue(1 << 14);
        IntList comp = new IntList(1 << 12);
        for (int s0 = 0; s0 < n; s0++) {
            if (e[s0] == 0 || seen.get(s0)) continue;
            comp.clear();
            seen.set(s0); q.add(s0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                comp.add(x);
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && e[y] != 0 && !seen.get(y)) { seen.set(y); q.add(y); }
            }
            if (comp.size * vox >= 20000) for (int c = 0; c < comp.size; c++) keep.set(comp.a[c]);
        }
        if (keep.isEmpty()) return;
        // Grow the thick parts back by r steps, through solid material only.
        IntList front = new IntList(1 << 14), next = new IntList(1 << 14);
        for (int x = keep.nextSetBit(0); x >= 0; x = keep.nextSetBit(x + 1)) front.add(x);
        for (int it = 0; it < r && front.size > 0; it++) {
            next.clear();
            for (int c = 0; c < front.size; c++) {
                int x = front.a[c], i = x % nx, j = (x / nx) % ny, k = x / sxy;
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && m[y] != 0 && !keep.get(y)) { keep.set(y); next.add(y); }
            }
            IntList t = front; front = next; next = t;
        }
        // Remove thin solid material outside the body's outline in each slice.
        byte[] hull = new byte[sxy];
        for (int k = 0; k < nz; k++) {
            boolean has = hullOf(keep, k * sxy, nx, ny, hull);
            for (int x2 = 0; x2 < sxy; x2++) {
                int x = k * sxy + x2;
                if (m[x] == 0 || keep.get(x)) continue;
                if (!has || hull[x2] == 0) L[x] = BG;
            }
        }
    }

    /**
     * Removes dense material lying on the outer surface, such as a cradle or table flush against the skin, ECG leads,
     * or external devices. In a patient, dense tissue (bone, contrast) is covered by skin and soft tissue, so a dense
     * structure exposed to the outside air and lying mostly (70%) within 5 mm of it is external. A skull under thin
     * skin at the nose reaches the air in only a few places, so it is kept.
     */
    static void removeSurfaceCoating(Vol3D v) {
        byte[] L = v.labels;
        short[] H = v.hu;
        int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        int dmax = Math.max(2, (int) Math.round(5 / Math.min(v.sx, Math.min(v.sy, v.sz))));
        // Distance (in steps, up to dmax) from the outside air, through the body.
        byte[] dist = new byte[n];
        java.util.Arrays.fill(dist, (byte) 127);
        IntQueue q = new IntQueue(1 << 16);
        for (int x = 0; x < n; x++) if (L[x] == BG) { dist[x] = 0; q.add(x); }
        while (!q.isEmpty()) {
            int x = q.poll(), d = dist[x];
            if (d >= dmax) continue;
            int i = x % nx, j = (x / nx) % ny, k = x / sxy;
            int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
            for (int y : nb) if (y >= 0 && dist[y] > d + 1) { dist[y] = (byte) (d + 1); q.add(y); }
        }
        // Dense components touching the air, judged by how much of them hugs the surface.
        java.util.BitSet seen = new java.util.BitSet(n), removed = new java.util.BitSet(n);
        IntList comp = new IntList(1 << 12);
        for (int s0 = 0; s0 < n; s0++) {
            if (L[s0] == BG || H[s0] <= 120 || dist[s0] != 1 || seen.get(s0)) continue;
            comp.clear();
            seen.set(s0); q.add(s0);
            long near = 0;
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                comp.add(x);
                if (dist[x] <= dmax) near++;
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] != BG && H[y] > 120 && !seen.get(y)) { seen.set(y); q.add(y); }
            }
            if (near >= 0.7 * comp.size) for (int c = 0; c < comp.size; c++) { L[comp.a[c]] = BG; removed.set(comp.a[c]); }
        }
        // Partial volume where a cradle met the skin leaves a band of in-between values: clear up to two voxels of
        // lighter material next to what was removed, near the surface only.
        for (int pass = 0; pass < 2 && !removed.isEmpty(); pass++) {
            IntList add = new IntList(1 << 12);
            for (int x = removed.nextSetBit(0); x >= 0; x = removed.nextSetBit(x + 1)) {
                int i = x % nx, j = (x / nx) % ny, k = x / sxy;
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] != BG && H[y] <= 120 && dist[y] <= 2) add.add(y);
            }
            removed.clear();
            for (int c = 0; c < add.size; c++) { L[add.a[c]] = BG; removed.set(add.a[c]); }
        }
    }

    static void removeExternal(Vol3D v, Progress prog) {
        if (prog != null) prog.update("Removing the table", 92);
        removeThinShells(v);
        removeSurfaceCoating(v);
        byte[] L = v.labels;
        short[] H = v.hu;
        int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        // Components of solid material (above -500 HU). Mattress foam (about -900 HU) separates the table from the body.
        java.util.BitSet seen = new java.util.BitSet(n);
        List<long[]> comps = new ArrayList<>();   // seed, size, xmin, xmax, ymin, ymax, zmin, zmax, ysum
        IntQueue q = new IntQueue(1 << 14);
        for (int s0 = 0; s0 < n; s0++) {
            if (L[s0] == BG || H[s0] <= -500 || seen.get(s0)) continue;
            long[] b = {s0, 0, nx, -1, ny, -1, nz, -1, 0};
            seen.set(s0); q.add(s0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                b[1]++; b[8] += j;
                b[2] = Math.min(b[2], i); b[3] = Math.max(b[3], i); b[4] = Math.min(b[4], j); b[5] = Math.max(b[5], j); b[6] = Math.min(b[6], k); b[7] = Math.max(b[7], k);
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] != BG && H[y] > -500 && !seen.get(y)) { seen.set(y); q.add(y); }
            }
            comps.add(b);
        }
        if (comps.isEmpty()) return;
        long[] body = comps.get(0);
        for (long[] c : comps) if (c[1] > body[1]) body = c;
        double bodyY = body[8] / (double) body[1], vox = v.sx * v.sy * v.sz;
        // Clear the table (thin, wide, running the scan's length, behind the body) and small separate objects.
        for (long[] b : comps) {
            if (b == body) continue;
            double w = (b[3] - b[2] + 1) * v.sx, d = (b[5] - b[4] + 1) * v.sy, len = (b[7] - b[6] + 1) * v.sz;
            double cy = b[8] / (double) b[1];
            boolean table = d < 45 && w > 100 && len > 0.5 * nz * v.sz && cy > bodyY;
            boolean small = b[1] * vox < 2000;
            if (!table && !small) continue;
            int s0 = (int) b[0];
            L[s0] = BG; q.add(s0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] != BG && H[y] > -500) { L[y] = BG; q.add(y); }
            }
        }
        // Mark the body, then clear low-density voxels (mattress, air pockets) outside its outline in each slice.
        java.util.BitSet inBody = new java.util.BitSet(n);
        int s0 = (int) body[0];
        inBody.set(s0); q.add(s0);
        while (!q.isEmpty()) {
            int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
            int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
            for (int y : nb) if (y >= 0 && L[y] != BG && H[y] > -500 && !inBody.get(y)) { inBody.set(y); q.add(y); }
        }
        // Low-density regions (lungs, airways, mattress) are judged as a whole: kept if mostly inside the body's
        // outline (lungs, even where a small field of view cuts them), cleared if mostly outside it (mattress).
        byte[] inHull = new byte[n], hull = new byte[sxy];
        for (int k = 0; k < nz; k++) if (hullOf(inBody, k * sxy, nx, ny, hull)) System.arraycopy(hull, 0, inHull, k * sxy, sxy);
        java.util.BitSet seenLow = new java.util.BitSet(n);
        for (int t0 = 0; t0 < n; t0++) {
            if (L[t0] == BG || H[t0] > -500 || seenLow.get(t0)) continue;
            long total = 0, inside = 0;
            seenLow.set(t0); q.add(t0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                total++; if (inHull[x] != 0) inside++;
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] != BG && H[y] <= -500 && !seenLow.get(y)) { seenLow.set(y); q.add(y); }
            }
            if (inside * 2 >= total) continue;
            L[t0] = BG; q.add(t0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && L[y] != BG && H[y] <= -500) { L[y] = BG; q.add(y); }
            }
        }
    }

    /** Convex hull (filled into 'hull') of the set bits in one slice. False if the slice has too few. */
    static boolean hullOf(java.util.BitSet set, int off, int nx, int ny, byte[] hull) {
        java.util.Arrays.fill(hull, (byte) 0);
        List<int[]> pts = new ArrayList<>();
        int count = 0;
        for (int j = 0; j < ny; j++) {
            int lo = -1, hi = -1;
            for (int i = 0; i < nx; i++) if (set.get(off + j * nx + i)) { count++; if (lo < 0) lo = i; hi = i; }
            if (lo >= 0) { pts.add(new int[]{lo, j}); if (hi != lo) pts.add(new int[]{hi, j}); }
        }
        if (count < 50 || pts.size() < 3) return false;
        fillHull(pts, nx, ny, hull);
        return true;
    }

    /** Fills the convex hull of the points: each row of a convex polygon is one span, so rows are filled directly. */
    static void fillHull(List<int[]> pts, int nx, int ny, byte[] hull) {
        java.util.Collections.sort(pts, new java.util.Comparator<int[]>() { public int compare(int[] a, int[] b) { return a[0] != b[0] ? a[0] - b[0] : a[1] - b[1]; } });
        int m = pts.size();
        int[][] h = new int[2 * m][];
        int t = 0;
        for (int i = 0; i < m; i++) { while (t >= 2 && cross(h[t - 2], h[t - 1], pts.get(i)) <= 0) t--; h[t++] = pts.get(i); }
        for (int i = m - 2, lower = t + 1; i >= 0; i--) { while (t >= lower && cross(h[t - 2], h[t - 1], pts.get(i)) <= 0) t--; h[t++] = pts.get(i); }
        int nv = t - 1;
        if (nv < 1) return;
        int ymin = Integer.MAX_VALUE, ymax = Integer.MIN_VALUE;
        for (int e = 0; e < nv; e++) { ymin = Math.min(ymin, h[e][1]); ymax = Math.max(ymax, h[e][1]); }
        for (int y = Math.max(0, ymin); y <= Math.min(ny - 1, ymax); y++) {
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (int e = 0; e < nv; e++) {
                int[] a = h[e], b = h[(e + 1) % nv];
                if (a[1] == b[1]) { if (a[1] == y) { lo = Math.min(lo, Math.min(a[0], b[0])); hi = Math.max(hi, Math.max(a[0], b[0])); } continue; }
                if (y < Math.min(a[1], b[1]) || y > Math.max(a[1], b[1])) continue;
                double x = a[0] + (b[0] - a[0]) * (y - a[1]) / (double) (b[1] - a[1]);
                lo = Math.min(lo, x); hi = Math.max(hi, x);
            }
            if (lo > hi) continue;
            int x0 = Math.max(0, (int) Math.ceil(lo - 0.01)), x1 = Math.min(nx - 1, (int) Math.floor(hi + 0.01));
            for (int x = x0; x <= x1; x++) hull[y * nx + x] = 1;
        }
    }

    /**
     * Heart isolation for cardiac CT angiography: keeps the contrast-filled heart and great vessels (the largest
     * blood-pool component) and the tissue within 25 mm of it between the lungs (myocardium, coronary arteries,
     * epicardial fat), and returns everything else to hide: chest wall, spine, ribs, lungs, and pulmonary vessels
     * inside the lungs. Returned as a list so the caller can apply it as one undoable edit.
     */
    static IntList isolateHeart(Vol3D v, Progress prog) {
        byte[] L = v.labels;
        int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        if (prog != null) prog.update("Finding pulmonary vessels", 10);
        // 1. Vessels surrounded by lung in their slice are pulmonary vessels
        java.util.BitSet pulm = new java.util.BitSet(n);
        int r = Math.max(2, (int) Math.round(5 / v.sx));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
            int x = (k * ny + j) * nx + i;
            int c = L[x] & 0x7F;
            if ((L[x] & REMOVED) != 0 || (c != VESSEL && c != CALCIUM)) continue;
            int lung = 0;
            for (int[] d : dirs) {
                int ii = i + d[0] * r, jj = j + d[1] * r;
                if (ii < 0 || jj < 0 || ii >= nx || jj >= ny) continue;
                if ((L[(k * ny + jj) * nx + ii] & 0x7F) == LUNG) lung++;
            }
            if (lung >= 5) pulm.set(x);
        }
        if (prog != null) prog.update("Finding the heart", 30);
        // 2. Largest blood-pool component, not counting pulmonary vessels
        java.util.BitSet seen = new java.util.BitSet(n), pool = new java.util.BitSet(n);
        IntQueue q = new IntQueue(1 << 14);
        IntList cur = new IntList(1 << 12), best = new IntList(4);
        for (int s0 = 0; s0 < n; s0++) {
            if (seen.get(s0) || !isPool(L, s0) || pulm.get(s0)) continue;
            cur = new IntList(1 << 12);
            seen.set(s0); q.add(s0);
            while (!q.isEmpty()) {
                int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                cur.add(x);
                int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
                for (int y : nb) if (y >= 0 && !seen.get(y) && isPool(L, y) && !pulm.get(y)) { seen.set(y); q.add(y); }
            }
            if (cur.size > best.size) best = cur;
        }
        IntList remove = new IntList(1 << 14);
        if (best.size == 0) return remove;
        for (int c = 0; c < best.size; c++) pool.set(best.a[c]);
        if (prog != null) prog.update("Measuring distance from the heart", 55);
        // 3. Distance (in steps) from the blood pool through tissue that isn't lung or bone
        double step = Math.min(v.sx, Math.min(v.sy, v.sz));
        int maxSteps = (int) Math.min(250, Math.round(25 / step));
        byte[] dist = new byte[n];
        java.util.Arrays.fill(dist, (byte) 255);
        for (int c = 0; c < best.size; c++) { dist[best.a[c]] = 0; q.add(best.a[c]); }
        while (!q.isEmpty()) {
            int x = q.poll(), dx = dist[x] & 255;
            if (dx >= maxSteps) continue;
            int i = x % nx, j = (x / nx) % ny, k = x / sxy;
            int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
            for (int y : nb) {
                if (y < 0 || (dist[y] & 255) <= dx + 1) continue;
                int c = L[y] & 0x7F;
                if (c == BG || c == LUNG || c == BONE || pulm.get(y)) continue;
                dist[y] = (byte) (dx + 1);
                q.add(y);
            }
        }
        if (prog != null) prog.update("Separating the chest wall", 75);
        // 4. Region between the lungs: convex hull of lung tissue in each slice
        byte[] hull = new byte[sxy];
        int nearSteps = (int) Math.round(15 / step);
        for (int k = 0; k < nz; k++) {
            boolean hasHull = sliceHull(L, nx, ny, k, hull);
            for (int x2 = 0; x2 < sxy; x2++) {
                int x = k * sxy + x2;
                int c = L[x] & 0x7F;
                if (c == BG || (L[x] & REMOVED) != 0) continue;
                if (pool.get(x)) continue;
                int d = dist[x] & 255;
                boolean keep = d <= maxSteps && (hasHull ? hull[x2] != 0 : d <= nearSteps) && c != LUNG && c != BONE && !pulm.get(x);
                if (!keep) remove.add(x);
            }
        }
        if (prog != null) prog.update("Done", 100);
        return remove;
    }

    static boolean isPool(byte[] L, int x) { int c = L[x] & 0x7F; return (L[x] & REMOVED) == 0 && (c == VESSEL || c == CALCIUM); }

    /** Fills 'hull' with the convex hull of lung voxels in slice k. False if the slice has too little lung. */
    static boolean sliceHull(byte[] L, int nx, int ny, int k, byte[] hull) {
        java.util.Arrays.fill(hull, (byte) 0);
        List<int[]> pts = new ArrayList<>();
        int off = k * nx * ny, count = 0;
        for (int j = 0; j < ny; j++) {
            int lo = -1, hi = -1;
            for (int i = 0; i < nx; i++) if ((L[off + j * nx + i] & 0x7F) == LUNG) { count++; if (lo < 0) lo = i; hi = i; }
            if (lo >= 0) { pts.add(new int[]{lo, j}); if (hi != lo) pts.add(new int[]{hi, j}); }
        }
        if (count < 200 || pts.size() < 3) return false;
        fillHull(pts, nx, ny, hull);
        return true;
    }

    static long cross(int[] o, int[] a, int[] b) { return (long) (a[0] - o[0]) * (b[1] - o[1]) - (long) (a[1] - o[1]) * (b[0] - o[0]); }

    // ---------------- manual editing ----------------
    /** One undoable change: the voxels touched and their previous labels. */
    static final class Edit {
        final String what;
        final int[] idx;
        final byte[] old;
        Edit(String what, int[] idx, byte[] old) { this.what = what; this.idx = idx; this.old = old; }
        long bytes() { return idx.length * 5L; }
    }

    /**
     * With contrast, a calcification worth showing is in a vessel wall. Small dense specks elsewhere (rib and vertebral
     * edges, costal cartilage) go to bone, so "Vessels only" shows no bone fragments.
     */
    static void calciumNearVessels(Vol3D v, IntQueue q) {
        byte[] L = v.labels;
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny, n = v.n();
        int reach = Math.max(1, (int) Math.ceil(3.0 / Math.min(v.sx, Math.min(v.sy, v.sz))));
        byte[] d = new byte[n];
        java.util.Arrays.fill(d, (byte) 127);
        while (!q.isEmpty()) q.poll();
        for (int x = 0; x < n; x++) if (L[x] == VESSEL) { d[x] = 0; q.add(x); }
        while (!q.isEmpty()) {
            int x = q.poll(), dd = d[x] + 1;
            if (dd > reach) continue;
            int i = x % nx, j = (x / nx) % ny, k = x / sxy;
            if (i > 0 && d[x - 1] > dd) { d[x - 1] = (byte) dd; q.add(x - 1); }
            if (i < nx - 1 && d[x + 1] > dd) { d[x + 1] = (byte) dd; q.add(x + 1); }
            if (j > 0 && d[x - nx] > dd) { d[x - nx] = (byte) dd; q.add(x - nx); }
            if (j < ny - 1 && d[x + nx] > dd) { d[x + nx] = (byte) dd; q.add(x + nx); }
            if (k > 0 && d[x - sxy] > dd) { d[x - sxy] = (byte) dd; q.add(x - sxy); }
            if (k < nz - 1 && d[x + sxy] > dd) { d[x + sxy] = (byte) dd; q.add(x + sxy); }
        }
        for (int x = 0; x < n; x++) if (L[x] == CALCIUM && d[x] > reach) L[x] = BONE;
    }

    static void undo(Vol3D v, Edit e) { for (int c = 0; c < e.idx.length; c++) v.labels[e.idx[c]] = e.old[c]; v.edits++; }

    static Edit set(Vol3D v, String what, IntList idx, boolean remove, int cls) {
        int[] a = java.util.Arrays.copyOf(idx.a, idx.size);
        byte[] old = new byte[a.length];
        for (int c = 0; c < a.length; c++) {
            int x = a[c];
            old[c] = v.labels[x];
            v.labels[x] = (byte) (remove ? (v.labels[x] | REMOVED) : ((v.labels[x] & REMOVED) | cls));
        }
        v.edits++;
        return new Edit(what, a, old);
    }

    /** Connected voxels (6-neighbour) of the same visible class as the seed. */
    static IntList component(Vol3D v, int seed) {
        IntList out = new IntList(1 << 12);
        if (seed < 0 || (v.labels[seed] & REMOVED) != 0) return out;
        int cls = v.labels[seed], nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny;
        java.util.BitSet seen = new java.util.BitSet(v.n());
        IntQueue q = new IntQueue(1 << 14);
        q.add(seed); seen.set(seed);
        while (!q.isEmpty()) {
            int x = q.poll();
            out.add(x);
            int i = x % nx, j = (x / nx) % ny, k = x / sxy;
            int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < nz - 1 ? x + sxy : -1};
            for (int y : nb) if (y >= 0 && !seen.get(y) && v.labels[y] == cls) { seen.set(y); q.add(y); }
        }
        return out;
    }

    /** Everything of the component's class except the component itself (for "show only this"). */
    static IntList othersOfClass(Vol3D v, IntList comp, int cls) {
        java.util.BitSet in = new java.util.BitSet(v.n());
        for (int c = 0; c < comp.size; c++) in.set(comp.a[c]);
        IntList out = new IntList(1 << 12);
        for (int x = 0; x < v.n(); x++) if (v.labels[x] == cls && !in.get(x)) out.add(x);
        return out;
    }

    /** Voxels whose centre projects inside (or outside) a screen polygon, for the scalpel. */
    static IntList cut(final Vol3D v, final VrtState.Camera cam, final float[] poly, final int w, final int h, final boolean inside) {
        final IntList[] parts = new IntList[v.nz];
        final double[] half = v.half();
        Volume.parallelRows(v.nz, new Volume.RowTask() {
            public void rows(int k0, int k1) {
                float[] s = new float[2];
                for (int k = k0; k < k1; k++) {
                    IntList l = new IntList(256);
                    double z = ((k + 0.5) / v.nz) * 2 * half[2] - half[2];
                    for (int j = 0; j < v.ny; j++) {
                        double y = ((j + 0.5) / v.ny) * 2 * half[1] - half[1];
                        int base = (k * v.ny + j) * v.nx;
                        for (int i = 0; i < v.nx; i++) {
                            int x = base + i;
                            int lab = v.labels[x];
                            if ((lab & REMOVED) != 0 || lab == BG) continue;
                            double xx = ((i + 0.5) / v.nx) * 2 * half[0] - half[0];
                            cam.toScreen(xx, y, z, w, h, s);
                            if (pointInPolygon(s[0], s[1], poly) == inside) l.add(x);
                        }
                    }
                    parts[k] = l;
                }
            }
        });
        IntList all = new IntList(1 << 12);
        for (IntList l : parts) if (l != null) for (int c = 0; c < l.size; c++) all.add(l.a[c]);
        return all;
    }

    static boolean pointInPolygon(float x, float y, float[] p) {
        boolean in = false;
        int n = p.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float xi = p[2 * i], yi = p[2 * i + 1], xj = p[2 * j], yj = p[2 * j + 1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi + 1e-12f) + xi) in = !in;
        }
        return in;
    }

    // ---------------- MR: head, brain, and vessels ----------------
    /** Masks found in an MR volume: the head (or body) outline and, in a head scan, the brain inside the skull. */
    static final class MrMasks {
        byte[] head;        // 1 = inside the outline (the largest bright object, its holes filled)
        byte[] brain;       // 1 = inside the skull (brain and the fluid round it), or null when no brain was found
        double headMl, brainMl;
    }


    /**
     * The objects brighter than {@code t}: the largest 6-connected one and any other at least 15% of its size (a head
     * whose scalp and brain don't touch). Noise specks, a frame drawn round the image, and markers are left out.
     */
    static byte[] mrObjects(Vol3D v, double t) {
        short[] H = v.hu;
        int n = v.n();
        byte[] m = new byte[n];                       // 2 while measuring, then 1 for the objects kept
        IntQueue q = new IntQueue(1 << 16);
        IntList seeds = new IntList(64), sizes = new IntList(64);
        int bestSize = 0;
        for (int s = 0; s < n; s++) {
            if (H[s] <= t || m[s] != 0) continue;
            int size = flood(v, m, s, (byte) 2, q, null, t, null, 0);
            seeds.add(s); sizes.add(size);
            bestSize = Math.max(bestSize, size);
        }
        java.util.Arrays.fill(m, (byte) 0);
        for (int c = 0; c < seeds.size; c++) if (sizes.a[c] >= bestSize * 0.15) flood(v, m, seeds.a[c], (byte) 1, q, null, t, null, 0);
        return m;
    }

    /**
     * 6-connected flood from {@code seed} over unmarked voxels, marking them {@code mark}: voxels brighter than {@code t}
     * when {@code depth} is null, else voxels with depth above {@code r}. Counts the voxels within {@code gap} of the skin
     * into near[0] when {@code skin} is given. Returns the size.
     */
    static int flood(Vol3D v, byte[] m, int seed, byte mark, IntQueue q, byte[] depth, double t, byte[] skin, int gap, long... near) {
        short[] H = v.hu;
        int nx = v.nx, ny = v.ny, nz = v.nz, sxy = nx * ny, size = 0;
        int r = (int) t;
        m[seed] = mark; q.add(seed);
        while (!q.isEmpty()) {
            int x = q.poll(); size++;
            if (skin != null && skin[x] <= gap) near[0]++;
            int i = x % nx, j = (x / nx) % ny, k = x / sxy;
            for (int d = 0; d < 6; d++) {
                int y;
                if (d == 0) { if (i == 0) continue; y = x - 1; }
                else if (d == 1) { if (i == nx - 1) continue; y = x + 1; }
                else if (d == 2) { if (j == 0) continue; y = x - nx; }
                else if (d == 3) { if (j == ny - 1) continue; y = x + nx; }
                else if (d == 4) { if (k == 0) continue; y = x - sxy; }
                else { if (k == nz - 1) continue; y = x + sxy; }
                if (m[y] != 0 || (depth == null ? H[y] <= t : depth[y] <= r)) continue;
                m[y] = mark; q.add(y);
            }
        }
        return size;
    }

    /**
     * Inside the outline, slice by slice: the convex hull of the objects in each axial slice. The skull's dark bone is
     * open to the volume's bottom face in 3D and to the ear canals and nose within a slice, but always inside the hull.
     */
    static byte[] mrOutline(Vol3D v, byte[] objects) {
        int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        byte[] out = new byte[n], hull = new byte[sxy];
        java.util.BitSet set = new java.util.BitSet(sxy);
        for (int k = 0; k < nz; k++) {
            set.clear();
            for (int x = 0; x < sxy; x++) if (objects[k * sxy + x] != 0) set.set(x);
            if (!hullOf(set, 0, nx, ny, hull)) { for (int x = 0; x < sxy; x++) out[k * sxy + x] = objects[k * sxy + x]; continue; }
            for (int x = 0; x < sxy; x++) out[k * sxy + x] = (byte) (hull[x] | objects[k * sxy + x]);
        }
        return out;
    }

    /** Marks with 1 everything that can't be reached from the volume's faces without crossing the mask. */
    static byte[] fillHoles(Vol3D v, byte[] m) {
        int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        byte[] out = new byte[n];                      // 2 = outside
        IntQueue q = new IntQueue(1 << 16);
        for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
            if (i != 0 && j != 0 && k != 0 && i != nx - 1 && j != ny - 1 && k != nz - 1) continue;
            int x = (k * ny + j) * nx + i;
            if (m[x] == 0 && out[x] == 0) { out[x] = 2; q.add(x); }
        }
        while (!q.isEmpty()) {
            int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
            if (i > 0 && m[x - 1] == 0 && out[x - 1] == 0) { out[x - 1] = 2; q.add(x - 1); }
            if (i < nx - 1 && m[x + 1] == 0 && out[x + 1] == 0) { out[x + 1] = 2; q.add(x + 1); }
            if (j > 0 && m[x - nx] == 0 && out[x - nx] == 0) { out[x - nx] = 2; q.add(x - nx); }
            if (j < ny - 1 && m[x + nx] == 0 && out[x + nx] == 0) { out[x + nx] = 2; q.add(x + nx); }
            if (k > 0 && m[x - sxy] == 0 && out[x - sxy] == 0) { out[x - sxy] = 2; q.add(x - sxy); }
            if (k < nz - 1 && m[x + sxy] == 0 && out[x + sxy] == 0) { out[x + sxy] = 2; q.add(x + sxy); }
        }
        for (int x = 0; x < n; x++) out[x] = (byte) (out[x] == 2 ? 0 : 1);
        return out;
    }

    /**
     * MR thresholds beyond the intensity bands. A head scan whose brain can be found gets vessels only inside the
     * skull, from voxels far above the brain's own range (the upper quartile plus the interquartile range): contrast-
     * filled vessels and sinuses on a post-gadolinium T1, inflowing blood on a time-of-flight angiogram. When more than
     * 4% of the brain lies that far up it is fluid (CSF on T2), not vessels, and the vessel class stays empty. An image of
     * nothing but thin bright structures (an angiogram with its background removed) is all vessel. Anything else keeps
     * the plain bands.
     */
    static void mrEstimate(Vol3D v, Params p) {
        int n = v.n();
        p.mrObjects = mrObjects(v, p.air);
        p.mrThin = mrThin(v, p.mrObjects);
        p.mrBrain = null;
        if (p.mrThin) {
            p.vessel = p.air;
            p.summary = String.format("Thin bright structures only (an angiogram): vessels above %.0f", p.vessel);
            return;
        }
        double[] ml = new double[2];
        p.mrBrain = mrBrain(v, p.mrObjects, mrOutline(v, p.mrObjects), p.air, ml);
        if (p.mrBrain == null) return;
        int lo = v.huMin, span = Math.max(1, v.huMax - lo + 1), bins = 1024;
        long[] h = new long[bins];
        long cnt = 0;
        for (int x = 0; x < n; x++) if (p.mrBrain[x] != 0 && v.hu[x] > p.air) { h[(int) ((v.hu[x] - lo) * (long) bins / span)]++; cnt++; }
        double q25 = quantile(h, cnt, 0.25, lo, span), q75 = quantile(h, cnt, 0.75, lo, span);
        double thr = q75 + (q75 - q25);
        long above = 0;
        for (int x = 0; x < n; x++) if (p.mrBrain[x] != 0 && v.hu[x] > thr) above++;
        double share = above / (double) Math.max(1, cnt);
        if (DEBUG) System.out.println(String.format("    MR brain %.0f mL of %.0f mL; quartiles %.0f..%.0f, vessels above %.0f: %.2f%%", ml[1], ml[0], q25, q75, thr, share * 100));
        if (share > 0.04 || share < 0.003) {
            p.vessel = v.huMax;
            p.summary = String.format("Brain found inside the skull (%.0f mL), scalp and face separated. No bright vessels (tissue above %.0f).", ml[1], p.air);
        } else {
            p.vessel = thr;
            p.summary = String.format("Brain found inside the skull (%.0f mL), scalp and face separated. Vessels inside the skull above %.0f.", ml[1], thr);
        }
    }

    static double quantile(long[] h, long cnt, double q, int lo, int span) {
        long acc = 0;
        for (int b = 0; b < h.length; b++) { acc += h[b]; if (acc >= q * cnt) return lo + (b + 0.5) * span / h.length; }
        return lo + span;
    }

    /** True when the bright objects are thin structures only: under 150 mL in all, and under 5% of them 3 mm or more from their edge. */
    static boolean mrThin(Vol3D v, byte[] objects) {
        int n = v.n();
        long cnt = 0;
        for (int x = 0; x < n; x++) if (objects[x] != 0) cnt++;
        if (cnt == 0 || cnt * v.sx * v.sy * v.sz > 150_000) return false;
        byte[] d = distance(v, objects, false);
        int deep = Math.max(2, (int) Math.round(3 / Math.cbrt(v.sx * v.sy * v.sz)));
        long thick = 0;
        for (int x = 0; x < n; x++) if (objects[x] != 0 && d[x] >= deep) thick++;
        return thick < cnt * 0.05;
    }

    /**
     * MR separation when estimate() found a brain or an angiogram (false otherwise: the plain bands apply). In a head:
     * tissue inside the skull is organ (the brain) or vessel, tissue outside it is skin (scalp, face, neck), and what
     * isn't part of the head (noise, a frame round the image) is background. In an angiogram every bright voxel above
     * the vessel threshold is vessel.
     */
    static boolean mrSegment(Vol3D v, Params p) {
        int n = v.n();
        byte[] L = v.labels;
        short[] H = v.hu;
        byte[] obj = p.mrObjects, brain = p.mrBrain;
        if (obj == null || obj.length != n || (brain != null && brain.length != n)) {
            obj = mrObjects(v, p.air);
            p.mrThin = mrThin(v, obj);
            brain = p.mrThin ? null : mrBrain(v, obj, mrOutline(v, obj), p.air, null);
        }
        p.mrObjects = p.mrBrain = null;               // not kept with the view: they cost two bytes a voxel
        if (p.mrThin) {
            // Every bright fragment counts here (a short gap in a vessel leaves its pieces apart); dropSpecks() removes noise.
            for (int x = 0; x < n; x++) L[x] = (byte) (H[x] <= p.air ? BG : H[x] > p.vessel ? VESSEL : ORGAN);
            return true;
        }
        if (brain == null) return false;
        for (int x = 0; x < n; x++) {
            if (brain[x] != 0) L[x] = (byte) (H[x] <= p.air ? BG : H[x] > p.vessel ? VESSEL : ORGAN);
            else L[x] = (byte) (obj[x] != 0 ? SKIN : BG);
        }
        return true;
    }

    /** City-block distance in voxels (capped at 120) from the voxels where {@code from[x] == 0}; the volume's faces count as such voxels when {@code faces}. */
    static byte[] distance(Vol3D v, byte[] from, boolean faces) {
        int nx = v.nx, ny = v.ny, nz = v.nz, n = v.n(), sxy = nx * ny;
        byte[] d = new byte[n];
        java.util.Arrays.fill(d, (byte) 121);
        IntQueue q = new IntQueue(1 << 16);
        for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
            int x = (k * ny + j) * nx + i;
            if (from[x] == 0) { d[x] = 0; q.add(x); }
            else if (faces && (i == 0 || j == 0 || k == 0 || i == nx - 1 || j == ny - 1 || k == nz - 1)) { d[x] = 1; q.add(x); }
        }
        while (!q.isEmpty()) {
            int x = q.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy, dn = d[x] + 1;
            if (dn > 120) continue;
            if (i > 0 && d[x - 1] > dn) { d[x - 1] = (byte) dn; q.add(x - 1); }
            if (i < nx - 1 && d[x + 1] > dn) { d[x + 1] = (byte) dn; q.add(x + 1); }
            if (j > 0 && d[x - nx] > dn) { d[x - nx] = (byte) dn; q.add(x - nx); }
            if (j < ny - 1 && d[x + nx] > dn) { d[x + nx] = (byte) dn; q.add(x + nx); }
            if (k > 0 && d[x - sxy] > dn) { d[x - sxy] = (byte) dn; q.add(x - sxy); }
            if (k < nz - 1 && d[x + sxy] > dn) { d[x + sxy] = (byte) dn; q.add(x + sxy); }
        }
        return d;
    }

    /**
     * The brain inside the skull. On every MR sequence the skull and dura are dark, so the tissue inside them comes
     * apart from the scalp and face when it is eroded by a few millimetres. The smallest erosion that leaves a large
     * piece clear of the skin (with a gap round it of at least the erosion depth plus 3 mm) wins; the piece is grown back
     * through the tissue and its holes (ventricles) are filled. A piece counts as a brain when it is at least 250 mL and
     * a tenth of the outline, which rules out the marrow of a femur or a vertebra in limb, spine, and body scans.
     */
    static byte[] mrBrain(Vol3D v, byte[] objects, byte[] head, double tTissue, double[] mlOut) {
        int nx = v.nx, ny = v.ny, n = v.n(), sxy = nx * ny;
        double s = Math.cbrt(v.sx * v.sy * v.sz), voxMl = v.sx * v.sy * v.sz / 1000.0;
        byte[] tissue = new byte[n];
        long headN = 0;
        for (int x = 0; x < n; x++) { if (head[x] != 0) headN++; if (objects[x] != 0) tissue[x] = 1; }
        byte[] depth = distance(v, tissue, true);      // erosion depth
        byte[] skin = distance(v, head, false);        // distance from the air outside (not from the volume's cut faces)
        byte[] seen = new byte[n];
        IntQueue q = new IntQueue(1 << 16);
        int last = 0;
        for (double mm : new double[]{1.5, 2.5, 3.5, 5, 7, 9}) {
            int r = Math.max(1, (int) Math.round(mm / s));
            if (r <= last) continue;
            last = r;
            int gap = r + (int) Math.ceil(3 / s);
            java.util.Arrays.fill(seen, (byte) 0);
            int pick = -1;
            long pickSize = 0;
            for (int st = 0; st < n; st++) {
                if (depth[st] <= r || seen[st] != 0) continue;
                long[] near = {0};
                int size = flood(v, seen, st, (byte) 1, q, depth, r, skin, gap, near);
                boolean clear = near[0] <= size / 500;
                if (DEBUG && size * voxMl > 20) System.out.printf("     r=%d piece %.0f mL, near skin %d, clear=%b%n", r, size * voxMl, near[0], clear);
                if (clear && size > pickSize) { pickSize = size; pick = st; }
            }
            if (pick < 0 || pickSize * voxMl < 120 || pickSize < headN / 25) continue;
            // Grow back through the tissue, never climbing to a voxel deeper than the one it came from: the thin crowns
            // of the gyri come back, but growth that crosses a narrow bridge into the scalp stops at the bridge.
            byte[] b = seen;
            java.util.Arrays.fill(b, (byte) 0);
            flood(v, b, pick, (byte) 1, q, depth, r, null, 0);
            IntQueue fr = new IntQueue(1 << 16);
            for (int x = 0; x < n; x++) if (b[x] != 0) fr.add(x);
            int layers = r + (int) Math.ceil(10 / s);
            for (int layer = 0; layer < layers && !fr.isEmpty(); layer++) {
                IntQueue next = new IntQueue(1 << 14);
                while (!fr.isEmpty()) {
                    int x = fr.poll(), i = x % nx, j = (x / nx) % ny, k = x / sxy;
                    int[] nb = {i > 0 ? x - 1 : -1, i < nx - 1 ? x + 1 : -1, j > 0 ? x - nx : -1, j < ny - 1 ? x + nx : -1, k > 0 ? x - sxy : -1, k < v.nz - 1 ? x + sxy : -1};
                    for (int y : nb) if (y >= 0 && b[y] == 0 && tissue[y] != 0 && depth[y] <= depth[x]) { b[y] = 1; next.add(y); }
                }
                fr = next;
            }
            b = fillHoles(v, b);
            long bn = 0; for (int x = 0; x < n; x++) if (b[x] != 0) bn++;
            if (DEBUG) System.out.printf("     brain at r=%d: %.0f mL of %.0f mL outline%n", r, bn * voxMl, headN * voxMl);
            if (bn * voxMl < 250 || bn < headN / 10) continue;
            if (mlOut != null) { mlOut[0] = headN * voxMl; mlOut[1] = bn * voxMl; }
            return b;
        }
        if (mlOut != null) { mlOut[0] = headN * voxMl; mlOut[1] = 0; }
        return null;
    }

    // ---------------- small collections without boxing ----------------
    static final class IntList {
        int[] a; int size;
        IntList(int cap) { a = new int[Math.max(4, cap)]; }
        void add(int x) { if (size == a.length) a = java.util.Arrays.copyOf(a, a.length * 2); a[size++] = x; }
        void clear() { size = 0; }
    }

    /** FIFO ring buffer that only grows to the size of the flood-fill frontier. */
    static final class IntQueue {
        int[] a; int head, tail, count;
        IntQueue(int cap) { a = new int[cap]; }
        boolean isEmpty() { return count == 0; }
        void add(int x) {
            if (count == a.length) {
                int[] b = new int[a.length * 2];
                for (int i = 0; i < count; i++) b[i] = a[(head + i) % a.length];
                a = b; head = 0; tail = count;
            }
            a[tail] = x; tail = (tail + 1) % a.length; count++;
        }
        int poll() { int x = a[head]; head = (head + 1) % a.length; count--; return x; }
    }

    static int classCount(Vol3D v, int cls) { int c = 0; for (byte b : v.labels) if (b == cls) c++; return c; }
}
