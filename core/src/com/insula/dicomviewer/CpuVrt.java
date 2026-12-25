/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * Java implementation of res/raw/vrt_frag.glsl, step for step. Used on phones without OpenGL ES 3.0, for picking
 * structures under a tap, and by the tests as the reference the GPU shader is compared with.
 */
final class CpuVrt {
    final Vol3D v;
    final VrtState st;
    final float[] tf;   // 256 x 8 x RGBA in 0..1
    final double[] half;
    final int vis;

    CpuVrt(Vol3D v, VrtState st) {
        this.v = v; this.st = st;
        byte[] t = st.table(v.huMin, v.huMax);
        tf = new float[t.length];
        for (int i = 0; i < t.length; i++) tf[i] = (t[i] & 255) / 255f;
        half = v.half();
        vis = st.visMask();
    }

    /** Trilinear sample with clamp-to-edge, as GL does for a linear-filtered 3D texture. */
    double hu(double qx, double qy, double qz) {
        double gx = clamp(qx * v.nx - 0.5, 0, v.nx - 1), gy = clamp(qy * v.ny - 0.5, 0, v.ny - 1), gz = clamp(qz * v.nz - 0.5, 0, v.nz - 1);
        int x0 = (int) gx, y0 = (int) gy, z0 = (int) gz;
        int x1 = Math.min(x0 + 1, v.nx - 1), y1 = Math.min(y0 + 1, v.ny - 1), z1 = Math.min(z0 + 1, v.nz - 1);
        double fx = gx - x0, fy = gy - y0, fz = gz - z0;
        short[] h = v.hu;
        double c00 = h[v.idx(x0, y0, z0)] * (1 - fx) + h[v.idx(x1, y0, z0)] * fx;
        double c10 = h[v.idx(x0, y1, z0)] * (1 - fx) + h[v.idx(x1, y1, z0)] * fx;
        double c01 = h[v.idx(x0, y0, z1)] * (1 - fx) + h[v.idx(x1, y0, z1)] * fx;
        double c11 = h[v.idx(x0, y1, z1)] * (1 - fx) + h[v.idx(x1, y1, z1)] * fx;
        return (c00 * (1 - fy) + c10 * fy) * (1 - fz) + (c01 * (1 - fy) + c11 * fy) * fz;
    }

    /** Nearest-neighbour label, as GL does for a nearest-filtered texture. */
    int label(double qx, double qy, double qz) {
        int i = (int) clamp(Math.floor(qx * v.nx), 0, v.nx - 1), j = (int) clamp(Math.floor(qy * v.ny), 0, v.ny - 1), k = (int) clamp(Math.floor(qz * v.nz), 0, v.nz - 1);
        return v.labels[v.idx(i, j, k)] & 255;
    }

    int labelIndex(double qx, double qy, double qz) {
        int i = (int) clamp(Math.floor(qx * v.nx), 0, v.nx - 1), j = (int) clamp(Math.floor(qy * v.ny), 0, v.ny - 1), k = (int) clamp(Math.floor(qz * v.nz), 0, v.nz - 1);
        return v.idx(i, j, k);
    }

    /** Linear lookup in a transfer-function row, with GL texel-centre conventions. */
    void lookup(double u, int c, double[] out) {
        double x = clamp(u * 256 - 0.5, 0, 255);
        int x0 = (int) x, x1 = Math.min(255, x0 + 1);
        double f = x - x0;
        int o0 = (c * 256 + x0) * 4, o1 = (c * 256 + x1) * 4;
        for (int k = 0; k < 4; k++) out[k] = tf[o0 + k] * (1 - f) + tf[o1 + k] * f;
    }

    static double clamp(double x, double a, double b) { return x < a ? a : x > b ? b : x; }
    static double safe(double d) { return Math.abs(d) < 1e-6 ? 1e-6 : d; }

    /** {tnear, tfar} for the clipped box, or null if the ray misses it. */
    double[] enter(double[] r) {
        double tn = 0, tf2 = Double.MAX_VALUE;
        for (int a = 0; a < 3; a++) {
            double bmin = -half[a] + st.clipLo[a] * 2 * half[a], bmax = -half[a] + st.clipHi[a] * 2 * half[a];
            double inv = 1 / safe(r[3 + a]), ta = (bmin - r[a]) * inv, tb = (bmax - r[a]) * inv;
            tn = Math.max(tn, Math.min(ta, tb));
            tf2 = Math.min(tf2, Math.max(ta, tb));
        }
        if (st.planeOn()) {
            double dn = r[3] * st.plane[0] + r[4] * st.plane[1] + r[5] * st.plane[2], pn = r[0] * st.plane[0] + r[1] * st.plane[1] + r[2] * st.plane[2];
            if (Math.abs(dn) < 1e-9) { if (pn > st.plane[3]) return null; }
            else { double t = (st.plane[3] - pn) / dn; if (dn > 0) tf2 = Math.min(tf2, t); else tn = Math.max(tn, t); }
        }
        return tf2 <= tn ? null : new double[]{tn, tf2};
    }

