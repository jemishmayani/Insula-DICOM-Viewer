/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Runs the spine and rib labels (Spine.label: the same bone separation and labelling the app uses) on CT volumes stored as
 * raw int16 plus a JSON header, and writes what was found for spine_score.py to compare with the true levels.
 * The volume is resampled the way the app does it for labels (Vol3D quality tier 2, and the 3 mm grid of the vertebra network).
 *
 * Header (base.json): nx, ny, nz; sp [mm x, y, z]; origin [patient mm of voxel 0,0,0]; the raw data (base.raw,
 * little-endian, x fastest) must already be in patient order: x towards the patient's left, y towards the back,
 * z towards the head (DICOM LPS).
 *
 * Usage: SpineEval <output.json> <case base path>... (a case that fails is reported with its error, not skipped)
 */
public class SpineEval {
    static Vol3D vol;

    /**
     * Text pictures of the tissue classes in a failed scan (for a log you can't download images from): the middle
     * axial slice and the sagittal slice through the middle. ' ' background, '.' soft tissue, 'v' vessel, '#' bone,
     * 'o' lung or air inside the body.
     */
    static String params;
    static void pictures(Vol3D v) {
        System.out.println("  thresholds: " + params);
        int[] h = new int[3000]; long m = 0;                       // CT values of body voxels, -1000..1999 HU
        for (int i = 0; i < v.n(); i++) if (v.hu[i] > -500) { h[Math.max(0, Math.min(2999, v.hu[i] + 1000))]++; m++; }
        StringBuilder q = new StringBuilder("  body CT values (HU) at percentiles 10/50/90/97/99/99.9:");
        for (double f : new double[]{.1, .5, .9, .97, .99, .999}) { long acc = 0; int b = 0; while (b < 2999 && (acc += h[b]) < f * m) b++; q.append(' ').append(b - 1000); }
        long bone = 0; for (int i = 0; i < v.n(); i++) if (v.labels[i] == Seg.BONE) bone++;
        System.out.println(q + "; bone " + Math.round(1000.0 * bone / Math.max(1, m)) / 10.0 + "% of body");
        int nx = v.nx, ny = v.ny, nz = v.nz;
        System.out.println("  size " + nx + "x" + ny + "x" + nz + " voxel " + Math.round(v.sx * 100) / 100.0 + " mm");
        int step = Math.max(1, Math.max(nx, ny) / 70);
        int k = nz / 2;
        System.out.println("  axial, middle slice (front at the top, patient's right on the left):");
        for (int j = 0; j < ny; j += step) {
            StringBuilder sb = new StringBuilder("  |");
            for (int i = 0; i < nx; i += step) sb.append(ch(v, i, j, k));
            System.out.println(sb);
        }
        int zs = Math.max(1, nz / 60);
        System.out.println("  sagittal, middle (head at the top, front on the left):");
        for (int kk = nz - 1; kk >= 0; kk -= zs) {
            StringBuilder sb = new StringBuilder("  |");
            for (int j = 0; j < ny; j += step) sb.append(ch(v, nx / 2, j, kk));
            System.out.println(sb);
        }
    }

    static char ch(Vol3D v, int i, int j, int k) {
        int c = v.labels[v.idx(i, j, k)] & 0x7F;
        return c == Seg.BG ? ' ' : c == Seg.BONE || c == Seg.CALCIUM ? '#' : c == Seg.LUNG ? 'o' : c == Seg.VESSEL ? 'v' : '.';
    }

