/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A reconstructed image volume in patient (LPS) space.
 * Voxel (i,j,k) maps to patient point O + i*A + j*B + k*C, which also handles gantry tilt and anisotropic voxels.
 */
final class Volume {
    static final ExecutorService POOL = Executors.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors()), Library.daemon("insula-volume"));

    final short[] d;
    final int nx, ny, nz;
    final double[] O, A, B, C;       // voxel -> patient
    final double[][] inv = new double[3][3];
    double minSp, diag, defWc = 40, defWw = 400;
    final double[] center = new double[3];
    short minV = Short.MAX_VALUE, maxV = Short.MIN_VALUE;
    float bg;
    boolean ct;
    String units = "";
    /**
     * Voxels are 16-bit whole numbers; the value they stand for is voxel · scale + shift. CT keeps HU as they are
     * (scale 1). PET activity (often above 32,767 Bq/ml) and maps of small fractions (diffusion, perfusion) get a scale
     * that keeps their full range and detail; images made from the volume carry it as their rescale slope and intercept.
     */
    double scale = 1, shift = 0;
    /** PET: value · suv is the SUV, or 0. */
    double suv;
    /** Low values are shown bright (MONOCHROME1), as in the original images. */
    boolean mono1;

    double value(double voxel) { return voxel * scale + shift; }
    double voxel(double value) { return (value - shift) / scale; }

    /** Marks an image made from this volume with what its numbers mean and how to show them. */
    private void describe(RawImage im) {
        im.slope = scale; im.intercept = shift; im.suv = suv; im.wc = defWc; im.ww = defWw; im.units = units;
        im.computeRange();
    }

    Volume(short[] d, int nx, int ny, int nz, double[] O, double[] A, double[] B, double[] C) {
        this.d = d; this.nx = nx; this.ny = ny; this.nz = nz; this.O = O; this.A = A; this.B = B; this.C = C;
        double[][] m = {{A[0], B[0], C[0]}, {A[1], B[1], C[1]}, {A[2], B[2], C[2]}};
        double det = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0]);
        inv[0][0] = (m[1][1] * m[2][2] - m[1][2] * m[2][1]) / det;
        inv[0][1] = (m[0][2] * m[2][1] - m[0][1] * m[2][2]) / det;
        inv[0][2] = (m[0][1] * m[1][2] - m[0][2] * m[1][1]) / det;
        inv[1][0] = (m[1][2] * m[2][0] - m[1][0] * m[2][2]) / det;
        inv[1][1] = (m[0][0] * m[2][2] - m[0][2] * m[2][0]) / det;
        inv[1][2] = (m[0][2] * m[1][0] - m[0][0] * m[1][2]) / det;
        inv[2][0] = (m[1][0] * m[2][1] - m[1][1] * m[2][0]) / det;
        inv[2][1] = (m[0][1] * m[2][0] - m[0][0] * m[2][1]) / det;
        inv[2][2] = (m[0][0] * m[1][1] - m[0][1] * m[1][0]) / det;
        minSp = Math.min(len(A), Math.min(len(B), len(C)));
        for (int k = 0; k < 3; k++) center[k] = O[k] + (nx - 1) / 2.0 * A[k] + (ny - 1) / 2.0 * B[k] + (nz - 1) / 2.0 * C[k];
        double[] ext = new double[3];
        for (int k = 0; k < 3; k++) ext[k] = (nx - 1) * A[k] + (ny - 1) * B[k] + (nz - 1) * C[k];
        diag = Math.max(len(ext), Math.max(len(sub(mul(A, nx - 1), mul(B, ny - 1))), 1)) + minSp;
        for (short v : d) { if (v < minV) minV = v; if (v > maxV) maxV = v; }
        bg = minV;
    }

    // ---- vector helpers ----
    static double len(double[] a) { return Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); }
    static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    static double[] mul(double[] a, double s) { return new double[]{a[0] * s, a[1] * s, a[2] * s}; }
    static double[] add(double[] a, double[] b) { return new double[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    static double[] sub(double[] a, double[] b) { return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    static double[] cross(double[] a, double[] b) { return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }
    static double[] norm(double[] a) { double l = len(a); return l < 1e-12 ? new double[]{0, 0, 1} : mul(a, 1 / l); }

    /** Rotates v about unit axis k by angle (radians), Rodrigues' formula. */
    static double[] rot(double[] v, double[] k, double ang) {
        double c = Math.cos(ang), s = Math.sin(ang);
        double[] kxv = cross(k, v);
        double kd = dot(k, v) * (1 - c);
        return new double[]{v[0] * c + kxv[0] * s + k[0] * kd, v[1] * c + kxv[1] * s + k[1] * kd, v[2] * c + kxv[2] * s + k[2] * kd};
    }

    double[] toVoxel(double[] p) {
        double x = p[0] - O[0], y = p[1] - O[1], z = p[2] - O[2];
        return new double[]{inv[0][0] * x + inv[0][1] * y + inv[0][2] * z, inv[1][0] * x + inv[1][1] * y + inv[1][2] * z, inv[2][0] * x + inv[2][1] * y + inv[2][2] * z};
    }

    /** Direction vector (mm) expressed as voxel steps. */
    double[] dirVoxel(double[] v) {
        return new double[]{inv[0][0] * v[0] + inv[0][1] * v[1] + inv[0][2] * v[2], inv[1][0] * v[0] + inv[1][1] * v[1] + inv[1][2] * v[2], inv[2][0] * v[0] + inv[2][1] * v[1] + inv[2][2] * v[2]};
    }

    double[] toPatient(double i, double j, double k) {
        return new double[]{O[0] + i * A[0] + j * B[0] + k * C[0], O[1] + i * A[1] + j * B[1] + k * C[1], O[2] + i * A[2] + j * B[2] + k * C[2]};
    }

    List<double[]> corners() {
        List<double[]> l = new ArrayList<>();
        for (int a = 0; a < 2; a++) for (int b = 0; b < 2; b++) for (int c = 0; c < 2; c++) l.add(toPatient(a * (nx - 1), b * (ny - 1), c * (nz - 1)));
        return l;
    }

    /** Range of the volume projected on a unit direction: {min, max}. */
    double[] range(double[] n) {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (double[] p : corners()) { double t = dot(p, n); lo = Math.min(lo, t); hi = Math.max(hi, t); }
        return new double[]{lo, hi};
    }

    final float tri(double x, double y, double z) {
        if (x < 0 || y < 0 || z < 0 || x > nx - 1 || y > ny - 1 || z > nz - 1) {
            // a plane exactly on the first or last slice lands a rounding error outside it: that is still the slice
            if (outside(x, y, z)) return bg;
            x = Math.max(0, Math.min(nx - 1, x)); y = Math.max(0, Math.min(ny - 1, y)); z = Math.max(0, Math.min(nz - 1, z));
        }
        int x0 = (int) x, y0 = (int) y, z0 = (int) z;
        int x1 = x0 < nx - 1 ? x0 + 1 : x0, y1 = y0 < ny - 1 ? y0 + 1 : y0, z1 = z0 < nz - 1 ? z0 + 1 : z0;
        float fx = (float) (x - x0), fy = (float) (y - y0), fz = (float) (z - z0);
        int sy = nx, sz = nx * ny;
        int b00 = z0 * sz + y0 * sy, b01 = z0 * sz + y1 * sy, b10 = z1 * sz + y0 * sy, b11 = z1 * sz + y1 * sy;
        float c00 = d[b00 + x0] + (d[b00 + x1] - d[b00 + x0]) * fx;
        float c01 = d[b01 + x0] + (d[b01 + x1] - d[b01 + x0]) * fx;
        float c10 = d[b10 + x0] + (d[b10 + x1] - d[b10 + x0]) * fx;
        float c11 = d[b11 + x0] + (d[b11 + x1] - d[b11 + x0]) * fx;
        float c0 = c00 + (c01 - c00) * fy, c1 = c10 + (c11 - c10) * fy;
        return c0 + (c1 - c0) * fz;
    }

    static final double EDGE = 1e-3;
    final boolean outside(double x, double y, double z) {
        return x < -EDGE || y < -EDGE || z < -EDGE || x > nx - 1 + EDGE || y > ny - 1 + EDGE || z > nz - 1 + EDGE;
    }

    /**
     * One pixel of a slab: the brightest, darkest or average of ns samples a step d apart, centred on p (voxels).
     * Samples outside the scan don't count: counting them as background made minimum and average slabs black, and HU
     * wrong, wherever a slab reached past the first or last slice.
     */
    final float slab(double px, double py, double pz, double[] d, int ns, int mode) {
        double half = (ns - 1) / 2.0;
        float acc = mode == MIP ? -Float.MAX_VALUE : mode == MINIP ? Float.MAX_VALUE : 0;
        double sum = 0;
        int n = 0;
        for (int k = 0; k < ns; k++) {
            double t = k - half, x = px + t * d[0], y = py + t * d[1], z = pz + t * d[2];
            if (outside(x, y, z)) continue;
            float s = tri(x, y, z);
            n++;
            if (mode == MIP) { if (s > acc) acc = s; } else if (mode == MINIP) { if (s < acc) acc = s; } else sum += s;
        }
        return n == 0 ? bg : mode == AVG ? (float) (sum / n) : acc;
    }

    final float near(double x, double y, double z) {
        int i = (int) (x + 0.5), j = (int) (y + 0.5), k = (int) (z + 0.5);
        if (i < 0 || j < 0 || k < 0 || i >= nx || j >= ny || k >= nz) return bg;
        return d[(k * ny + j) * nx + i];
    }

    static final int THIN = 0, MIP = 1, MINIP = 2, AVG = 3;

    /** A planar image through the volume: pixel (x,y) center = origin + x*s*u + y*s*v, slab along n. */
    static final class Plane {
        double[] origin, u, v, n;
        double s;
        int w, h;
    }

    /** Plane with axes u,v through point p, sized to the volume's footprint on that plane. */
    Plane planeThrough(double[] p, double[] u, double[] v, int maxPx) {
        Plane pl = new Plane();
        pl.u = u; pl.v = v; pl.n = norm(cross(u, v));
        double[] ru = range(u), rv = range(v);
        double ext = Math.max(ru[1] - ru[0], rv[1] - rv[0]);
        pl.s = Math.max(minSp, ext / maxPx);
        pl.w = Math.max(2, (int) Math.ceil((ru[1] - ru[0]) / pl.s) + 1);
        pl.h = Math.max(2, (int) Math.ceil((rv[1] - rv[0]) / pl.s) + 1);
        double tn = dot(p, pl.n);
        // origin = point with u-coordinate ru[0], v-coordinate rv[0], n-coordinate tn
        pl.origin = add(add(mul(u, ru[0]), mul(v, rv[0])), mul(pl.n, tn));
        return pl;
    }

    /** Samples taken through a slab of this thickness at each point: one per voxel, so a thin vessel can't fall between two. */
    int slabSamples(double thickness, int mode) { return mode == THIN || thickness <= minSp ? 1 : Math.min(512, (int) Math.ceil(thickness / minSp - 1e-6) + 1); }

    RawImage reslice(final Plane pl, double thickness, final int mode) { return reslice(pl, thickness, mode, 1); }

    /**
     * stride > 1 computes every stride-th sample and repeats it, for fast previews while the user drags.
     * The image keeps its full size and pixel spacing, so overlays and measurements stay in place.
     */
    RawImage reslice(final Plane pl, double thickness, final int mode, int strideIn) {
        final int stride = Math.max(1, strideIn);
        final RawImage im = new RawImage();
        im.w = pl.w; im.h = pl.h; im.rowSp = pl.s; im.colSp = pl.s;
        im.pix = new int[pl.w * pl.h];
        final double[] v0 = toVoxel(pl.origin), du = dirVoxel(mul(pl.u, pl.s)), dv = dirVoxel(mul(pl.v, pl.s));
        final int ns = slabSamples(thickness, mode);
        final double[] dn = dirVoxel(mul(pl.n, ns > 1 ? thickness / (ns - 1) : 0));
        final int blocksY = (pl.h + stride - 1) / stride;
        parallelRows(blocksY, new RowTask() {
            public void rows(int b0, int b1) {
                for (int by = b0; by < b1; by++) {
                    int y = by * stride;
                    double bx = v0[0] + y * dv[0], byy = v0[1] + y * dv[1], bz = v0[2] + y * dv[2];
                    for (int x = 0; x < pl.w; x += stride) {
                        double px = bx + x * du[0], py = byy + x * du[1], pz = bz + x * du[2];
                        float val;
                        val = ns == 1 ? tri(px, py, pz) : slab(px, py, pz, dn, ns, mode);
                        int v = Math.round(val);
                        int ye = Math.min(pl.h, y + stride), xe = Math.min(pl.w, x + stride);
                        for (int yy = y; yy < ye; yy++) { int o = yy * pl.w; for (int xx = x; xx < xe; xx++) im.pix[o + xx] = v; }
                    }
                }
            }
        });
        im.mono1 = mono1;
        describe(im);
        return im;
    }

    /**
     * Curved reformat: columns follow the resampled path (drawn on a plane with normal up),
     * rows run along -up. offset shifts the path sideways (paging), thickness makes a curved slab.
     */
    RawImage curved(final List<double[]> path, final double[] up, final double s, final double offset, double thickness, final int mode) {
        // Points exactly s apart along the whole path, so a length measured along the image is the length along the
        // curve (rounding each drawn segment to whole steps stretched or shrank it, most with closely placed points).
        final List<double[]> pts = new ArrayList<>(), nrm = new ArrayList<>();
        double next = 0;   // distance from the current segment's start to the next point
        for (int i = 0; i + 1 < path.size(); i++) {
            double[] a = path.get(i), b = path.get(i + 1);
            double L = len(sub(b, a));
            if (L < 1e-9) continue;
            double[] t = norm(sub(b, a));
            double[] side = norm(cross(up, t));
            for (; next <= L + 1e-9; next += s) { pts.add(add(a, mul(t, next))); nrm.add(side); }
            next -= L;
        }
        if (pts.isEmpty()) { pts.add(path.isEmpty() ? center : path.get(0)); nrm.add(new double[]{1, 0, 0}); }
        while (pts.size() < 2) { pts.add(pts.get(0)); nrm.add(nrm.get(0)); }
        final RawImage im = new RawImage();
        double[] r = range(up);
        final double tc = (r[0] + r[1]) / 2;
        im.w = Math.max(2, pts.size());
        im.h = Math.max(2, (int) Math.ceil((r[1] - r[0]) / s) + 1);
        im.rowSp = s; im.colSp = s;
        im.pix = new int[im.w * im.h];
        final int ns = slabSamples(thickness, mode);
        final double tstep = ns > 1 ? thickness / (ns - 1) : 0;
        final int H = im.h;
        parallelRows(im.w, new RowTask() {
            public void rows(int c0, int c1) {
                for (int c = c0; c < c1; c++) {
                    double[] p = pts.get(c), sd = nrm.get(c);
                    double[] base = add(p, mul(sd, offset));
                    // move base onto the top of the volume along up
                    double[] top = add(base, mul(up, (tc - dot(base, up)) + (H - 1) * s / 2.0));
                    double[] v0 = toVoxel(top), dv = dirVoxel(mul(up, -s)), dsd = dirVoxel(mul(sd, tstep));
                    for (int y = 0; y < H; y++) {
                        double px = v0[0] + y * dv[0], py = v0[1] + y * dv[1], pz = v0[2] + y * dv[2];
                        float val;
                        val = ns == 1 ? tri(px, py, pz) : slab(px, py, pz, dsd, ns, mode);
                        im.pix[y * im.w + c] = Math.round(val);
                    }
                }
            }
        });
        im.mono1 = mono1;
        describe(im);
        return im;
    }

    // ---- 3D rendering ----
    static final int R_MIP = 0, R_BONE = 1, R_SOFT = 2, R_VESSEL = 3, R_GRAY = 4;
    static final float[][] TINT = {{1, 1, 1}, {0.96f, 0.91f, 0.80f}, {0.95f, 0.76f, 0.66f}, {0.92f, 0.28f, 0.22f}, {0.9f, 0.9f, 0.9f}};

    /**
     * Ray casts the volume. yaw rotates about the patient's head-foot axis, pitch tilts toward the viewer.
     * MIP returns grayscale values (windowable); volume rendering returns color, with lo..hi as the opacity ramp.
     */
    RawImage render3D(double yaw, double pitch, double zoom, final int N, final int mode, final double lo, final double hi, final boolean fast) {
        double[] R0 = {1, 0, 0}, D0 = {0, 0, -1}, Z = {0, 0, 1};
        double[] R = rot(R0, Z, yaw), D = rot(D0, Z, yaw);
        D = rot(D, R, pitch);
        final double[] F = norm(cross(R, D));
        double ext = diag / Math.max(0.2, zoom);
        final double s = ext / N;
        final double step = minSp * (fast ? 2.0 : 0.8);
        final double[] start = add(add(center, mul(R, -ext / 2 + s / 2)), add(mul(D, -ext / 2 + s / 2), mul(F, -diag / 2)));
        final double[] v0 = toVoxel(start), du = dirVoxel(mul(R, s)), dvv = dirVoxel(mul(D, s)), df = dirVoxel(mul(F, step));
        final int steps = (int) Math.ceil(diag / step);
        final RawImage im = new RawImage();
        im.w = N; im.h = N; im.rowSp = s; im.colSp = s;
        im.pix = new int[N * N];
        im.rgb = mode != R_MIP;
        final float flo = (float) voxel(lo), fhi = Math.max(flo + 1, (float) voxel(hi));
        final float[] tint = TINT[Math.min(mode, TINT.length - 1)];
        final float stepScale = (float) (step / 1.0);
        final float bgF = bg;
        final double lenA = len(A), lenB = len(B), lenC = len(C);
        final double[] uA = norm(A), uB = norm(B), uC = norm(C);
        parallelRows(N, new RowTask() {
            public void rows(int y0, int y1) {
                double[] tr = new double[2];
                for (int y = y0; y < y1; y++) {
                    for (int x = 0; x < N; x++) {
                        double ox = v0[0] + x * du[0] + y * dvv[0], oy = v0[1] + x * du[1] + y * dvv[1], oz = v0[2] + x * du[2] + y * dvv[2];
                        int o = y * N + x;
                        if (!clip(ox, oy, oz, df, steps, tr)) { im.pix[o] = mode == R_MIP ? Math.round(bgF) : 0xFF000000; continue; }
                        int k0 = (int) Math.max(0, Math.floor(tr[0])), k1 = (int) Math.min(steps, Math.ceil(tr[1]));
                        if (mode == R_MIP) {
                            float m = bgF;
                            for (int k = k0; k <= k1; k++) {
                                double px = ox + k * df[0], py = oy + k * df[1], pz = oz + k * df[2];
                                float v = fast ? near(px, py, pz) : tri(px, py, pz);
                                if (v > m) m = v;
                            }
                            im.pix[o] = Math.round(m);
                        } else {
                            float cr = 0, cg = 0, cb = 0, ca = 0;
                            for (int k = k0; k <= k1 && ca < 0.97f; k++) {
                                double px = ox + k * df[0], py = oy + k * df[1], pz = oz + k * df[2];
                                float v = fast ? near(px, py, pz) : tri(px, py, pz);
                                if (v <= flo) continue;
                                float a = Math.min(1f, (v - flo) / (fhi - flo));
                                a = a * a * 0.5f;
                                a = 1f - (float) Math.pow(1f - a, stepScale);
                                // Gradient shading (central differences) so surfaces read as 3D.
                                float gx, gy, gz;
                                if (fast) { gx = near(px + 1, py, pz) - near(px - 1, py, pz); gy = near(px, py + 1, pz) - near(px, py - 1, pz); gz = near(px, py, pz + 1) - near(px, py, pz - 1); }
                                else { gx = tri(px + 1, py, pz) - tri(px - 1, py, pz); gy = tri(px, py + 1, pz) - tri(px, py - 1, pz); gz = tri(px, py, pz + 1) - tri(px, py, pz - 1); }
                                // Voxel-space gradient -> patient-space: scale by inverse voxel size so anisotropic stacks shade evenly.
                                gx /= (float) lenA; gy /= (float) lenB; gz /= (float) lenC;
                                double gl = Math.sqrt(gx * gx + gy * gy + gz * gz);
                                float shade = 0.35f;
                                if (gl > 1e-3) {
                                    double pgx = gx * uA[0] + gy * uB[0] + gz * uC[0], pgy = gx * uA[1] + gy * uB[1] + gz * uC[1], pgz = gx * uA[2] + gy * uB[2] + gz * uC[2];
                                    double pl = Math.sqrt(pgx * pgx + pgy * pgy + pgz * pgz);
                                    double lam = Math.abs((pgx * F[0] + pgy * F[1] + pgz * F[2]) / pl);
                                    shade = 0.25f + 0.65f * (float) lam + 0.25f * (float) Math.pow(lam, 24);
                                }
                                float w = (1 - ca) * a;
                                cr += w * tint[0] * shade; cg += w * tint[1] * shade; cb += w * tint[2] * shade;
                                ca += w;
                            }
                            int r = Math.min(255, (int) (cr * 255 * 1.05f)), g = Math.min(255, (int) (cg * 255)), b = Math.min(255, (int) (cb * 255));
                            im.pix[o] = 0xFF000000 | (r << 16) | (g << 8) | b;
                        }
                    }
                }
            }
        });
        describe(im);
        return im;
    }

    /** Slab-method ray/box intersection in voxel space; tr receives the step range. */
    boolean clip(double ox, double oy, double oz, double[] df, int steps, double[] tr) {
        double t0 = 0, t1 = steps;
        double[] o = {ox, oy, oz}, mx = {nx - 1, ny - 1, nz - 1};
        for (int a = 0; a < 3; a++) {
            if (Math.abs(df[a]) < 1e-12) { if (o[a] < 0 || o[a] > mx[a]) return false; continue; }
            double ta = (0 - o[a]) / df[a], tb = (mx[a] - o[a]) / df[a];
            if (ta > tb) { double t = ta; ta = tb; tb = t; }
            t0 = Math.max(t0, ta); t1 = Math.min(t1, tb);
            if (t0 > t1) return false;
        }
        tr[0] = t0; tr[1] = t1;
        return true;
    }

    interface RowTask { void rows(int y0, int y1); }

    static void parallelRows(int h, final RowTask t) {
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        if (cores <= 1 || h < 32) { t.rows(0, h); return; }
        // More parts than cores: rows through the body take far longer than rows through air, and with one part per
        // core most cores would wait for the slowest.
        int n = Math.min(h / 8, cores * 4);
        List<Callable<Void>> jobs = new ArrayList<>();
        int chunk = (h + n - 1) / n;
        for (int i = 0; i < n; i++) {
            final int a = i * chunk, b = Math.min(h, a + chunk);
            if (a >= b) break;
            jobs.add(new Callable<Void>() { public Void call() { t.rows(a, b); return null; } });
        }
        try { POOL.invokeAll(jobs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /**
     * Whether plane chips and in-viewer MPR are offered: stacks of 20 or more slices, not projection images
     * (ultrasound, angiography, fluoroscopy, radiographs, mammography and tomosynthesis). Shared by both apps so
     * they can't drift apart again.
     */
    public static boolean reformattable(Library.Series se) {
        if (se == null || se.slices().size() < 20) return false;
        String m = se.modality == null ? "" : se.modality;
        return !"US".equals(m) && !"XA".equals(m) && !"RF".equals(m) && !"CR".equals(m) && !"DX".equals(m) && !"MG".equals(m);
    }

    static final java.util.Map<String, java.lang.ref.WeakReference<Volume>> SHARED = new java.util.HashMap<>();
    static final java.util.Map<String, Object> BUILDING = new java.util.HashMap<>();

    /**
     * The series' volume, shared by every window that shows it (the viewer's MPR, the MPR window, 3D, spine labels):
     * built once while any of them holds it, instead of once per window. Two windows asking at the same time wait for
     * one build. Volumes are never changed after they are built, so sharing is safe.
     */
    static Volume shared(Library.Series series, Library.Progress prog) throws Exception {
        String key = series.uid + "#" + series.slices().size();
        Object lock;
        synchronized (SHARED) {
            java.lang.ref.WeakReference<Volume> r = SHARED.get(key);
            Volume v = r == null ? null : r.get();
            if (v != null) return v;
            lock = BUILDING.get(key);
            if (lock == null) { lock = new Object(); BUILDING.put(key, lock); }
        }
        synchronized (lock) {
            synchronized (SHARED) {
                java.lang.ref.WeakReference<Volume> r = SHARED.get(key);
                Volume v = r == null ? null : r.get();
                if (v != null) return v;
            }
            try {
                Volume v = build(series, prog);
                synchronized (SHARED) { SHARED.put(key, new java.lang.ref.WeakReference<>(v)); }
                return v;
            } finally { synchronized (SHARED) { BUILDING.remove(key); } }
        }
    }

    /** Builds a volume from a sorted series, downsampling in-plane if needed to fit memory. */
    static Volume build(Library.Series series, Library.Progress prog) throws Exception {
        // Values are first kept as whole numbers, as they nearly always are. Only when that would cut off high values
        // (PET) or round away the detail (maps of small fractions) are the images read again with a suitable scale.
        double[] fit = new double[2];
        Volume v = build(series, prog, null, fit);
        return v != null ? v : build(series, prog, fit, null);
    }

    /** scaling is {scale, shift}, or null for whole numbers: then null is returned, with the scaling needed in fit, when those won't do. */
    private static Volume build(Library.Series series, Library.Progress prog, double[] scaling, double[] fit) throws Exception {
        List<Library.SliceRef> sl = series.slices();
        int nz = sl.size();
        if (nz < 3) throw new Exception("MPR needs a series with at least 3 slices.");
        Library.Geo g0 = sl.get(0).geo(), gN = sl.get(nz - 1).geo();
        if (g0.orient == null || g0.pos == null) throw new Exception("This series has no position data, so it can't be reconstructed.");
        Library.ImageInfo i0 = sl.get(0).info;
        for (Library.SliceRef s : sl) {
            Library.Geo g = s.geo();
            if (g.orient == null || g.pos == null) throw new Exception("Some slices have no position data.");
            if (s.info.rows != i0.rows || s.info.cols != i0.cols) throw new Exception("Slices have different sizes; MPR needs a uniform stack.");
            for (int k = 0; k < 6; k++) if (Math.abs(g.orient[k] - g0.orient[k]) > 1e-3) throw new Exception("Slices have different orientations (a localizer or mixed series). Pick a single stack.");
        }
        double[] r = {g0.orient[0], g0.orient[1], g0.orient[2]}, c = {g0.orient[3], g0.orient[4], g0.orient[5]};
        double[] slab = mul(sub(gN.pos, g0.pos), 1.0 / (nz - 1));
        if (len(slab) < 1e-3) throw new Exception("All slices share one position; MPR is not possible.");
        int w = i0.cols, h = i0.rows, ds = 1;
        long budget = Library.bigJobBudget((long) w * h * nz * 2);
        while ((long) (w / ds) * (h / ds) * nz * 2 > budget && ds < 8) ds *= 2;
        int nx = w / ds, ny = h / ds;
        double sx = (g0.colSp > 0 ? g0.colSp : 1) * ds, sy = (g0.rowSp > 0 ? g0.rowSp : 1) * ds;
        final short[] vol = new short[nx * ny * nz];
        final double[] wcw = {Double.NaN, Double.NaN};
        final double sc = scaling == null ? 1 : scaling[0], sh = scaling == null ? 0 : scaling[1];
        final Library.Geo gm = sl.get(nz / 2).geo();
        final boolean[] mono = {false};
        // {lowest and highest value, lowest and highest stored number}, whether any value has a fraction or its own rescale
        final double[] span = {Double.MAX_VALUE, -Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE};
        final boolean[] kind = {false, false};
        // Group volume slices by file so each file is read and parsed once, then decode files in parallel.
        java.util.LinkedHashMap<File, List<int[]>> byFile = new java.util.LinkedHashMap<>();
        for (int k = 0; k < nz; k++) {
            Library.SliceRef s = sl.get(k);
            List<int[]> l = byFile.get(s.info.file);
            if (l == null) { l = new ArrayList<>(); byFile.put(s.info.file, l); }
            l.add(new int[]{k, k});
        }
        final java.util.concurrent.atomic.AtomicInteger done = new java.util.concurrent.atomic.AtomicInteger();
        final String[] failure = {null};
        final int fnx = nx, fny = ny, fds = ds, fnz = nz;
        final List<Library.SliceRef> fsl = sl;
        final Library.Progress fprog = prog;
        final Library.Geo g0f = g0;
        List<Callable<Void>> jobs = new ArrayList<>();
        for (final java.util.Map.Entry<File, List<int[]>> e : byFile.entrySet()) {
            jobs.add(new Callable<Void>() {
                public Void call() {
                    try {
                        Dicom.DataSet dset = Dicom.parse(Library.readFile(e.getKey()));
                        for (int[] kk : e.getValue()) {
                            if (failure[0] != null) return null;
                            Library.SliceRef s = fsl.get(kk[1]);
                            RawImage im = PixelDecoder.decode(dset, s.frame);
                            if (im.rgb) { failure[0] = "MPR works on grayscale series only."; return null; }
                            Library.Geo g = s.geo();
                            double slope = g.slope, icpt = g.intercept;
                            GrayLut lut = dset.has(0x00283000) ? GrayLut.read(dset.item(0x00283000, 0), dset.getInt(0x00280103, 0) == 1) : null;
                            if (kk[0] == fnz / 2) {
                                im.slope = slope; im.intercept = icpt; im.wc = g.wc; im.ww = g.ww; im.computeRange();
                                try { GrayLut.readDisplay(dset, s.frame, im); } catch (Exception ignored) { }
                                mono[0] = im.mono1 || im.presInverse;
                                double[] dw = im.defaultWindow();
                                wcw[0] = dw[0]; wcw[1] = dw[1];
                            }
                            int base = kk[0] * fnx * fny;
                            double v0 = Double.MAX_VALUE, v1 = -Double.MAX_VALUE;
                            int s0 = Integer.MAX_VALUE, s1 = Integer.MIN_VALUE;
                            for (int y = 0; y < fny; y++) {
                                int row = (y * fds) * im.w;
                                for (int x = 0; x < fnx; x++) {
                                    int raw = im.pix[row + x * fds];
                                    double v = lut != null ? lut.at(raw) : raw * slope + icpt;
                                    if (raw < s0) s0 = raw;
                                    if (raw > s1) s1 = raw;
                                    if (v < v0) v0 = v;
                                    if (v > v1) v1 = v;
                                    vol[base + y * fnx + x] = (short) Math.max(-32768, Math.min(32767, Math.round((v - sh) / sc)));
                                }
                            }
                            synchronized (span) {
                                span[0] = Math.min(span[0], v0); span[1] = Math.max(span[1], v1); span[2] = Math.min(span[2], s0); span[3] = Math.max(span[3], s1);
                                if (lut == null && (slope != Math.rint(slope) || icpt != Math.rint(icpt))) kind[0] = true;
                                if (lut != null || slope != g0f.slope || icpt != g0f.intercept) kind[1] = true;
                            }
                            int d = done.incrementAndGet();
                            if (fprog != null && d % 8 == 0) fprog.update(d, fnz, "Building volume");
                        }
                    } catch (OutOfMemoryError oom) {
                        failure[0] = "Not enough memory to build this volume.";
                    } catch (Throwable t) {
                        failure[0] = "Couldn't read a slice: " + t.getMessage();
                    }
                    return null;
                }
            });
        }
        try { POOL.invokeAll(jobs); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw new Exception("Stopped."); }
        if (failure[0] != null) throw new Exception(failure[0]);
        double wc = wcw[0], ww = wcw[1];
        String units = gm.units;
        if (scaling == null && !"HU".equals(units) && (span[0] < -32768 || span[1] > 32767 || (kind[0] && span[1] - span[0] < 2000 && span[1] > span[0]))) {
            // one rescale for the whole series: keep the stored numbers themselves, exactly
            if (!kind[1] && g0.slope > 0 && span[2] >= -32768 && span[3] <= 32767) { fit[0] = g0.slope; fit[1] = g0.intercept; }
            else { fit[0] = (span[1] - span[0]) / 32000; fit[1] = span[0]; }
            return null;
        }
        double[] O = g0.pos.clone();
        // Each slice's true distance along the stack. Voxel k sits at O + k·step, so slices that aren't evenly spaced
        // (a missing slice, multi-block helical scans) are resampled onto an even grid from their real positions:
        // otherwise every distance, angle and area on the reformats, and STL exports, would be off.
        double[] n = mul(slab, 1.0 / len(slab));
        double[] t = new double[nz];
        for (int k = 0; k < nz; k++) t[k] = dot(sub(sl.get(k).geo().pos, g0.pos), n);
        double mean = len(slab), worst = 0, maxGap = 0;
        java.util.List<Double> gaps = new ArrayList<>();
        for (int k = 1; k < nz; k++) {
            double gk = t[k] - t[k - 1];
            if (gk < 1e-3) throw new Exception("Some slices share a position (several phases or repeated scans in one series), so MPR would mix them. Pick a series with one phase.");
            worst = Math.max(worst, Math.abs(gk - mean));
            maxGap = Math.max(maxGap, gk);
            gaps.add(gk);
        }
        short[] data = vol;
        int nzOut = nz;
        double[] step = slab;
        String note = null;
        if (worst > 0.1 * mean) {
            java.util.Collections.sort(gaps);
            double st = gaps.get(gaps.size() / 2);                  // the usual spacing
            double total = t[nz - 1];
            long plane = (long) nx * ny;
            nzOut = (int) Math.round(total / st) + 1;
            long cap = Math.max(nz, budget / 2 / Math.max(1, plane));   // the even grid may not need much more memory
            if (nzOut > cap) nzOut = (int) cap;
            st = total / (nzOut - 1);
            short[] out = new short[(int) (plane * nzOut)];
            int j = 0;
            for (int k = 0; k < nzOut; k++) {
                double z = k * st;
                while (j < nz - 2 && t[j + 1] < z) j++;
                double f = Math.max(0, Math.min(1, (z - t[j]) / (t[j + 1] - t[j])));
                int a = (int) (j * plane), b = (int) ((j + 1) * plane), o = (int) (k * plane);
                for (int q = 0; q < plane; q++) out[o + q] = (short) Math.round(data[a + q] + f * (data[b + q] - data[a + q]));
            }
            data = out;
            step = mul(n, st);
            note = String.format(java.util.Locale.ROOT, "The slices weren't evenly spaced (largest gap %.1f mm, usual %.1f mm), so they were placed at their true positions.", maxGap, gaps.get(gaps.size() / 2));
        }
        Volume v = new Volume(data, nx, ny, nzOut, O, mul(r, sx), mul(c, sy), step);
        v.defWc = wc; v.defWw = ww; v.units = units;
        v.ct = "CT".equals(series.modality) && "HU".equals(units);
        v.scale = sc; v.shift = sh; v.suv = gm.suv; v.mono1 = mono[0];
        v.downsample = ds;
        v.unevenSpacing = note != null;
        v.spacingNote = note;
        // a gap of several slices is filled by blending its neighbours: fine for orientation, not for measuring there
        v.bigGap = maxGap > 2.5 * (gaps.isEmpty() ? mean : gaps.get(gaps.size() / 2));
        return v;
    }

    int downsample = 1;
    boolean unevenSpacing, bigGap;
    /** Why and how the slices were resampled, for the user; null when they were evenly spaced. */
    String spacingNote;
}
