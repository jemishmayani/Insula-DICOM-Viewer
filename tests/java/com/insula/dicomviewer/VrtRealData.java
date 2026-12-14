/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Development tool, not part of the suite: runs tissue separation on a real CT volume (raw int16 + JSON header, made
 * from public sample data) and renders each preset and each tissue class on its own, for inspection.
 * Usage: VrtRealData <base path without extension> <output dir> [tier]
 */
public class VrtRealData {
    public static void main(String[] a) throws Exception {
        String base = a[0];
        File out = new File(a[1]);
        out.mkdirs();
        int tier = a.length > 2 ? Integer.parseInt(a[2]) : 1;
        Vol3D v = load(base, tier);
        System.out.println("Volume " + v.nx + "x" + v.ny + "x" + v.nz + " at " + String.format("%.2f", v.sx) + " mm");
        long t0 = System.nanoTime();
        Seg.Params p = Seg.estimate(v);
        Seg.segment(v, p, null);
        System.out.println(String.format("Segmented in %.1f s. %s", (System.nanoTime() - t0) / 1e9, p.summary));
        long[] cnt = new long[256];
        for (byte b : v.labels) cnt[b & 255]++;
        double vox = v.sx * v.sy * v.sz / 1000;
        for (int c = 0; c < 8; c++) System.out.println(String.format("  %-28s %10.0f mL", VrtState.CLASS_NAMES[c], cnt[c] * vox));
        String name = new File(base).getName();
        for (int pr = 0; pr < VrtState.PRESETS.length; pr++) {
            VrtState st = new VrtState();
            st.defaults(true, p.vessel);
            st.params = p;
            st.preset(pr, true);
            save(v, st, new File(out, name + "_preset" + pr + ".png"));
        }
        // Each class alone, in one flat colour, to see what it contains.
        for (int c = 1; c < 7; c++) {
            VrtState st = new VrtState();
            st.defaults(true, p.vessel);
            for (int i = 1; i < 8; i++) st.cls[i].visible = i == c;
            st.cls[c].opacity = Math.max(st.cls[c].opacity, 0.6f);
            save(v, st, new File(out, name + "_class" + c + ".png"));
            if (c == 3 || c == 4) { st.cam.leftSide(); save(v, st, new File(out, name + "_class" + c + "_side.png")); }
        }
    }

    static void save(Vol3D v, VrtState st, File f) throws Exception {
        int w = 480, h = 480;
        int[] px = new CpuVrt(v, st).render(w, h, 0.8);
        BufferedImage b = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        b.setRGB(0, 0, w, h, px, 0, w);
        ImageIO.write(b, "png", f);
    }

    /** Loads the raw volume, puts it in patient-aligned order (x left, y posterior, z head), and resamples it isotropically. */
    static Vol3D load(String base, int tier) throws Exception {
        JSONObject j = new JSONObject(new String(Library.readFile(new File(base + ".json")), StandardCharsets.UTF_8));
        int nx = j.getInt("nx"), ny = j.getInt("ny"), nz = j.getInt("nz");
        JSONArray sp = j.getJSONArray("sp"), dirs = j.getJSONArray("dirs");
        double sx = sp.getDouble(0), sy = sp.getDouble(1), sz = sp.getDouble(2);
        boolean fx = dirs.getJSONArray(0).getDouble(0) < 0, fy = dirs.getJSONArray(1).getDouble(1) < 0, fz = dirs.getJSONArray(2).getDouble(2) < 0;
        short[] src = new short[nx * ny * nz];
        try (RandomAccessFile r = new RandomAccessFile(base + ".raw", "r")) {
            byte[] d = new byte[(int) r.length()];
            r.readFully(d);
            ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(src);
        }
        double ex = nx * sx, ey = ny * sy, ez = nz * sz;
        int maxDim = Vol3D.TIERS[tier][0];
        long budget = Vol3D.TIERS[tier][1];
        double s = Math.max(Math.min(sx, Math.min(sy, sz)), Math.max(ex, Math.max(ey, ez)) / maxDim);
        while ((long) Math.ceil(ex / s) * (long) Math.ceil(ey / s) * (long) Math.ceil(ez / s) > budget) s *= 1.05;
        int mx = (int) Math.ceil(ex / s), my = (int) Math.ceil(ey / s), mz = (int) Math.ceil(ez / s);
        Vol3D v = new Vol3D(mx, my, mz, s, s, s, new double[]{0, 0, 0}, true, 300, 800, -1024, 3071);
        for (int k = 0; k < mz; k++) for (int jj = 0; jj < my; jj++) for (int i = 0; i < mx; i++) {
            double gx = (i + 0.5) * s / sx - 0.5, gy = (jj + 0.5) * s / sy - 0.5, gz = (k + 0.5) * s / sz - 0.5;
            if (fx) gx = nx - 1 - gx;
            if (fy) gy = ny - 1 - gy;
            if (fz) gz = nz - 1 - gz;
            v.hu[v.idx(i, jj, k)] = (short) Math.round(tri(src, nx, ny, nz, gx, gy, gz));
        }
        return v;
    }

    static double tri(short[] a, int nx, int ny, int nz, double x, double y, double z) {
        x = Math.max(0, Math.min(nx - 1, x)); y = Math.max(0, Math.min(ny - 1, y)); z = Math.max(0, Math.min(nz - 1, z));
        int x0 = (int) x, y0 = (int) y, z0 = (int) z, x1 = Math.min(x0 + 1, nx - 1), y1 = Math.min(y0 + 1, ny - 1), z1 = Math.min(z0 + 1, nz - 1);
        double u = x - x0, w = y - y0, t = z - z0;
        double c00 = a[(z0 * ny + y0) * nx + x0] * (1 - u) + a[(z0 * ny + y0) * nx + x1] * u;
        double c10 = a[(z0 * ny + y1) * nx + x0] * (1 - u) + a[(z0 * ny + y1) * nx + x1] * u;
        double c01 = a[(z1 * ny + y0) * nx + x0] * (1 - u) + a[(z1 * ny + y0) * nx + x1] * u;
        double c11 = a[(z1 * ny + y1) * nx + x0] * (1 - u) + a[(z1 * ny + y1) * nx + x1] * u;
        return (c00 * (1 - w) + c10 * w) * (1 - t) + (c01 * (1 - w) + c11 * w) * t;
    }
}