    /**
     * Blocks of 8 x 8 x 8 voxels in which no visible class can add anything to the picture, whatever the label, so rays
     * step over them. Looks one voxel past each block, as the interpolation does; null when nothing can be skipped.
     */
    boolean[] emptyBlocks() {
        if (st.mode == VrtState.MIP || st.mode == VrtState.MINIP) return null;
        final double cut = st.mode == VrtState.SURFACE ? st.surface : 0.002;
        // opaque[i]: how many transfer-function entries below i are visible for some shown class
        final int[] opaque = new int[257];
        for (int i = 0; i < 256; i++) {
            boolean on = false;
            for (int c = 0; c < 8 && !on; c++) on = ((vis >> c) & 1) != 0 && (st.mode == VrtState.SURFACE ? tf[(c * 256 + i) * 4 + 3] >= cut - 1e-6 : tf[(c * 256 + i) * 4 + 3] > cut - 1e-6);
            opaque[i + 1] = opaque[i] + (on ? 1 : 0);
        }
        final short[] r = v.blockRange();
        final boolean[] e = new boolean[r.length / 2];
        boolean any = false;
        double span = v.huMax - v.huMin;
        for (int b = 0; b < e.length; b++) {
            int i0 = (int) Math.floor(clamp(clamp((r[2 * b] - v.huMin) / span, 0, 1) * 256 - 0.5, 0, 255)) - 1;
            int i1 = (int) Math.ceil(clamp(clamp((r[2 * b + 1] - v.huMin) / span, 0, 1) * 256 - 0.5, 0, 255)) + 1;
            e[b] = opaque[Math.min(255, i1) + 1] - opaque[Math.max(0, i0)] == 0;
            any |= e[b];
        }
        return any ? e : null;
    }

    /** Working space of one row, so a picture doesn't allocate memory for every sample. */
    static final class Row { final double[] r = new double[6], t4 = new double[4], c = new double[3], out = new double[3]; }

    /** Colour of a sample lit by its gradient, into s.c. The six neighbours share their row and column weights. */
    void shade(Row s, double qx, double qy, double qz, double vx, double vy, double vz) {
        final int nx = v.nx, ny = v.ny, nz = v.nz, sy = nx, sz = nx * ny;
        final short[] h = v.hu;
        final double dx = 1.0 / nx, dy = 1.0 / ny, dz = 1.0 / nz;
        double cy = clamp(qy * ny - 0.5, 0, ny - 1), cz = clamp(qz * nz - 0.5, 0, nz - 1), cx = clamp(qx * nx - 0.5, 0, nx - 1);
        int x0 = (int) cx, y0 = (int) cy, z0 = (int) cz;
        int x1 = Math.min(x0 + 1, nx - 1), y1 = Math.min(y0 + 1, ny - 1), z1 = Math.min(z0 + 1, nz - 1);
        double fx = cx - x0, fy = cy - y0, fz = cz - z0;
        double gx = (at(h, clamp((qx + dx) * nx - 0.5, 0, nx - 1), nx, y0 * sy, y1 * sy, z0 * sz, z1 * sz, fy, fz)
                - at(h, clamp((qx - dx) * nx - 0.5, 0, nx - 1), nx, y0 * sy, y1 * sy, z0 * sz, z1 * sz, fy, fz)) / vx;
        double p = clamp((qy + dy) * ny - 0.5, 0, ny - 1), q = clamp((qy - dy) * ny - 0.5, 0, ny - 1);
        int p0 = (int) p, q0 = (int) q, p1 = Math.min(p0 + 1, ny - 1), q1 = Math.min(q0 + 1, ny - 1);
        double gy = (cell(h, x0, x1, p0 * sy, p1 * sy, z0 * sz, z1 * sz, fx, p - p0, fz) - cell(h, x0, x1, q0 * sy, q1 * sy, z0 * sz, z1 * sz, fx, q - q0, fz)) / vy;
        p = clamp((qz + dz) * nz - 0.5, 0, nz - 1); q = clamp((qz - dz) * nz - 0.5, 0, nz - 1);
        p0 = (int) p; q0 = (int) q; p1 = Math.min(p0 + 1, nz - 1); q1 = Math.min(q0 + 1, nz - 1);
        double gz = (cell(h, x0, x1, y0 * sy, y1 * sy, p0 * sz, p1 * sz, fx, fy, p - p0) - cell(h, x0, x1, y0 * sy, y1 * sy, q0 * sz, q1 * sz, fx, fy, q - q0)) / vz;
        double gl = Math.sqrt(gx * gx + gy * gy + gz * gz), diff = 1, spec = 0;
        if (gl > 1e-3) {
            double ndl = Math.abs((gx * -s.r[3] + gy * -s.r[4] + gz * -s.r[5]) / gl);
            diff = ndl; spec = Math.pow(ndl, st.shin);
        }
        double k = st.ka + st.kd * diff, sp = st.ks * spec;
        s.c[0] = s.t4[0] * k + sp; s.c[1] = s.t4[1] * k + sp; s.c[2] = s.t4[2] * k + sp;
    }

