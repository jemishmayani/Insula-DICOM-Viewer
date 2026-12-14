/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;

/**
 * Exports the tissues shown in 3D as a binary STL surface for 3D printing and planning software. The chosen classes
 * (cut, clipped, and removed parts left out) form a mask, which is lightly smoothed and turned into triangles with
 * marching tetrahedra at the iso-level 0.5. Coordinates are millimetres in patient space (x left, y posterior, z head).
 */
final class Stl {
    interface Progress { void update(int pct); }

    private Stl() { }

    /** Classes worth exporting from the current view: visible and not nearly transparent. */
    static boolean[] defaultClasses(VrtState s) {
        boolean[] c = new boolean[8];
        for (int i = 1; i < 8; i++) c[i] = s.cls[i].visible && s.cls[i].opacity >= 0.2f;
        return c;
    }

    /** Writes the surface; step 1 = full volume resolution, 2 = half (smaller file). Returns the triangle count. */
    static long export(Vol3D v, VrtState s, boolean[] classes, int step, File out, Progress p) throws Exception {
        int nx = v.nx, ny = v.ny, nz = v.nz;
        // clip box in voxel indices
        int i0 = (int) Math.floor(s.clipLo[0] * nx), i1 = (int) Math.ceil(s.clipHi[0] * nx);
        int j0 = (int) Math.floor(s.clipLo[1] * ny), j1 = (int) Math.ceil(s.clipHi[1] * ny);
        int k0 = (int) Math.floor(s.clipLo[2] * nz), k1 = (int) Math.ceil(s.clipHi[2] * nz);
        // the grid has one empty sample around the clip box so surfaces close
        int gx = (i1 - i0) / step + 3, gy = (j1 - j0) / step + 3, gz = (k1 - k0) / step + 3;
        if ((long) gx * gy * gz > 60_000_000L) throw new Exception("The model is too large at this detail; choose Half detail or clip the volume first.");
        float[] f = new float[gx * gy * gz];
        int r = Math.max(1, step);   // box blur radius in voxels
        long inside = 0;
        for (int gk = 1; gk < gz - 1; gk++) {
            if (p != null && gk % 8 == 0) p.update(gk * 50 / gz);
            int kc = k0 + (gk - 1) * step;
            for (int gj = 1; gj < gy - 1; gj++) {
                int jc = j0 + (gj - 1) * step;
                for (int gi = 1; gi < gx - 1; gi++) {
                    int ic = i0 + (gi - 1) * step;
                    int cnt = 0, tot = 0;
                    for (int dk = -r; dk <= r; dk++) {
                        int k = kc + dk;
                        if (k < k0 || k >= k1) { tot += (2 * r + 1) * (2 * r + 1); continue; }
                        for (int dj = -r; dj <= r; dj++) {
                            int j = jc + dj;
                            if (j < j0 || j >= j1) { tot += 2 * r + 1; continue; }
                            int row = (k * ny + j) * nx;
                            for (int di = -r; di <= r; di++) {
                                int i = ic + di;
                                tot++;
                                if (i < i0 || i >= i1) continue;
                                int lab = v.labels[row + i];
                                if ((lab & Seg.REMOVED) != 0) continue;
                                int c = lab & 0x7F;
                                if (c < 8 && classes[c] && v.hu[row + i] >= s.cls[c].lo) cnt++;
                            }
                        }
                    }
                    float val = cnt / (float) tot;
                    f[(gk * gy + gj) * gx + gi] = val;
                    if (val >= 0.5f) inside++;
                }
            }
        }
        if (inside == 0) throw new Exception("Nothing to export: the chosen tissues are hidden, cut away, or empty.");
        double sxm = v.sx * step, sym = v.sy * step, szm = v.sz * step;
        double ox = v.origin[0] + (i0 - step) * v.sx, oy = v.origin[1] + (j0 - step) * v.sy, oz = v.origin[2] + (k0 - step) * v.sz;
        long tris = 0;
        try (RandomAccessFile raf = new RandomAccessFile(out, "rw")) {
            raf.setLength(0);
            OutputStream os = new BufferedOutputStream(new FileOutputStream(raf.getFD()), 1 << 20);
            byte[] head = new byte[84];
            byte[] title = "Insula DICOM Viewer 3D model (mm, patient coordinates)".getBytes("US-ASCII");
            System.arraycopy(title, 0, head, 0, title.length);
            os.write(head);
            Writer w = new Writer(os);
            // cube corners: (0,0,0) (1,0,0) (1,1,0) (0,1,0) (0,0,1) (1,0,1) (1,1,1) (0,1,1)
            int[][] cx = {{0, 0, 0}, {1, 0, 0}, {1, 1, 0}, {0, 1, 0}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}};
            int[][] tets = {{0, 5, 1, 6}, {0, 1, 2, 6}, {0, 2, 3, 6}, {0, 3, 7, 6}, {0, 7, 4, 6}, {0, 4, 5, 6}};
            double[][] pc = new double[8][3];
            float[] fc = new float[8];
            for (int k = 0; k < gz - 1; k++) {
                if (p != null && k % 8 == 0) p.update(50 + k * 50 / gz);
                for (int j = 0; j < gy - 1; j++)
                    for (int i = 0; i < gx - 1; i++) {
                        boolean anyIn = false, anyOut = false;
                        for (int c = 0; c < 8; c++) {
                            float val = f[((k + cx[c][2]) * gy + j + cx[c][1]) * gx + i + cx[c][0]];
                            fc[c] = val;
                            if (val >= 0.5f) anyIn = true; else anyOut = true;
                        }
                        if (!anyIn || !anyOut) continue;
                        for (int c = 0; c < 8; c++) {
                            pc[c][0] = ox + (i + cx[c][0]) * sxm; pc[c][1] = oy + (j + cx[c][1]) * sym; pc[c][2] = oz + (k + cx[c][2]) * szm;
                        }
                        for (int[] t : tets) tris += tet(w, pc, fc, t);
                    }
            }
            os.flush();
            raf.seek(80);
            raf.write(new byte[]{(byte) tris, (byte) (tris >> 8), (byte) (tris >> 16), (byte) (tris >> 24)});
        }
        if (p != null) p.update(100);
        return tris;
    }

    /** One tetrahedron: 0, 1, or 2 triangles, oriented to face out of the tissue. */
    static int tet(Writer w, double[][] pc, float[] fc, int[] t) throws java.io.IOException {
        int in = 0;
        for (int q = 0; q < 4; q++) if (fc[t[q]] >= 0.5f) in++;
        if (in == 0 || in == 4) return 0;
        int[] a = new int[4], b = new int[4];
        int na = 0, nb = 0;
        for (int q = 0; q < 4; q++) if (fc[t[q]] >= 0.5f) a[na++] = t[q]; else b[nb++] = t[q];
        if (na == 1 || na == 3) {
            int lone = na == 1 ? a[0] : b[0];
            int[] others = na == 1 ? new int[]{b[0], b[1], b[2]} : new int[]{a[0], a[1], a[2]};
            double[] p0 = cut(pc, fc, lone, others[0]), p1 = cut(pc, fc, lone, others[1]), p2 = cut(pc, fc, lone, others[2]);
            int in1 = na == 1 ? lone : others[0], out1 = na == 1 ? others[0] : lone;
            return w.tri(p0, p1, p2, pc[in1], pc[out1]) ? 1 : 0;
        }
        // two inside, two outside: a quad between the four cut edges
        double[] p0 = cut(pc, fc, a[0], b[0]), p1 = cut(pc, fc, a[0], b[1]), p2 = cut(pc, fc, a[1], b[1]), p3 = cut(pc, fc, a[1], b[0]);
        return (w.tri(p0, p1, p2, pc[a[0]], pc[b[0]]) ? 1 : 0) + (w.tri(p0, p2, p3, pc[a[0]], pc[b[0]]) ? 1 : 0);
    }

    static double[] cut(double[][] pc, float[] fc, int u, int v) {
        double fu = fc[u], fv = fc[v], t = Math.abs(fv - fu) < 1e-9 ? 0.5 : (0.5 - fu) / (fv - fu);
        t = Math.max(0, Math.min(1, t));
        return new double[]{pc[u][0] + t * (pc[v][0] - pc[u][0]), pc[u][1] + t * (pc[v][1] - pc[u][1]), pc[u][2] + t * (pc[v][2] - pc[u][2])};
    }

    static final class Writer {
        final OutputStream os;
        final byte[] rec = new byte[50];
        final java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(rec).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        Writer(OutputStream os) { this.os = os; }

        /** A triangle whose normal points from the inside point towards the outside point. */
        boolean tri(double[] a, double[] b, double[] c, double[] inside, double[] outside) throws java.io.IOException {
            double ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2], vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
            double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            double dot = nx * (outside[0] - inside[0]) + ny * (outside[1] - inside[1]) + nz * (outside[2] - inside[2]);
            double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (len < 1e-12) return false;
            if (dot < 0) { double[] t = b; b = c; c = t; nx = -nx; ny = -ny; nz = -nz; }
            bb.clear();
            bb.putFloat((float) (nx / len)); bb.putFloat((float) (ny / len)); bb.putFloat((float) (nz / len));
            for (double[] q : new double[][]{a, b, c}) { bb.putFloat((float) q[0]); bb.putFloat((float) q[1]); bb.putFloat((float) q[2]); }
            bb.putShort((short) 0);
            os.write(rec);
            return true;
        }
    }
}
