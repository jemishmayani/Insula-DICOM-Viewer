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
 * Runs the spine and rib labels (Spine.detect, after the same bone separation the app uses) on CT volumes stored as
 * raw int16 plus a JSON header, and writes what was found for spine_score.py to compare with the true levels.
 * The volume is resampled the way the app does it for labels (Vol3D quality tier 2, about 2 mm voxels).
 *
 * Header (base.json): nx, ny, nz; sp [mm x, y, z]; origin [patient mm of voxel 0,0,0]; the raw data (base.raw,
 * little-endian, x fastest) must already be in patient order: x towards the patient's left, y towards the back,
 * z towards the head (DICOM LPS).
 *
 * Usage: SpineEval <output.json> <case base path>... (a case that fails is reported with its error, not skipped)
 */
public class SpineEval {
    public static void main(String[] a) throws Exception {
        JSONArray out = new JSONArray();
        for (int i = 1; i < a.length; i++) {
            String base = a[i];
            JSONObject c = new JSONObject();
            c.put("case", new File(base).getName());
            long t0 = System.nanoTime();
            try {
                Vol3D v = load(base, 2);
                Seg.segment(v, Seg.estimate(v), null);
                Spine.Result r = Spine.detect(v, null);
                c.put("voxel", v.sx);
                c.put("zRange", new JSONArray(new double[]{v.origin[2], v.origin[2] + (v.nz - 1) * v.sz}));
                c.put("method", r.method);
                c.put("uncertain", r.uncertain);
                c.put("anchor", r.anchor);
                c.put("note", r.note);
                JSONArray lv = new JSONArray();
                for (Spine.Level l : r.levels) {
                    JSONObject o = new JSONObject();
                    o.put("name", l.name);
                    o.put("c", new JSONArray(l.c));
                    o.put("halfH", l.halfH);
                    o.put("ribs", l.ribs);
                    lv.put(o);
                }
                c.put("levels", lv);
                c.put("ribs", r.ribs.size());
            } catch (Exception e) {
                c.put("error", String.valueOf(e.getMessage()));
            }
            c.put("seconds", (System.nanoTime() - t0) / 1e9);
            System.out.println(c.getString("case") + ": " + (c.has("error") ? "error: " + c.getString("error") : c.getJSONArray("levels").length() + " levels, " + c.getString("anchor")));
            out.put(c);
        }
        java.nio.file.Files.write(new File(a[0]).toPath(), out.toString(1).getBytes(StandardCharsets.UTF_8));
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