    public static void main(String[] a) throws Exception {
        JSONArray out = new JSONArray();
        for (int i = 1; i < a.length; i++) {
            String base = a[i];
            JSONObject c = new JSONObject();
            c.put("case", new File(base).getName());
            long t0 = System.nanoTime();
            try {
                boolean prep = new File(base + ".prep.json").exists();   // a scan kept by spine_fetch.py
                Vol3D v = prep ? SpinePrep.vol(base) : load(base, 2);
                vol = v;
                params = Seg.estimate(v, false).summary;
                java.util.List<SpineNet.Named> ch = Boolean.getBoolean("spine.given") ? given(base)
                        : Spine.recognize(prep ? SpinePrep.net(base) : SpineNet.grid(SpinePrep.volume(base)), null);
                Spine.Result r = Spine.label(v, ch, null);
                c.put("voxel", v.sx);
                c.put("zRange", new JSONArray(new double[]{v.origin[2], v.origin[2] + (v.nz - 1) * v.sz}));
                c.put("uncertain", r.uncertain);
                c.put("anchor", r.anchor);
                c.put("note", r.note);
                JSONArray lv = new JSONArray();
                for (Spine.Level l : r.levels) {
                    JSONObject o = new JSONObject();
                    o.put("name", l.name);
                    o.put("c", new JSONArray(l.c));
                    o.put("halfH", l.halfH);
                    o.put("ribs", l.ribs); o.put("sure", l.sure);
                    lv.put(o);
                }
                c.put("levels", lv);
                c.put("ribs", r.ribs.size());
            } catch (Exception e) {
                c.put("error", String.valueOf(e.getMessage()));
                if (Boolean.getBoolean("spine.pictures") && vol != null) pictures(vol);
            }
            vol = null; params = null;
            c.put("seconds", (System.nanoTime() - t0) / 1e9);
            System.out.println(c.getString("case") + ": " + (c.has("error") ? "error: " + c.getString("error") : c.getJSONArray("levels").length() + " levels, " + c.getString("anchor")));
            out.put(c);
        }
        java.nio.file.Files.write(new File(a[0]).toPath(), out.toString(1).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * -Dspine.given=true: the vertebrae are given, not recognized. The network learned from patients and doesn't know the
     * synthetic scans, but everything after it can be checked on them. A thirteenth thoracic vertebra is given as looking
     * like L1, and those below it one lower: only its ribs can then show that the count is off.
     */
    static java.util.List<SpineNet.Named> given(String base) throws Exception {
        JSONArray g = new JSONObject(new String(Library.readFile(new File(base + "_gt.json")), StandardCharsets.UTF_8)).getJSONArray("levels");
        java.util.List<SpineNet.Peak> l = new java.util.ArrayList<>();
        java.util.Random rnd = new java.util.Random(1);
        boolean t13 = false;
        for (int i = 0; i < g.length(); i++) {
            String n = g.getJSONObject(i).getString("name");
            if (n.equals("S")) continue;
            int pos = 0;
            while (!SpineNet.nameOf(pos).equals(n)) pos++;
            if (pos == SpineNet.T13) t13 = true;
            JSONArray c = g.getJSONObject(i).getJSONArray("c");
            l.add(SpineCountTest.peak(new double[]{c.getDouble(0), c.getDouble(1), c.getDouble(2)}, 0.8, t13 ? pos + 1 : pos, 0.35, rnd));
        }
        return SpineNet.count(l);
    }

    /** Loads the raw volume and resamples it isotropically within quality tier `tier`, keeping patient positions. */
    static Vol3D load(String base, int tier) throws Exception {
        JSONObject j = new JSONObject(new String(Library.readFile(new File(base + ".json")), StandardCharsets.UTF_8));
        int nx = j.getInt("nx"), ny = j.getInt("ny"), nz = j.getInt("nz");
        JSONArray sp = j.getJSONArray("sp"), or = j.getJSONArray("origin");
        double sx = sp.getDouble(0), sy = sp.getDouble(1), sz = sp.getDouble(2);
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
        // voxel i of the new grid samples source position (i + 0.5) * s / sx - 0.5, so its centre lies at:
        double[] org = {or.getDouble(0) + 0.5 * s - 0.5 * sx, or.getDouble(1) + 0.5 * s - 0.5 * sy, or.getDouble(2) + 0.5 * s - 0.5 * sz};
        Vol3D v = new Vol3D(mx, my, mz, s, s, s, org, true, 300, 800, -1024, 3071);
        for (int k = 0; k < mz; k++) for (int jj = 0; jj < my; jj++) for (int i = 0; i < mx; i++) {
            double gx = (i + 0.5) * s / sx - 0.5, gy = (jj + 0.5) * s / sy - 0.5, gz = (k + 0.5) * s / sz - 0.5;
            v.hu[v.idx(i, jj, k)] = (short) Math.round(VrtRealData.tri(src, nx, ny, nz, gx, gy, gz));
        }
        return v;
    }
}