    static double at(short[] h, double gx, int nx, int y0, int y1, int z0, int z1, double fy, double fz) {
        int x0 = (int) gx;
        return cell(h, x0, Math.min(x0 + 1, nx - 1), y0, y1, z0, z1, gx - x0, fy, fz);
    }

    static double cell(short[] h, int x0, int x1, int y0, int y1, int z0, int z1, double fx, double fy, double fz) {
        int a = z0 + y0, b = z0 + y1, c = z1 + y0, d = z1 + y1;
        double c00 = h[a + x0] * (1 - fx) + h[a + x1] * fx, c10 = h[b + x0] * (1 - fx) + h[b + x1] * fx;
        double c01 = h[c + x0] * (1 - fx) + h[c + x1] * fx, c11 = h[d + x0] * (1 - fx) + h[d + x1] * fx;
        return (c00 * (1 - fy) + c10 * fy) * (1 - fz) + (c01 * (1 - fy) + c11 * fy) * fz;
    }

    /** Renders one pixel into s.out as r, g, b in 0..1. empty: blocks to step over (see emptyBlocks), or null. */
    void pixel(int px, int py, int w, int h, double stepScale, boolean[] empty, Row s) {
        final double[] r = s.r, t4 = s.t4, out = s.out;
        st.cam.ray(px, py, w, h, r);
        double bgR = ((st.bg >> 16) & 255) / 255.0, bgG = ((st.bg >> 8) & 255) / 255.0, bgB = (st.bg & 255) / 255.0;
        out[0] = bgR; out[1] = bgG; out[2] = bgB;
        double[] tt = enter(r);
        if (tt == null) return;
        final double vx = 2 * half[0] / v.nx, vy = 2 * half[1] / v.ny, vz = 2 * half[2] / v.nz;
        double step = Math.min(vx, Math.min(vy, vz)) * stepScale;
        double ar = 0, ag = 0, ab = 0, aa = 0, m = st.mode == VrtState.MINIP ? 1e9 : -1e9;
        boolean found = false;
        final int nx = v.nx, ny = v.ny, nz = v.nz, bnx = Vol3D.blocks(nx), bny = Vol3D.blocks(ny);
        final byte[] labels = v.labels;
        // steps along the ray in voxels, for leaving an empty block
        final double ix = r[3] * step / vx, iy = r[4] * step / vy, iz = r[5] * step / vz;
        for (int i = 0; i < 4096; i++) {
            double t = tt[0] + (i + 0.5) * step;
            if (t > tt[1]) break;
            double qx = (r[0] + r[3] * t + half[0]) / (2 * half[0]);
            double qy = (r[1] + r[4] * t + half[1]) / (2 * half[1]);
            double qz = (r[2] + r[5] * t + half[2]) / (2 * half[2]);
            double fx = qx * nx, fy = qy * ny, fz = qz * nz;
            int vi = (int) clamp(Math.floor(fx), 0, nx - 1), vj = (int) clamp(Math.floor(fy), 0, ny - 1), vk = (int) clamp(Math.floor(fz), 0, nz - 1);
            if (empty != null) {
                int bi = vi >> Vol3D.BLOCK, bj = vj >> Vol3D.BLOCK, bk = vk >> Vol3D.BLOCK;
                if (empty[(bk * bny + bj) * bnx + bi]) {
                    double n = Math.min(leave(fx, bi, ix), Math.min(leave(fy, bj, iy), leave(fz, bk, iz)));
                    if (n > 1) i += (int) Math.min(4096, n) - 1;   // the last sample still inside the block
                    continue;
                }
            }
            int lab = labels[(vk * ny + vj) * nx + vi] & 255;
            if (lab >= 128 || ((vis >> lab) & 1) == 0) continue;
            double hv = hu(qx, qy, qz);
            if (st.mode == VrtState.MIP) { m = Math.max(m, hv); found = true; continue; }
            if (st.mode == VrtState.MINIP) { m = Math.min(m, hv); found = true; continue; }
            double u = clamp((hv - v.huMin) / (double) (v.huMax - v.huMin), 0, 1);
            lookup(u, lab, t4);
            if (st.mode == VrtState.SURFACE) {
                if (t4[3] >= st.surface) { shade(s, qx, qy, qz, vx, vy, vz); out[0] = s.c[0]; out[1] = s.c[1]; out[2] = s.c[2]; return; }
                continue;
            }
            if (t4[3] > 0.002) {
                double a = 1 - Math.pow(1 - t4[3], stepScale);
                shade(s, qx, qy, qz, vx, vy, vz);
                ar += (1 - aa) * a * s.c[0]; ag += (1 - aa) * a * s.c[1]; ab += (1 - aa) * a * s.c[2];
                aa += (1 - aa) * a;
                if (aa > 0.97) break;
            }
        }
        if (st.mode == VrtState.MIP || st.mode == VrtState.MINIP) {
            if (found) out[0] = out[1] = out[2] = clamp((m - (st.winC - st.winW * 0.5)) / st.winW, 0, 1);
            return;
        }
        if (st.mode == VrtState.SURFACE) return;
        out[0] = ar + (1 - aa) * bgR; out[1] = ag + (1 - aa) * bgG; out[2] = ab + (1 - aa) * bgB;
    }

