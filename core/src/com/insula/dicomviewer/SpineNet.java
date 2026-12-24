/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * Vertebra recognition on CT with a small neural network (assistive, not validated). It was trained on public CT scans
 * with expert labels (VerSe, CC BY-SA 4.0; see THIRD_PARTY_NOTICES.md) by tools/spine-net/spine_net.py, whose layers
 * the code here repeats in plain Java. On a 3 mm grid it gives a map of vertebra centres, and for every 6 mm voxel how
 * likely each level is, from what the vertebra and its surroundings look like.
 */
final class SpineNet {
    /** A CT averaged onto a 3 mm grid along the patient axes: x to the left, y to the back, z to the head. */
    static final class Grid {
        final int nx, ny, nz;
        final double s;
        final double[] origin;      // patient position of voxel (0,0,0)'s centre
        final short[] hu;

        Grid(int nx, int ny, int nz, double s, double[] origin, short[] hu) { this.nx = nx; this.ny = ny; this.nz = nz; this.s = s; this.origin = origin; this.hu = hu; }
    }

    static final double STEP = 3;

    private SpineNet() { }

    /** Averages a series onto the 3 mm grid: each voxel is the mean of eight trilinear samples inside it. */
    static Grid grid(final Volume v) {
        double[] lo = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE}, hi = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (double[] p : v.corners()) for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], p[a]); hi[a] = Math.max(hi[a], p[a]); }
        final double s = STEP, h = s / 4;
        final int nx = Math.max(1, (int) Math.ceil((hi[0] - lo[0]) / s)), ny = Math.max(1, (int) Math.ceil((hi[1] - lo[1]) / s)), nz = Math.max(1, (int) Math.ceil((hi[2] - lo[2]) / s));
        final double[] org = new double[3];
        int[] n = {nx, ny, nz};
        for (int a = 0; a < 3; a++) org[a] = (lo[a] + hi[a]) / 2 - (n[a] - 1) * s / 2;
        final short[] out = new short[nx * ny * nz];
        final double[] ex = v.dirVoxel(new double[]{s, 0, 0});
        Volume.parallelRows(nz, new Volume.RowTask() {
            public void rows(int k0, int k1) {
                float[] acc = new float[nx];
                for (int k = k0; k < k1; k++) for (int j = 0; j < ny; j++) {
                    java.util.Arrays.fill(acc, 0);
                    for (int q = 0; q < 8; q++) {
                        double[] p = v.toVoxel(new double[]{org[0] + ((q & 1) == 0 ? -h : h), org[1] + j * s + ((q & 2) == 0 ? -h : h), org[2] + k * s + ((q & 4) == 0 ? -h : h)});
                        for (int i = 0; i < nx; i++) acc[i] += Math.max(-1024, Math.min(3071, v.tri(p[0] + i * ex[0], p[1] + i * ex[1], p[2] + i * ex[2])));
                    }
                    int base = (k * ny + j) * nx;
                    for (int i = 0; i < nx; i++) out[base + i] = (short) Math.round(acc[i] / 8);
                }
            }
        });
        return new Grid(nx, ny, nz, s, org, out);
    }

    // ---------------- the network ----------------
    /** Level classes in the network's order: C1-C7, T1-T12, L1-L6, T13. */
    static final int CLASSES = 26;

    /**
     * Channels of a feature map, one array per channel and slice. Two empty voxels surround each slice in the plane, so a
     * kernel can run over the edge.
     */
    static final class Map {
        static final int PAD = 2;
        final int c, nx, ny, nz, row, size;
        final float[][][] d;
        Map(int c, int nx, int ny, int nz) { this.c = c; this.nx = nx; this.ny = ny; this.nz = nz; row = nx + 2 * PAD; size = row * (ny + 2 * PAD); d = new float[c][nz][size]; }
        int at(int j) { return (j + PAD) * row + PAD; }
    }

    /** One convolution, its batch norm folded in. */
    static final class Layer {
        int out, in, k;
        float[] bias;
        float[][] w;      // [out][in * k * k * k], z slowest
    }

    static final String[] ORDER = {"e1", "r1", "e2", "r2", "e3", "r3", "q3", "e4", "r4", "u3", "d3", "u2", "d2", "u1", "d1", "heat", "id2", "id1"};
    private static java.util.Map<String, Layer> net;

    /** The weights that come with the app (core/res/spine_net.bin, written by spine_net.py export). */
    static synchronized java.util.Map<String, Layer> weights() throws Exception {
        if (net != null) return net;
        String file = System.getProperty("spine.net");             // tests can try other weights
        java.io.InputStream in = file != null ? new java.io.FileInputStream(file) : SpineNet.class.getResourceAsStream("/spine_net.bin");
        if (in == null) throw new Exception("The vertebra network is missing from this build.");
        java.util.Map<String, Layer> m = new java.util.HashMap<>();
        java.io.DataInputStream di = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.util.zip.GZIPInputStream(in), 1 << 16));
        try {
            if (di.readInt() != 0x49534E31 || di.readInt() != ORDER.length) throw new Exception("The vertebra network can't be read.");
            for (String name : ORDER) {
                Layer l = new Layer();
                l.out = di.readInt(); l.in = di.readInt(); l.k = di.readInt();
                l.bias = new float[l.out];
                l.w = new float[l.out][l.in * l.k * l.k * l.k];
                byte[] b = new byte[l.in * l.k * l.k * l.k];
                for (int o = 0; o < l.out; o++) {
                    l.bias[o] = di.readFloat();
                    float sc = di.readFloat();
                    di.readFully(b);
                    for (int i = 0; i < b.length; i++) l.w[o][i] = sc * b[i];
                }
                m.put(name, l);
            }
        } finally { di.close(); }
        return net = m;
    }

    /**
     * Convolution with stride 1 or 2 and zeros outside, then the ReLU if asked. For every output slice, the input is
     * copied once for each step of the kernel, moved by that step; an output channel is then a weighted sum of these
     * copies, eight at a time, in the one form of loop that Java compilers turn into vector instructions.
     */
    static Map conv(final Map a, final Layer l, final int st, final boolean relu) {
        final Map r = new Map(l.out, (a.nx + st - 1) / st, (a.ny + st - 1) / st, (a.nz + st - 1) / st);
        final int h = l.k / 2, terms = l.in * l.k * l.k * l.k;
        final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
        java.util.List<java.util.concurrent.Callable<Void>> tasks = new java.util.ArrayList<>();
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors());
        for (int t = 0; t < threads; t++) tasks.add(new java.util.concurrent.Callable<Void>() {
            public Void call() {
                float[][] p = new float[8][r.size];
                int[] at = new int[8];
                for (int k; (k = next.getAndIncrement()) < r.nz; ) {
                    for (int o = 0; o < r.c; o++) java.util.Arrays.fill(r.d[o][k], l.bias[o]);
                    int n = 0;
                    for (int t = 0; t < terms; t++) {
                        int di = t % l.k - h, dj = t / l.k % l.k - h, kz = k * st + t / (l.k * l.k) % l.k - h, c = t / (l.k * l.k * l.k);
                        if (kz >= 0 && kz < a.nz) { moved(a, a.d[c][kz], dj, di, st, r, p[n]); at[n++] = t; }
                        if (n < 8 && (t < terms - 1 || n == 0)) continue;
                        for (int q = n; q < 8; q++) { java.util.Arrays.fill(p[q], 0); at[q] = at[0]; }
                        for (int o = 0; o < r.c; o++) {
                            float[] w = l.w[o];
                            sum8(r.d[o][k], p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7], w[at[0]], w[at[1]], w[at[2]], w[at[3]], w[at[4]], w[at[5]], w[at[6]], w[at[7]]);
                        }
                        n = 0;
                    }
                    for (int o = 0; o < r.c; o++) {
                        float[] out = r.d[o][k];
                        if (relu) for (int i = 0; i < out.length; i++) out[i] = Math.max(0f, out[i]);
                        java.util.Arrays.fill(out, 0, r.at(0), 0);
                        for (int j = 0; j < r.ny; j++) java.util.Arrays.fill(out, r.at(j) + r.nx, Math.min(out.length, r.at(j + 1)), 0);
                        java.util.Arrays.fill(out, r.at(r.ny - 1) + r.nx, out.length, 0);
                    }
                }
                return null;
            }
        });
        all(tasks);
        return r;
    }

    /** The slice src moved by (dj, di) and, for stride 2, thinned out, in the layout of map r. */
    private static void moved(Map a, float[] src, int dj, int di, int st, Map r, float[] to) {
        if (st == 1) {
            int f = dj * a.row + di, m = Map.PAD * a.row;
            System.arraycopy(src, m + f, to, m, a.size - 2 * m);
            return;
        }
        for (int j = 0; j < r.ny; j++) {
            int f = (j * st + dj + Map.PAD) * a.row + Map.PAD + di, t = r.at(j);
            if (f + (r.nx - 1) * st >= src.length || j * st + dj >= a.ny + Map.PAD) { java.util.Arrays.fill(to, t, t + r.nx, 0); continue; }
            for (int i = 0; i < r.nx; i++) to[t + i] = src[f + i * st];
        }
    }

    private static void sum8(float[] o, float[] a, float[] b, float[] c, float[] d, float[] e, float[] f, float[] g, float[] h,
                             float wa, float wb, float wc, float wd, float we, float wf, float wg, float wh) {
        for (int i = 0; i < o.length; i++) o[i] += wa * a[i] + wb * b[i] + wc * c[i] + wd * d[i] + we * e[i] + wf * f[i] + wg * g[i] + wh * h[i];
    }

    static void all(java.util.List<java.util.concurrent.Callable<Void>> tasks) {
        try { for (java.util.concurrent.Future<Void> f : Volume.POOL.invokeAll(tasks)) f.get(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
        catch (java.util.concurrent.ExecutionException e) { if (e.getCause() instanceof OutOfMemoryError) throw (OutOfMemoryError) e.getCause(); throw new IllegalStateException(e.getCause()); }
    }

    /** a += b, voxel by voxel. */
    static Map add(Map a, Map b) {
        for (int c = 0; c < a.c; c++) for (int k = 0; k < a.nz; k++) { float[] x = a.d[c][k], y = b.d[c][k]; for (int i = 0; i < x.length; i++) x[i] += y[i]; }
        return a;
    }

    /** a += b doubled in size (each voxel eight times). */
    static Map addUp(Map a, Map b) {
        for (int c = 0; c < a.c; c++) for (int k = 0; k < a.nz; k++) {
            float[] x = a.d[c][k], y = b.d[c][k / 2];
            for (int j = 0; j < a.ny; j++) {
                int p = a.at(j), q = b.at(j / 2);
                for (int i = 0; i < a.nx; i++) x[p + i] += y[q + (i >> 1)];
            }
        }
        return a;
    }

    /** What the network says about a window of the grid: heat (0..1) at 3 mm, level probabilities at 6 mm. */
    static final class Out {
        int x0, y0;                 // the window's corner in the grid (its z starts at 0)
        int nx, ny, nz;             // of the heat map
        float[] heat;
        Map level;                  // before the softmax
    }

    /**
     * Runs the network on the grid. Across and front to back only a window round the bones is used (at most 230 x 300 mm):
     * the spine is inside it, and the rest of the body costs time and memory.
     */
    static Out run(Grid g) throws Exception {
        java.util.Map<String, Layer> w = weights();
        long[] hx = new long[g.nx], hy = new long[g.ny];
        for (int k = 0; k < g.nz; k++) for (int j = 0; j < g.ny; j++) for (int i = 0, p = (k * g.ny + j) * g.nx; i < g.nx; i++) if (g.hu[p + i] > 180) { hx[i]++; hy[j]++; }
        int[] wx = window(hx, 76), wy = window(hy, 100);
        final Out o = new Out();
        o.x0 = wx[0]; o.y0 = wy[0]; o.nx = wx[1]; o.ny = wy[1]; o.nz = g.nz;
        int px = (o.nx + 15) / 16 * 16, py = (o.ny + 15) / 16 * 16, pz = (o.nz + 15) / 16 * 16;
        Map x = new Map(2, px, py, pz);
        for (int k = 0; k < g.nz; k++) for (int j = 0; j < o.ny; j++) {
            int p = (k * g.ny + j + o.y0) * g.nx + o.x0, q = x.at(j);
            for (int i = 0; i < o.nx; i++) {
                int h = g.hu[p + i];
                x.d[0][k][q + i] = Math.max(0, Math.min(2, (h + 1000) / 1000f));
                x.d[1][k][q + i] = Math.max(0, Math.min(3, (h - 50) / 300f));
            }
        }
        Map x1 = conv(x, w.get("e1"), 2, true); x = null;
        x1 = add(conv(x1, w.get("r1"), 1, true), x1);
        Map x2 = conv(x1, w.get("e2"), 2, true); x2 = add(conv(x2, w.get("r2"), 1, true), x2);
        Map x3 = conv(x2, w.get("e3"), 2, true); x3 = add(conv(conv(x3, w.get("r3"), 1, true), w.get("q3"), 1, true), x3);
        Map x4 = conv(x3, w.get("e4"), 2, true); x4 = add(conv(x4, w.get("r4"), 1, true), x4);
        addUp(x3, conv(x4, w.get("u3"), 1, true)); x3 = add(conv(x3, w.get("d3"), 1, true), x3);
        addUp(x2, conv(x3, w.get("u2"), 1, true)); x2 = add(conv(x2, w.get("d2"), 1, true), x2);
        addUp(x1, conv(x2, w.get("u1"), 1, true)); x1 = add(conv(x1, w.get("d1"), 1, true), x1);
        Map h = conv(x1, w.get("heat"), 1, false);
        o.heat = new float[o.nx * o.ny * o.nz];
        for (int k = 0; k < o.nz; k++) for (int j = 0; j < o.ny; j++) for (int i = 0; i < o.nx; i++)
            o.heat[(k * o.ny + j) * o.nx + i] = (float) (1 / (1 + Math.exp(-h.d[4 * (k & 1) + 2 * (j & 1) + (i & 1)][k / 2][h.at(j / 2) + i / 2])));
        o.level = addUp(conv(x1, w.get("id1"), 1, false), conv(x2, w.get("id2"), 1, false));
        return o;
    }

    /** {start, length}: at most max cells round the median of a histogram, within it. */
    static int[] window(long[] h, int max) {
        int n = h.length;
        if (n <= max) return new int[]{0, n};
        long sum = 0, acc = 0;
        for (long v : h) sum += v;
        int m = n / 2;
        if (sum > 0) for (m = 0; m < n - 1 && (acc += h[m]) * 2 < sum; ) m++;
        return new int[]{Math.max(0, Math.min(n - max, m - max / 2)), max};
    }

    // ---------------- from the network's output to named vertebrae ----------------
    /** A likely vertebra centre: patient mm, its heat, and how likely each level is there (they add up to 1). */
    static final class Peak {
        double[] c;
        double heat;
        double[] p;
    }

    /** Local maxima of the heat map above MIN_HEAT, with the level probabilities averaged round them. From the head down. */
    static java.util.List<Peak> peaks(Grid g, Out o) {
        java.util.List<Peak> l = new java.util.ArrayList<>();
        for (int k = 0; k < o.nz; k++) for (int j = 0; j < o.ny; j++) for (int i = 0; i < o.nx; i++) {
            int at = (k * o.ny + j) * o.nx + i;
            float h = o.heat[at];
            if (h < MIN_HEAT) continue;
            boolean top = true;
            double sw = 0, sx = 0, sy = 0, sz = 0;
            for (int dk = -2; dk <= 2 && top; dk++) for (int dj = -2; dj <= 2 && top; dj++) for (int di = -2; di <= 2; di++) {
                int a = i + di, b = j + dj, c = k + dk;
                if (a < 0 || b < 0 || c < 0 || a >= o.nx || b >= o.ny || c >= o.nz) continue;
                int q = (c * o.ny + b) * o.nx + a;
                float v = o.heat[q];
                if (v > h || (v == h && q < at)) { top = false; break; }
                sw += v; sx += v * a; sy += v * b; sz += v * c;
            }
            if (!top) continue;
            Peak e = new Peak();
            double x = sx / sw, y = sy / sw, z = sz / sw;
            e.c = new double[]{g.origin[0] + (o.x0 + x) * g.s, g.origin[1] + (o.y0 + y) * g.s, g.origin[2] + z * g.s};
            e.heat = h;
            e.p = new double[CLASSES];
            int n = 0;
            for (int dk = -1; dk <= 1; dk++) for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                int a = i / 2 + di, b = j / 2 + dj, c = k / 2 + dk;
                if (a < 0 || b < 0 || c < 0 || 2 * a >= o.nx || 2 * b >= o.ny || 2 * c >= o.nz) continue;
                int q = o.level.at(b) + a;
                double mx = -1e9, sum = 0;
                for (int t = 0; t < CLASSES; t++) mx = Math.max(mx, o.level.d[t][c][q]);
                double[] ex = new double[CLASSES];
                for (int t = 0; t < CLASSES; t++) sum += ex[t] = Math.exp(o.level.d[t][c][q] - mx);
                for (int t = 0; t < CLASSES; t++) e.p[t] += ex[t] / sum;
                n++;
            }
            for (int t = 0; t < CLASSES; t++) e.p[t] /= n;
            l.add(e);
        }
        java.util.Collections.sort(l, new java.util.Comparator<Peak>() { public int compare(Peak a, Peak b) { return Double.compare(b.c[2], a.c[2]); } });
        return l;
    }

    static final double MIN_HEAT = 0.05;

    /** A vertebra of the chosen chain. pos counts C1 = 0 ... T12 = 18, T13 = 19, L1 = 20 ... L6 = 25. */
    static final class Named {
        Peak peak;
        int pos;
        /** How sure the count is of this name: the share of all chains through this vertebra that give it. */
        double sure;
        /** Vertebrae passed over between this one and the next one down. */
        int skipped;
    }

    static final int T12 = 18, T13 = 19, L1 = 20;

    static String nameOf(int pos) { return pos < 7 ? "C" + (pos + 1) : pos < T13 ? "T" + (pos - 6) : pos == T13 ? "T13" : "L" + (pos - 19); }

    /** The network's class of a position (its classes run C1-T12, L1-L6, T13). */
    static int classOf(int pos) { return pos <= T12 ? pos : pos == T13 ? 25 : pos - 1; }

    /** Mean distance (mm) from each vertebra's centre to the next one's, C1-C2 to L5-L6, on the training scans. */
    static double[] GAP = {15.2, 22.6, 17.1, 16.8, 15.8, 17.8, 19.5, 20.9, 21.1, 21.1, 21.8, 21.9, 22.3, 23, 23.8, 25.1, 27.1, 28.9, 30.8, 32.9, 34.4, 34.5, 33.4, 33.2};

    /** Settings of the count, chosen on scans that neither trained nor tested the network. */
    static double EVIDENCE = 0.33, SPREAD = 0.13, MISSED = 2.2, ODD13 = 6, ODD11 = 1.6, ODD6 = 1.5, HEAT0 = 6.4;

    /**
     * How well a step from position p down to q fits a distance of d mm at body size f, as a log-likelihood, or -Infinity.
     * out[0] gets the vertebrae passed over.
     */
    static double step(int p, int q, double d, double f, int[] out) {
        if (q <= p) return Double.NEGATIVE_INFINITY;
        int a = p > T13 ? p - 1 : p, b = q > T13 ? q - 1 : q;               // places in GAP: T12 = 18, L1 = 19
        double mm = 0;
        int skip;
        double odd = 0;
        if (q == T13) { for (int i = p; i <= T12; i++) mm += GAP[i]; skip = T12 - p; odd = ODD13; }
        else if (p == T13) { mm = GAP[T12]; for (int i = T12 + 1; i < b; i++) mm += GAP[i]; skip = b - T12 - 1; }
        else { for (int i = a; i < b; i++) mm += GAP[i]; skip = b - a - 1; }
        if (q == 25) odd += ODD6;
        double r = Math.log(d / (mm * f)) / SPREAD, s = -r * r / 2 - MISSED * skip - odd;
        if (p == T12 - 1 && q == L1) {                                         // eleven ribs: T11 straight to L1
            double r2 = Math.log(d / (GAP[T12] * f)) / SPREAD, s2 = -r2 * r2 / 2 - ODD11;
            if (s2 > s) { s = s2; skip = 0; }
        }
        out[0] = skip;
        return s;
    }

    /** Steps down the spine are mostly downwards: a penalty for more than 40 degrees off that. */
    static double bend(double[] a, double[] b) {
        double dz = a[2] - b[2], h = Math.hypot(a[0] - b[0], a[1] - b[1]);
        if (dz <= 0) return Double.NEGATIVE_INFINITY;
        double t = Math.max(0, Math.toDegrees(Math.atan2(h, dz)) - 40) / 12;
        return -t * t;
    }

    static double dist(double[] a, double[] b) { return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2])); }

    /**
     * Picks the vertebrae among the peaks and numbers them together: the chain from the head down whose heat, looks and
     * spacing fit best when each vertebra is named one level below the one above it. Then how sure each name is, over all
     * chains. Empty when no two vertebrae make a chain.
     */
    static java.util.List<Named> count(java.util.List<Peak> pk) {
        // the person's size isn't known: the best of a few, people near the average being likelier, then refined
        double[] sc = new double[1];
        java.util.List<Named> best = null;
        double top = 0;
        for (double f : new double[]{0.78, 0.88, 1, 1.13, 1.27}) {
            java.util.List<Named> c = chain(pk, f, sc);
            double v = sc[0] - Math.pow(Math.log(f) / 0.12, 2) / 2;
            if (best == null || v > top) { best = c; top = v; }
        }
        java.util.List<Double> r = new java.util.ArrayList<>();
        for (int i = 1; i < best.size(); i++) if (best.get(i - 1).skipped == 0) {
            int p = best.get(i - 1).pos;
            r.add(dist(best.get(i - 1).peak.c, best.get(i).peak.c) / GAP[p > T13 ? p - 1 : Math.min(p, T12)]);
        }
        if (r.size() < 3) return best;
        java.util.Collections.sort(r);
        // few steps say little about the size: pull it towards the average
        double f = Math.exp(Math.log(r.get(r.size() / 2)) * r.size() / (r.size() + 2.0));
        return chain(pk, Math.max(0.7, Math.min(1.4, f)), sc);
    }

    static final int NPOS = 26;

    /** The best chain for body size f, from the head down; score[0] gets how well it fits. */
    static java.util.List<Named> chain(java.util.List<Peak> pk, double f, double[] score) {
        int n = pk.size();
        double[][] node = new double[n][NPOS], best = new double[n][NPOS], fw = new double[n][NPOS], bw = new double[n][NPOS];
        int[][] from = new int[n][NPOS];
        for (int i = 0; i < n; i++) {
            Peak e = pk.get(i);
            double h = Math.max(0.01, Math.min(0.99, e.heat)), hs = Math.log(h / (1 - h)) + HEAT0;
            for (int q = 0; q < NPOS; q++) node[i][q] = hs + EVIDENCE * Math.log(e.p[classOf(q)] + 1e-4);
        }
        int[] sk = new int[1];
        // steps[i][j]: scores of going from peak i to peak j lower down, or null when they are too far apart
        double[][][] st = new double[n][n][];
        for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) {
            double b = bend(pk.get(i).c, pk.get(j).c), d = dist(pk.get(i).c, pk.get(j).c);
            if (d < 8 || d > 130 || b < -20) continue;
            double[] t = new double[NPOS * NPOS];
            java.util.Arrays.fill(t, Double.NEGATIVE_INFINITY);
            for (int p = 0; p < NPOS; p++) for (int q = p + 1; q < Math.min(NPOS, p + 7); q++) t[p * NPOS + q] = b + step(p, q, d, f, sk);
            st[i][j] = t;
        }
        int bi = -1, bq = 0;
        double[] acc = new double[n * NPOS + 1];
        for (int j = 0; j < n; j++) for (int q = 0; q < NPOS; q++) {
            double m = 0; int arg = -1, k = 0;
            acc[k++] = 0;
            for (int i = 0; i < j; i++) if (st[i][j] != null) for (int p = Math.max(0, q - 6); p < q; p++) {
                double t = st[i][j][p * NPOS + q];
                if (t < -60) continue;
                if (best[i][p] + t > m) { m = best[i][p] + t; arg = i * NPOS + p; }
                acc[k++] = fw[i][p] + t;
            }
            best[j][q] = node[j][q] + m; from[j][q] = arg;
            fw[j][q] = node[j][q] + logSum(acc, k);
            if (bi < 0 || best[j][q] > best[bi][bq]) { bi = j; bq = q; }
        }
        for (int i = n - 1; i >= 0; i--) for (int p = 0; p < NPOS; p++) {
            int k = 0;
            acc[k++] = 0;
            for (int j = i + 1; j < n; j++) if (st[i][j] != null) for (int q = p + 1; q < Math.min(NPOS, p + 7); q++) {
                double t = st[i][j][p * NPOS + q];
                if (t >= -60) acc[k++] = t + node[j][q] + bw[j][q];
            }
            bw[i][p] = logSum(acc, k);
        }
        score[0] = bi < 0 ? 0 : best[bi][bq];
        java.util.List<Named> out = new java.util.ArrayList<>();
        for (int i = bi, q = bq; i >= 0; ) {
            Named v = new Named();
            v.peak = pk.get(i); v.pos = q;
            double[] t = new double[NPOS];
            for (int p = 0; p < NPOS; p++) t[p] = fw[i][p] + bw[i][p];
            v.sure = Math.exp(t[q] - logSum(t, NPOS));
            if (!out.isEmpty()) { step(q, out.get(0).pos, dist(v.peak.c, out.get(0).peak.c), f, sk); v.skipped = sk[0]; }
            out.add(0, v);
            int a = from[i][q];
            if (a < 0) break;
            i = a / NPOS; q = a % NPOS;
        }
        if (out.size() < 2) out.clear();
        return out;
    }

    static double logSum(double[] a, int n) {
        double m = Double.NEGATIVE_INFINITY, s = 0;
        for (int i = 0; i < n; i++) m = Math.max(m, a[i]);
        if (m == Double.NEGATIVE_INFINITY) return m;
        for (int i = 0; i < n; i++) s += Math.exp(a[i] - m);
        return m + Math.log(s);
    }
}
