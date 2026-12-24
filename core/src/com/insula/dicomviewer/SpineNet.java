/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/** Vertebra recognition on CT with a small neural network (assistive, not validated). */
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
}