    /** How many samples it takes, along one axis, to leave block b from position f moving d voxels a sample. */
    static double leave(double f, int b, double d) {
        if (Math.abs(d) < 1e-9) return 4096;
        return (d > 0 ? (((b + 1) << Vol3D.BLOCK) - 1e-6 - f) / d : ((b << Vol3D.BLOCK) + 1e-6 - f) / d);
    }

    /** Tells a render in progress that its picture isn't needed any more. */
    interface Stop { boolean stopped(); }

    /** Renders a w x h ARGB image, rows split across CPU cores. */
    int[] render(int w, int h, double stepScale) { return render(w, h, stepScale, null); }

    /** The same, giving up between rows and returning null once stop says so. */
    int[] render(final int w, final int h, final double stepScale, final Stop stop) {
        final int[] out = new int[w * h];
        final boolean[] empty = emptyBlocks();
        Volume.parallelRows(h, new Volume.RowTask() {
            public void rows(int y0, int y1) {
                Row s = new Row();
                for (int y = y0; y < y1; y++) {
                    if (stop != null && stop.stopped()) return;
                    for (int x = 0; x < w; x++) {
                        pixel(x, y, w, h, stepScale, empty, s);
                        out[y * w + x] = 0xFF000000 | (to8(s.out[0]) << 16) | (to8(s.out[1]) << 8) | to8(s.out[2]);
                    }
                }
            }
        });
        return stop != null && stop.stopped() ? null : out;
    }

    static int to8(double c) { return (int) Math.round(clamp(c, 0, 1) * 255); }

    /** Index of the first visible, non-transparent voxel under a screen point, or -1. */
    int pick(int px, int py, int w, int h) {
        double[] r = new double[6];
        st.cam.ray(px, py, w, h, r);
        double[] tt = enter(r);
        if (tt == null) return -1;
        double[] vox = {2 * half[0] / v.nx, 2 * half[1] / v.ny, 2 * half[2] / v.nz};
        double step = Math.min(vox[0], Math.min(vox[1], vox[2])) * 0.5;
        double[] t4 = new double[4];
        for (int i = 0; i < 20000; i++) {
            double t = tt[0] + (i + 0.5) * step;
            if (t > tt[1]) break;
            double qx = (r[0] + r[3] * t + half[0]) / (2 * half[0]);
            double qy = (r[1] + r[4] * t + half[1]) / (2 * half[1]);
            double qz = (r[2] + r[5] * t + half[2]) / (2 * half[2]);
            int lab = label(qx, qy, qz);
            if (lab >= 128 || lab == Seg.BG || ((vis >> lab) & 1) == 0) continue;
            double u = clamp((hu(qx, qy, qz) - v.huMin) / (double) (v.huMax - v.huMin), 0, 1);
            lookup(u, lab, t4);
            if (st.mode != VrtState.VRT && st.mode != VrtState.SURFACE || t4[3] > 0.05) return labelIndex(qx, qy, qz);
        }
        return -1;
    }
}
