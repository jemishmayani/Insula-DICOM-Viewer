/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

/**
 * 3D VRT on a synthetic coronary CTA phantom: automatic tissue separation against known truth, manual edits and
 * undo, saved-state round trip, and CPU renders exported for comparison with the GPU shader (vrt_gpu_check.py).
 */
public class VrtTest {
    static int fails = 0;
    static void check(String n, boolean ok, String d) { System.out.println((ok ? "PASS " : "FAIL ") + n + "  " + d); if (!ok) fails++; }

    static final int NX = 160, NY = 140, NZ = 120;
    static byte[] truth;
    static final int T_AORTA = 20, T_COR = 21, T_PLAQUE = 22, T_SPINE = 23, T_BRIDGE = 24;   // finer truth codes
    static byte[] fine;

    static double sq(double a) { return a * a; }

    static Vol3D phantom() { return phantom(0, false); }

    /** @param fov radius (mm) of a circular field of view, 0 for none; outside it is scanner padding. @param table adds a CT table. */
    static Vol3D phantom(double fov, boolean table) { return phantom(fov, table, 0); }

    /** @param cradle 0 none, 1 a curved cradle behind the body on a foam pad, 2 the cradle touching the skin. */
    static Vol3D phantom(double fov, boolean table, int cradle) {
        Vol3D v = new Vol3D(NX, NY, NZ, 1, 1, 1, new double[]{-79.5, -69.5, -59.5}, true, 40, 400, -1024, 3071);
        truth = new byte[v.n()];
        fine = new byte[v.n()];
        Random rnd = new Random(7);
        float[] sharp = new float[v.n()];
        for (int k = 0; k < NZ; k++) for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
            double x = -79.5 + i, y = -69.5 + j, z = -59.5 + k;
            double hu; int t; int f = 0;
            if (sq(x / 75) + sq(y / 62) >= 1) { hu = -1000; t = Seg.BG; }
            else if (sq(x / 72) + sq(y / 59) >= 1) { hu = -100; t = Seg.SKIN; }
            else { hu = 40; t = Seg.ORGAN; }
            if (t == Seg.ORGAN) {
                if (sq((x - 35) / 28) + sq(y / 40) + sq((z - 10) / 50) < 1 || sq((x + 35) / 28) + sq(y / 40) + sq((z - 10) / 50) < 1) { hu = -850; t = Seg.LUNG; }
                if (sq((x - 5) / 37) + sq((y + 15) / 33) + sq(z / 43) < 1) { hu = -90; t = Seg.SKIN; }                          // epicardial fat
                if (sq((x - 5) / 32) + sq((y + 15) / 28) + sq(z / 38) < 1) { hu = 60; t = Seg.ORGAN; }                          // myocardium
                if (sq((x - 10) / 18) + sq((y + 12) / 15) + sq(z / 25) < 1) { hu = 380; t = Seg.VESSEL; }                       // LV cavity
                if (sq(x + 5) + sq(y + 25) < 144 && z > 10) { hu = 380; t = Seg.VESSEL; }                                     // ascending aorta
                double ra = Math.sqrt(sq(x + 20) + sq(y - 31));
                if (ra < 10) { hu = 380; t = Seg.VESSEL; f = T_AORTA; }                                                      // descending aorta
                double rs = Math.sqrt(sq(x) + sq(y - 45));
                if (rs < 14) { hu = rs >= 12 ? 900 : 250; t = Seg.BONE; f = T_SPINE; }                                       // vertebral body
                // thin partial-volume contact between the aorta and the spine, along the whole length
                if (t == Seg.ORGAN && ra < 11 && rs < 15) { hu = 320; f = T_BRIDGE; }
                if (Math.abs(x) < 10 && Math.abs(y + 56) < 4) { hu = 700; t = Seg.BONE; }                                       // sternum
                for (int r = -2; r <= 2; r++) {                                                                                 // ribs
                    double zr = r * 22 + 5;
                    if (Math.abs(z - zr) < 3.5 && Math.abs(Math.sqrt(sq(x / 66) + sq(y / 53)) - 1) * 60 < 3.5 && y > -45) { hu = 750; t = Seg.BONE; }
                }
                // coronary artery on the heart surface, with a calcified plaque
                for (double th = 0.3; th < 2.8; th += 0.02) {
                    double cx = 5 + 34.5 * Math.cos(th), cy = -15 - 30.5 * Math.sin(th), cz = -5 + 8 * th;
                    if (sq(x - cx) + sq(y - cy) + sq(z - cz) < sq(1.9)) {
                        boolean plaque = th > 1.40 && th < 1.62;
                        hu = plaque ? 1000 : 380; t = plaque ? Seg.CALCIUM : Seg.VESSEL; f = plaque ? T_PLAQUE : T_COR; break;
                    }
                }
            }
            if (table && y > 64.5 && y < 67.5 && Math.abs(x) < 60) { hu = 200; t = Seg.BG; }                                  // CT table
            if (cradle > 0 && y > 0) {                                                                                       // curved cradle
                double er = Math.sqrt(sq(x / 75) + sq(y / 62));
                double in = cradle == 1 ? 1.05 : 1.0, out = in + 0.06;
                if (er >= in && er < out) { hu = 250; t = Seg.BG; }
                else if (cradle == 1 && er >= 1.0 && er < in) { hu = -900; t = Seg.BG; }
            }
            if (table && t == Seg.BG && hu < -990 && y > 55 && y <= 64.5 && Math.abs(x) < 60) { hu = -900; t = Seg.BG; }     // mattress foam
            int x0 = v.idx(i, j, k);
            sharp[x0] = (float) hu;
            truth[x0] = (byte) t;
            fine[x0] = (byte) f;
        }
        // Scanner-like partial-volume blur (separable [1 2 1]/4 in each axis), then noise (sigma 18 HU)
        float[] a = sharp, b = new float[a.length];
        int[] strides = {1, NX, NX * NY}, dims = {NX, NY, NZ};
        for (int ax = 0; ax < 3; ax++) {
            for (int k = 0; k < NZ; k++) for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
                int x0 = v.idx(i, j, k), c = ax == 0 ? i : ax == 1 ? j : k, st = strides[ax];
                float lo = c > 0 ? a[x0 - st] : a[x0], hi = c < dims[ax] - 1 ? a[x0 + st] : a[x0];
                b[x0] = 0.25f * lo + 0.5f * a[x0] + 0.25f * hi;
            }
            float[] tmp = a; a = b; b = tmp;
        }
        for (int x0 = 0; x0 < a.length; x0++) v.hu[x0] = (short) Math.round(a[x0] + (a[x0] > -990 ? rnd.nextGaussian() * 18 : 0));
        if (fov > 0) for (int k = 0; k < NZ; k++) for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
            double x = -79.5 + i, y = -69.5 + j;
            if (x * x + y * y > fov * fov) { int x0 = v.idx(i, j, k); v.hu[x0] = -2048; truth[x0] = Seg.BG; fine[x0] = 0; }   // scanner padding
        }
        return v;
    }

    /** {centreline fraction labelled vessel or calcium, fraction over all voxels}. Centreline = all 6 neighbours inside. */
    static double[] centreline(Vol3D v, int code) {
        int in = 0, inOk = 0, all = 0, allOk = 0;
        for (int k = 1; k < v.nz - 1; k++) for (int j = 1; j < v.ny - 1; j++) for (int i = 1; i < v.nx - 1; i++) {
            int x = v.idx(i, j, k);
            if (fine[x] != code) continue;
            int c = v.labels[x] & 0x7F;
            boolean ok = c == Seg.VESSEL || c == Seg.CALCIUM;
            all++; if (ok) allOk++;
            if (fine[x - 1] == code && fine[x + 1] == code && fine[x - v.nx] == code && fine[x + v.nx] == code
                    && fine[x - v.nx * v.ny] == code && fine[x + v.nx * v.ny] == code) { in++; if (ok) inOk++; }
        }
        return new double[]{inOk / (double) Math.max(1, in), allOk / (double) Math.max(1, all)};
    }

    static String pct(double f) { return String.format("%.1f%%", f * 100); }

    /** Fractions kept (visible) or hidden after heart isolation:
     *  {chambers kept, coronary+plaque kept, myocardium kept, bone hidden, lung hidden, front chest wall hidden}. */
    static double[] isolationStats(Vol3D v) {
        long[] n = new long[6], ok = new long[6];
        for (int k = 0; k < NZ; k++) for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
            double x = -79.5 + i, y = -69.5 + j, z = -59.5 + k;
            int x0 = v.idx(i, j, k);
            boolean hidden = (v.labels[x0] & 0x80) != 0 || v.labels[x0] == Seg.BG;
            int c = -1;
            if (sq((x - 10) / 16) + sq((y + 12) / 13) + sq(z / 23) < 1) c = 0;
            else if (fine[x0] == T_COR || fine[x0] == T_PLAQUE) c = 1;
            else if (truth[x0] == Seg.ORGAN && sq((x - 5) / 30) + sq((y + 15) / 26) + sq(z / 36) < 1) c = 2;
            else if (truth[x0] == Seg.BONE) c = 3;
            else if (truth[x0] == Seg.LUNG && sq((x - 35) / 26) + sq(y / 38) + sq((z - 10) / 48) < 1 || truth[x0] == Seg.LUNG && sq((x + 35) / 26) + sq(y / 38) + sq((z - 10) / 48) < 1) c = 4;
            else if ((truth[x0] == Seg.ORGAN || truth[x0] == Seg.SKIN) && y < -50) c = 5;
            if (c < 0) continue;
            n[c]++;
            boolean good = c <= 2 ? !hidden : hidden;
            if (good) ok[c]++;
        }
        double[] r = new double[6];
        for (int c = 0; c < 6; c++) r[c] = n[c] == 0 ? Double.NaN : ok[c] / (double) n[c];
        return r;
    }

    static double recall(Vol3D v, int cls, int fineCode) {
        long n = 0, ok = 0;
        for (int x = 0; x < v.n(); x++) {
            boolean in = fineCode > 0 ? fine[x] == fineCode : (truth[x] == cls && fine[x] != T_BRIDGE);
            if (!in) continue;
            n++;
            if ((v.labels[x] & 0x7F) == cls) ok++;
        }
        return n == 0 ? Double.NaN : ok / (double) n;
    }

    static double share(Vol3D v, int fineCode, int cls) {
        long n = 0, c = 0;
        for (int x = 0; x < v.n(); x++) if (fine[x] == fineCode) { n++; if ((v.labels[x] & 0x7F) == cls) c++; }
        return c / (double) Math.max(1, n);
    }

    public static void main(String[] a) throws Exception {
        String work = System.getProperty("work", "tests/.work");
        File out = new File(work, "vrt");
        out.mkdirs();

        // Half-float conversion used for the GPU texture
        boolean halfOk = true;
        for (int hu = -1024; hu <= 3071; hu++) {
            float back = Vol3D.fromHalf(Vol3D.toHalf(hu));
            if (Math.abs(back - hu) > (Math.abs(hu) > 2048 ? 1.0 : 0.0)) { halfOk = false; break; }
        }
        check("HU values survive half-float upload (exact to 2048, within 1 HU above)", halfOk, "");

        long t0 = System.nanoTime();
        Vol3D v = phantom();
        Seg.Params p = Seg.estimate(v);
        check("contrast enhancement detected", p.contrast, p.summary);
        check("vessel threshold between soft tissue and blood pool", p.vessel > 100 && p.vessel < 330, String.format("%.0f HU", p.vessel));
        t0 = System.nanoTime();
        Seg.segment(v, p, null);
        long segMs = (System.nanoTime() - t0) / 1000000;
        System.out.printf("     separated %d voxels in %d ms%n", v.n(), segMs);
        double rb = recall(v, Seg.BONE, 0), rv = recall(v, Seg.VESSEL, 0), rl = recall(v, Seg.LUNG, 0), ro = recall(v, Seg.ORGAN, 0), rs = recall(v, Seg.SKIN, 0);
        check("bone found", rb >= 0.90, String.format("%.1f%%", rb * 100));
        check("vessels and chambers found", rv >= 0.90, String.format("%.1f%%", rv * 100));
        check("lungs found", rl >= 0.97, String.format("%.1f%%", rl * 100));
        check("organs and soft tissue found", ro >= 0.90, String.format("%.1f%%", ro * 100));
        check("skin and fat found", rs >= 0.80, String.format("%.1f%%", rs * 100));
        check("aorta touching the spine is not called bone", share(v, T_AORTA, Seg.BONE) < 0.05, String.format("%.1f%% of aorta labelled bone", share(v, T_AORTA, Seg.BONE) * 100));
        check("spine touching the aorta is not called vessel", share(v, T_SPINE, Seg.VESSEL) < 0.05, String.format("%.1f%% of spine labelled vessel", share(v, T_SPINE, Seg.VESSEL) * 100));
        int ribs = 0, ribsVessel = 0;
        for (int x = 0; x < v.n(); x++) if (truth[x] == Seg.BONE && fine[x] != T_SPINE) { ribs++; if ((v.labels[x] & 0x7F) == Seg.VESSEL) ribsVessel++; }
        check("ribs' blurred edges stay bone (no red rims), even where bone links to the aorta", ribsVessel < ribs * 0.03, String.format("%.1f%% of rib and sternum voxels labelled vessel", 100.0 * ribsVessel / ribs));
        double[] cor = centreline(v, T_COR);
        check("thin coronary artery: centreline kept as vessel", cor[0] >= 0.90, String.format("%.1f%% of centreline; %.1f%% including partial-volume edges", 100 * cor[0], 100 * cor[1]));
        long pc = 0, pcOk = 0;
        for (int x0 = 0; x0 < v.n(); x0++) {
            if (fine[x0] != T_PLAQUE) continue;
            int i = x0 % NX, j = (x0 / NX) % NY, k = x0 / (NX * NY);
            if (i == 0 || j == 0 || k == 0 || i == NX - 1 || j == NY - 1 || k == NZ - 1) continue;
            if (fine[x0 - 1] != T_PLAQUE || fine[x0 + 1] != T_PLAQUE || fine[x0 - NX] != T_PLAQUE || fine[x0 + NX] != T_PLAQUE || fine[x0 - NX * NY] != T_PLAQUE || fine[x0 + NX * NY] != T_PLAQUE) continue;
            pc++; if (v.labels[x0] == Seg.CALCIUM) pcOk++;
        }
        check("coronary calcification labelled calcium (core, as partial volume dilutes the edges)", pc > 0 && pcOk >= 0.9 * pc, pct(pcOk / (double) Math.max(1, pc)) + " of core; " + pct(share(v, T_PLAQUE, Seg.CALCIUM)) + " of all plaque voxels");

        // Manual edits
        byte[] before = v.labels.clone();
        int aortaSeed = v.idx(60, 100, 60);   // x=-19.5, y=30.5, inside descending aorta
        Seg.IntList comp = Seg.component(v, aortaSeed);
        check("tapping a vessel selects its connected structure", comp.size > 5000 && (v.labels[aortaSeed] == Seg.VESSEL), comp.size + " voxels");
        Seg.Edit e1 = Seg.set(v, "Move to Selection", comp, false, Seg.SELECT);
        check("move to another class", v.labels[aortaSeed] == Seg.SELECT, "");
        Seg.Edit e2 = Seg.set(v, "Hide", comp, true, 0);
        check("hide keeps the class but marks removed", (v.labels[aortaSeed] & 0x80) != 0 && (v.labels[aortaSeed] & 0x7F) == Seg.SELECT, "");
        Seg.undo(v, e2); Seg.undo(v, e1);
        check("undo restores every voxel", java.util.Arrays.equals(before, v.labels), "");
        VrtState st = new VrtState();
        st.defaults(true, p.vessel);
        st.params = p;
        int W = 200, H = 200;
        float[] poly = {0, 0, W / 2f, 0, W / 2f, H, 0, H};         // left half of the screen (patient's right in anterior view)
        Seg.IntList cutL = Seg.cut(v, st.cam, poly, W, H, true);
        boolean allRight = true;
        double[] half = v.half();
        for (int c = 0; c < cutL.size; c += 97) { int x = cutL.a[c] % NX; if (x >= NX / 2 + 16) { allRight = false; break; } }
        Seg.Edit e3 = Seg.set(v, "Cut", cutL, true, 0);
        check("scalpel removes what's inside the drawn outline (patient's right side in front view)", allRight && cutL.size > v.n() / 5, cutL.size + " voxels");
        Seg.undo(v, e3);
        check("scalpel undo", java.util.Arrays.equals(before, v.labels), "");

        // Saved state round trip
        st.name = "Coronary review"; st.seriesUid = "1.2.3"; st.cam.rotate(0.6, -0.3); st.cls[Seg.BONE].visible = false; st.clipHi[2] = 0.8f; st.mode = VrtState.VRT;
        VrtState back = VrtState.fromJson(new JSONObject(st.json().toString()));
        check("saved state restores camera, classes, clip, and parameters", back.name.equals("Coronary review") && Math.abs(back.cam.R[4] - st.cam.R[4]) < 1e-9
                && !back.cls[Seg.BONE].visible && back.clipHi[2] == 0.8f && Math.abs(back.params.vessel - p.vessel) < 1e-9
                && java.util.Arrays.equals(back.table(-1024, 3071), st.table(-1024, 3071)), "");

        // Heart isolation (cardiac CTA)
        byte[] keep = v.labels.clone();
        Seg.IntList rm = Seg.isolateHeart(v, null);
        Seg.Edit iso = Seg.set(v, "Isolate heart", rm, true, 0);
        double[] hk = isolationStats(v);
        check("heart isolation keeps the heart chambers", hk[0] >= 0.99, pct(hk[0]));
        check("heart isolation keeps the coronary artery and its calcium", hk[1] >= 0.90, pct(hk[1]));
        check("heart isolation keeps the myocardium", hk[2] >= 0.90, pct(hk[2]));
        check("heart isolation hides spine, ribs, and sternum", hk[3] >= 0.99, pct(hk[3]) + " hidden");
        check("heart isolation hides the lungs", hk[4] >= 0.99, pct(hk[4]) + " hidden");
        check("heart isolation hides the front chest wall", hk[5] >= 0.90, pct(hk[5]) + " hidden");
        Seg.undo(v, iso);
        check("undo brings the whole chest back", java.util.Arrays.equals(keep, v.labels), "");

        // Curved cradle wrapping the back of the body, on a foam pad and touching the skin
        for (int mode = 1; mode <= 2; mode++) {
            Vol3D cv = phantom(0, false, mode);
            Seg.segment(cv, Seg.estimate(cv), null);
            long cr = 0, crLeft = 0;
            for (int k = 0; k < NZ; k++) for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
                double x = -79.5 + i, y = -69.5 + j;
                double er = Math.sqrt(sq(x / 75) + sq(y / 62)), in = mode == 1 ? 1.05 : 1.0;
                if (y > 2 && er >= in + 0.012 && er < in + 0.048) { cr++; if (cv.labels[cv.idx(i, j, k)] != Seg.BG) crLeft++; }
            }
            String how = mode == 1 ? "on a foam pad" : "touching the skin";
            check("curved cradle " + how + " removed", cr > 0 && crLeft <= cr / 100, crLeft + " of " + cr + " cradle voxels left");
            check("cradle " + how + ": body kept", recall(cv, Seg.BONE, 0) >= 0.95 && recall(cv, Seg.ORGAN, 0) >= 0.9 && recall(cv, Seg.LUNG, 0) >= 0.97,
                    "bone " + pct(recall(cv, Seg.BONE, 0)) + ", soft tissue " + pct(recall(cv, Seg.ORGAN, 0)) + ", lungs " + pct(recall(cv, Seg.LUNG, 0)));
            check("cradle " + how + ": thin coronary inside the body kept", share(cv, T_COR, Seg.VESSEL) + share(cv, T_COR, Seg.CALCIUM) >= 0.5,
                    pct(share(cv, T_COR, Seg.VESSEL) + share(cv, T_COR, Seg.CALCIUM)));
        }

        // Small circular field of view cutting through the lungs (as in cardiac CT), and a CT table
        Vol3D sv = phantom(60, false);
        Seg.segment(sv, Seg.estimate(sv), null);
        check("small field of view: lungs cut by the edge stay lungs", recall(sv, Seg.LUNG, 0) >= 0.97, pct(recall(sv, Seg.LUNG, 0)));
        long padAsTissue = 0;
        for (int x = 0; x < sv.n(); x++) if (sv.hu[x] <= -2000 && sv.labels[x] != Seg.BG) padAsTissue++;
        check("small field of view: scanner padding is background", padAsTissue == 0, padAsTissue + " voxels");
        Vol3D tv = phantom(0, true);
        Seg.segment(tv, Seg.estimate(tv), null);
        long tableLeft = 0, tableAll = 0;
        for (int k = 0; k < NZ; k++) for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
            double x = -79.5 + i, y = -69.5 + j;
            if (y > 64.5 && y < 66.5 && Math.abs(x) < 58) { tableAll++; if (tv.labels[tv.idx(i, j, k)] != Seg.BG) tableLeft++; }
        }
        check("CT table removed automatically", tableAll > 0 && tableLeft == 0, tableLeft + " of " + tableAll + " table voxels left");
        long foam = 0, foamLeft = 0;
        for (int k = 0; k < NZ; k++) for (int j = 0; j < NY; j++) for (int i = 0; i < NX; i++) {
            double x = -79.5 + i, y = -69.5 + j;
            if (y > 58 && y < 64 && Math.abs(x) < 55 && sq(x / 75) + sq(y / 62) >= 1.08) { foam++; if (tv.labels[tv.idx(i, j, k)] != Seg.BG) foamLeft++; }
        }
        check("mattress foam isn't shown as lung", foam > 0 && foamLeft <= foam / 100, foamLeft + " of " + foam + " foam voxels left");
        check("table removal keeps the body", recall(tv, Seg.BONE, 0) >= 0.95 && recall(tv, Seg.ORGAN, 0) >= 0.9, "bone " + pct(recall(tv, Seg.BONE, 0)) + ", soft tissue " + pct(recall(tv, Seg.ORGAN, 0)));
        v = phantom();
        Seg.segment(v, p, null);

        // CPU renders, exported for the GPU comparison
        JSONArray cases = new JSONArray();
        Object[][] views = {
                {"vrt_anterior", VrtState.VRT, 0.0, 0.0, 0},
                {"vrt_oblique", VrtState.VRT, 0.7, -0.35, 0},
                {"mip_anterior", VrtState.MIP, 0.0, 0.0, 0},
                {"surface_left", VrtState.SURFACE, Math.PI / 2, 0.0, 0},
                {"vrt_clipped", VrtState.VRT, 0.3, 0.0, 1}};
        int rw = 160, rh = 160;
        for (Object[] vw : views) {
            VrtState s = new VrtState();
            s.defaults(true, p.vessel);
            s.preset(0, true);
            s.cls[Seg.BONE].visible = true;
            s.mode = (Integer) vw[1];
            s.winC = 300; s.winW = 900;
            s.cam.rotate((Double) vw[2], (Double) vw[3]);
            if ((Integer) vw[4] == 1) { s.clipLo[1] = 0.25f; s.clipHi[2] = 0.7f; }
            if (s.mode == VrtState.SURFACE) s.cls[Seg.BONE].visible = true;
            long r0 = System.nanoTime();
            int[] img = new CpuVrt(v, s).render(rw, rh, 1.0);
            long rms = (System.nanoTime() - r0) / 1000000;
            String name = (String) vw[0];
            try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(new File(out, "cpu_" + name + ".bin"))))) {
                ByteBuffer bb = ByteBuffer.allocate(img.length * 4).order(ByteOrder.LITTLE_ENDIAN);
                for (int px : img) bb.putInt(px);
                o.write(bb.array());
            }
            JSONObject c = new JSONObject();
            c.put("name", name); c.put("w", rw); c.put("h", rh); c.put("mode", s.mode); c.put("vis", s.visMask());
            c.put("toModel", new JSONArray(toD(s.cam.toModel()))); c.put("zoom", s.cam.zoom); c.put("panX", s.cam.panX); c.put("panY", s.cam.panY);
            c.put("clipLo", new JSONArray(toD(s.clipLo))); c.put("clipHi", new JSONArray(toD(s.clipHi)));
            c.put("ka", s.ka); c.put("kd", s.kd); c.put("ks", s.ks); c.put("shin", s.shin); c.put("surface", s.surface);
            c.put("winC", s.winC); c.put("winW", s.winW); c.put("stepScale", 1.0);
            c.put("tf", "tf_" + name + ".bin");
            try (FileOutputStream o = new FileOutputStream(new File(out, "tf_" + name + ".bin"))) { o.write(s.table(v.huMin, v.huMax)); }
            int nonBg = 0; for (int px : img) if ((px & 0xFFFFFF) != 0) nonBg++;
            check("CPU render " + name + " shows the anatomy", nonBg > rw * rh / 10, nonBg + " lit pixels, " + rms + " ms");
            cases.put(c);
        }
        JSONObject meta = new JSONObject();
        meta.put("nx", NX); meta.put("ny", NY); meta.put("nz", NZ);
        meta.put("half", new JSONArray(half)); meta.put("huMin", v.huMin); meta.put("huMax", v.huMax);
        meta.put("cases", cases);
        try (FileOutputStream o = new FileOutputStream(new File(out, "meta.json"))) { o.write(meta.toString(1).getBytes("UTF-8")); }
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(new File(out, "vol.bin"))))) {
            ByteBuffer bb = ByteBuffer.allocate(v.n() * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (short s : v.hu) bb.putShort(s);
            o.write(bb.array());
        }
        try (FileOutputStream o = new FileOutputStream(new File(out, "lab.bin"))) { o.write(v.labels); }

        headCta();
        mrTests();

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    // ---------------- head and neck CT angiogram ----------------
    static final int H_WILLIS = 1, H_SINUS = 2, H_SKULL = 3, H_CAROTID = 4, H_VERT = 5, H_SHELL = 6;

    static double tube(double x, double y, double z, double[] a, double[] b) {
        double vx = b[0] - a[0], vy = b[1] - a[1], vz = b[2] - a[2];
        double t = ((x - a[0]) * vx + (y - a[1]) * vy + (z - a[2]) * vz) / (vx * vx + vy * vy + vz * vz);
        t = Math.max(0, Math.min(1, t));
        return Math.sqrt(sq(x - a[0] - t * vx) + sq(y - a[1] - t * vy) + sq(z - a[2] - t * vz));
    }

    /**
     * A head and neck CT angiogram: skull (tables and diploe) with a skull base and a foramen magnum, a clivus, brain,
     * the circle of Willis with its branches and the basilar artery (thin, and a small share of the scan, so no histogram
     * peak), venous sinuses lying against the inner table, carotid arteries in the neck, and a cervical vertebra.
     */
    static void headCta() {
        int nx = 170, ny = 170, nz = 150;
        Vol3D v = new Vol3D(nx, ny, nz, 1, 1, 1, new double[]{-74.5, -84.5, -74.5}, true, 40, 400, -1024, 3071);
        byte[] f = new byte[v.n()];
        float[] a = new float[v.n()];
        double[][] arteries = {   // from, to, radius (mm)
                {12, 0, -15, 48, 0, -8, 1.4}, {-12, 0, -15, -48, 0, -8, 1.4},          // middle cerebral arteries
                {3, -12, -15, 3, -50, 30, 1.2}, {-3, -12, -15, -3, -50, 30, 1.2},      // anterior cerebral arteries
                {0, 14, -50, 0, 12, -15, 1.6},                                          // vertebral-basilar, behind the clivus
                {18, -5, -31, 12, 0, -16, 2.2}, {-18, -5, -31, -12, 0, -16, 2.2}};     // carotids, skull base to the circle
        for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
            double x = -84.5 + i, y = -84.5 + j, z = -74.5 + k;
            double e = Math.sqrt(sq(x / 68) + sq(y / 82) + sq(z / 65));
            double s = (1 - e) * 70;                                   // depth below the skull's outer surface, about in mm
            double hu = -1000; int t = 0;
            if (z >= -25) {
                if (s < -5) hu = -1000;
                else if (s < 0) hu = 30;                               // scalp
                else if (s < 2 || (s >= 5 && s < 7)) { hu = 1400; t = H_SKULL; }   // outer and inner tables
                else if (s < 5) { hu = 450; t = H_SKULL; }            // diploe
                else {
                    hu = 35;                                           // brain
                    if (s < 8.5) t = H_SHELL;
                    boolean sss = Math.abs(x) < 4 && z > 35 && s < 14, transverse = y > 45 && Math.abs(z + 5) < 3 && s < 14;
                    if (sss || transverse) { hu = 300; t = H_SINUS; }
                    if (Math.abs(x) < 9 && y > 2 && y < 10 && z < -20) { hu = (Math.abs(x) > 7 || y < 4 || y > 8 || z > -22) ? 1300 : 400; t = H_SKULL; }   // clivus
                }
            } else if (z >= -31 && e < 1) {                            // skull base plate, with the foramen magnum and carotid canals
                boolean hole = sq(x) + sq(y - 14) < 225 || sq(Math.abs(x) - 18) + sq(y + 5) < 16;
                hu = hole ? 35 : 1300; t = hole ? 0 : H_SKULL;
            } else if (sq(x / 42) + sq((y - 10) / 42) < 1) {          // neck
                hu = 40;
                double rv = Math.sqrt(sq(x) + sq(y - 32));
                if (rv < 10) { hu = rv >= 8 ? 900 : 300; t = rv < 8 ? H_VERT : H_SKULL; }   // cervical vertebra
                for (int sgn = -1; sgn <= 1; sgn += 2)
                    if (tube(x, y, z, new double[]{sgn * 22, -5, -75}, new double[]{sgn * 18, -5, -31}) < 3) { hu = 400; t = H_CAROTID; }
                if (tube(x, y, z, new double[]{0, 14, -75}, new double[]{0, 14, -31}) < 1.6) hu = 400;   // vertebral artery (through the canal)
            }
            if (z >= -31) {
                double ring = Math.sqrt(sq(Math.sqrt(sq(x) + sq(y)) - 12) + sq(z + 15));
                boolean art = ring < 1.6;
                double core = ring - 1.6;
                for (double[] r : arteries) { double d = tube(x, y, z, new double[]{r[0], r[1], r[2]}, new double[]{r[3], r[4], r[5]}); if (d < r[6]) { art = true; core = Math.min(core, d - r[6]); } }
                if (art && (t == 0 || t == H_SHELL)) { hu = 400; t = core < -0.6 && z >= -20 ? H_WILLIS : 0; }
            }
            int x0 = v.idx(i, j, k);
            a[x0] = (float) hu; f[x0] = (byte) t;
        }
        float[] b = new float[a.length];
        int[] strides = {1, nx, nx * ny}, dims = {nx, ny, nz};
        for (int ax = 0; ax < 3; ax++) {
            for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                int x0 = v.idx(i, j, k), c = ax == 0 ? i : ax == 1 ? j : k, st = strides[ax];
                float lo = c > 0 ? a[x0 - st] : a[x0], hi = c < dims[ax] - 1 ? a[x0 + st] : a[x0];
                b[x0] = 0.25f * lo + 0.5f * a[x0] + 0.25f * hi;
            }
            float[] tmp = a; a = b; b = tmp;
        }
        Random rnd = new Random(11);
        for (int x0 = 0; x0 < a.length; x0++) v.hu[x0] = (short) Math.round(a[x0] + (a[x0] > -990 ? rnd.nextGaussian() * 15 : 0));
        Seg.Params p = Seg.estimate(v);
        check("head CTA: contrast found though the vessels are a small share of the scan", p.contrast, p.summary);
        check("head CTA: the spine labels' bone finder leaves the head rules out", Seg.cavities(v, Seg.estimate(v, false)) == null && !Seg.estimate(v, false).headVessels, "");
        Seg.segment(v, p, null);
        long[][] cnt = new long[8][8];
        for (int x0 = 0; x0 < v.n(); x0++) cnt[f[x0]][v.labels[x0] & 0x7F]++;
        java.util.function.BiFunction<Integer, Integer, Double> sh = (code, cls) -> { long tot = 0; for (long c : cnt[code]) tot += c; return cnt[code][cls] / (double) Math.max(1, tot); };
        check("head CTA: circle of Willis, its branches and the basilar artery above the skull base are vessels, not bone", sh.apply(H_WILLIS, Seg.VESSEL) >= 0.9,
                pct(sh.apply(H_WILLIS, Seg.VESSEL)) + " vessel, " + pct(sh.apply(H_WILLIS, Seg.BONE)) + " bone");
        check("head CTA: venous sinuses against the skull are vessels", sh.apply(H_SINUS, Seg.VESSEL) >= 0.6,
                pct(sh.apply(H_SINUS, Seg.VESSEL)) + " vessel, " + pct(sh.apply(H_SINUS, Seg.BONE)) + " bone (the layer touching the skull)");
        check("head CTA: skull, skull base and clivus are bone", sh.apply(H_SKULL, Seg.BONE) >= 0.97, pct(sh.apply(H_SKULL, Seg.BONE)));
        check("head CTA: no vessel-coloured shell on the inside of the skull", sh.apply(H_SHELL, Seg.VESSEL) < 0.02, pct(sh.apply(H_SHELL, Seg.VESSEL)) + " of the brain's outer layer");
        check("head CTA: carotid arteries in the neck are vessels", sh.apply(H_CAROTID, Seg.VESSEL) >= 0.9, pct(sh.apply(H_CAROTID, Seg.VESSEL)));
        check("head CTA: cervical vertebra's spongy bone is bone", sh.apply(H_VERT, Seg.BONE) >= 0.9, pct(sh.apply(H_VERT, Seg.BONE)));
    }

    // ---------------- MR ----------------
    static final int M_BRAIN = 1, M_SCALP = 2, M_FAT = 3, M_DIPLOE = 4, M_VESSEL = 5, M_FRAME = 6, M_CSF = 7;

    /** Smooths (a 1-2-1 blur along each axis, like a scanner's resolution) and adds noise. */
    static void blurInto(Vol3D v, float[] a, double noise, long seed) {
        int nx = v.nx, ny = v.ny, nz = v.nz;
        float[] b = new float[a.length];
        int[] strides = {1, nx, nx * ny}, dims = {nx, ny, nz};
        for (int ax = 0; ax < 3; ax++) {
            for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                int x0 = v.idx(i, j, k), c = ax == 0 ? i : ax == 1 ? j : k, st = strides[ax];
                float lo = c > 0 ? a[x0 - st] : a[x0], hi = c < dims[ax] - 1 ? a[x0 + st] : a[x0];
                b[x0] = 0.25f * lo + 0.5f * a[x0] + 0.25f * hi;
            }
            float[] tmp = a; a = b; b = tmp;
        }
        Random rnd = new Random(seed);
        for (int x0 = 0; x0 < a.length; x0++) v.hu[x0] = (short) Math.max(0, Math.round(a[x0] + rnd.nextGaussian() * noise));
    }

    /**
     * A head MRI: scalp with a bright fat layer, a dark skull with bright (fatty) diploe, a thin CSF layer, brain with
     * grey and white matter and ventricles, a skull base with the foramen magnum, the brainstem running down the spinal
     * canal, and neck. T1 after gadolinium: CSF dark, the sagittal sinus and the middle cerebral arteries bright. T2: CSF
     * bright, vessels dark (flow voids). The T1 also has a thin bright frame round the image, apart from the head.
     */
    static Vol3D mrHead(boolean t2, byte[] f) {
        int nx = 170, ny = 170, nz = 150;
        Vol3D v = new Vol3D(nx, ny, nz, 1, 1, 1, new double[]{-84.5, -84.5, -74.5}, false, 400, 800, 0, 1200);
        float[] a = new float[v.n()];
        double fat = t2 ? 800 : 900, muscle = 450, bone = 40, diploe = t2 ? 600 : 700, csf = t2 ? 950 : 80;
        double gm = t2 ? 600 : 450, wm = t2 ? 450 : 560, bright = t2 ? 60 : 950;
        for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
            double x = -84.5 + i, y = -84.5 + j, z = -74.5 + k;
            double e = Math.sqrt(sq(x / 68) + sq(y / 82) + sq(z / 65));
            double s = (1 - e) * 70;
            double val = 15; int t = 0;
            boolean base = z < -25;
            if (z >= -31 && s >= -6) {
                if (s < -2) { val = muscle; t = M_SCALP; }
                else if (s < 0) { val = fat; t = M_FAT; }
                else if (base) {                                     // skull base, with the foramen magnum
                    double rc = Math.sqrt(sq(x) + sq(y - 14));
                    if (s < 2) val = bone;
                    else if (rc < 6) { val = wm; t = M_BRAIN; }
                    else if (rc < 12) val = csf;
                    else val = bone;
                }
                else if (s < 2 || (s >= 5 && s < 7)) val = bone;
                else if (s < 5) { val = diploe; t = M_DIPLOE; }
                else if (s < 9) { val = csf; t = M_CSF; }
                else {
                    val = s < 13 ? gm : wm; t = M_BRAIN;
                    if (sq(Math.abs(x) - 10) / 16 + sq(y / 30) + sq((z - 15) / 12) < 1) { val = csf; t = M_CSF; }   // lateral ventricles
                }
                if (!base && Math.abs(x) < 4 && z > 35 && s >= 7 && s < 12) { val = bright; t = t2 ? t : M_VESSEL; }      // superior sagittal sinus
                for (int sgn = -1; sgn <= 1; sgn += 2)
                    if (!base && s > 9 && tube(x, y, z, new double[]{sgn * 8, 0, -15}, new double[]{sgn * 50, 0, -8}) < 1.8) { val = bright; t = t2 ? t : M_VESSEL; }   // middle cerebral arteries
            } else if (z < -31 && sq(x / 55) + sq((y - 5) / 62) < 1) {   // neck
                double rn = Math.sqrt(sq(x / 55) + sq((y - 5) / 62));
                val = rn > 0.94 ? fat : muscle; t = rn > 0.94 ? M_FAT : M_SCALP;
                double rc = Math.sqrt(sq(x) + sq(y - 14));
                if (rc < 6) { val = wm; t = 0; }                    // spinal cord
                else if (rc < 9) { val = csf; t = 0; }
                else if (rc < 13) { val = bone; t = 0; }
            }
            if (!t2 && (i == 3 || i == nx - 4) && k % 25 == 0 && j > 5 && j < ny - 5) { val = 900; t = M_FRAME; }   // frame round the image
            int x0 = v.idx(i, j, k);
            a[x0] = (float) val; f[x0] = (byte) t;
        }
        blurInto(v, a, 15, t2 ? 21 : 20);
        return v;
    }

    static void mrTests() {
        for (int t2 = 0; t2 <= 1; t2++) {
            String w = t2 == 1 ? "head MRI T2: " : "head MRI T1 with gadolinium: ";
            byte[] f = new byte[170 * 170 * 150];
            Vol3D v = mrHead(t2 == 1, f);
            Seg.Params p = Seg.estimate(v);
            check(w + "brain found inside the skull", p.summary.startsWith("Brain found"), p.summary);
            Seg.segment(v, p, null);
            long[][] cnt = new long[8][8];
            for (int x0 = 0; x0 < v.n(); x0++) cnt[f[x0]][v.labels[x0] & 0x7F]++;
            java.util.function.BiFunction<Integer, Integer, Double> sh = (code, cls) -> { long tot = 0; for (long c : cnt[code]) tot += c; return cnt[code][cls] / (double) Math.max(1, tot); };
            check(w + "brain is organ, not skin", sh.apply(M_BRAIN, Seg.ORGAN) >= 0.9, pct(sh.apply(M_BRAIN, Seg.ORGAN)) + " organ, " + pct(sh.apply(M_BRAIN, Seg.SKIN)) + " skin");
            check(w + "scalp and neck are skin, apart from the brain", sh.apply(M_SCALP, Seg.SKIN) >= 0.9, pct(sh.apply(M_SCALP, Seg.SKIN)) + " skin, " + pct(sh.apply(M_SCALP, Seg.ORGAN)) + " organ");
            check(w + "bright scalp fat is skin, not vessel", sh.apply(M_FAT, Seg.VESSEL) < 0.01 && sh.apply(M_FAT, Seg.SKIN) >= 0.8, pct(sh.apply(M_FAT, Seg.SKIN)) + " skin, " + pct(sh.apply(M_FAT, Seg.VESSEL)) + " vessel");
            check(w + "bright marrow in the skull is not vessel", sh.apply(M_DIPLOE, Seg.VESSEL) < 0.01, pct(sh.apply(M_DIPLOE, Seg.VESSEL)) + " vessel");
            if (t2 == 0) {
                check(w + "enhancing sinus and arteries are vessels", sh.apply(M_VESSEL, Seg.VESSEL) >= 0.7, pct(sh.apply(M_VESSEL, Seg.VESSEL)) + " vessel");
                check(w + "a frame drawn round the image is background", sh.apply(M_FRAME, Seg.BG) == 1.0, pct(sh.apply(M_FRAME, Seg.BG)) + " background");
            } else {
                long ves = 0; for (long[] row : cnt) ves += row[Seg.VESSEL];
                check(w + "bright CSF is not taken for vessels", ves == 0 && sh.apply(M_CSF, Seg.ORGAN) >= 0.8, ves + " vessel voxels; CSF " + pct(sh.apply(M_CSF, Seg.ORGAN)) + " organ");
            }
        }
        // An angiogram with its background removed: thin bright vessels on zero.
        {
            int nx = 120, ny = 120, nz = 80;
            Vol3D v = new Vol3D(nx, ny, nz, 0.6, 0.6, 0.6, new double[]{-36, -36, -24}, false, 300, 600, 0, 1000);
            float[] a = new float[v.n()];
            byte[] f = new byte[v.n()];
            double[][] arts = {{-25, 0, -20, -10, 0, 0, 2.0}, {25, 0, -20, 10, 0, 0, 2.0}, {0, 10, -24, 0, 5, 0, 1.4}, {-10, 0, 0, 10, 0, 0, 1.2}, {-10, 0, 0, -30, -5, 10, 1.0}, {10, 0, 0, 30, -5, 10, 1.0}};
            for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                double x = -36 + i * 0.6, y = -36 + j * 0.6, z = -24 + k * 0.6;
                for (double[] r : arts) if (tube(x, y, z, new double[]{r[0], r[1], r[2]}, new double[]{r[3], r[4], r[5]}) < r[6]) { a[v.idx(i, j, k)] = 900; f[v.idx(i, j, k)] = 1; }
            }
            blurInto(v, a, 0, 1);
            Seg.Params p = Seg.estimate(v);
            Seg.segment(v, p, null);
            long art = 0, ves = 0, other = 0;
            for (int x0 = 0; x0 < v.n(); x0++) { if (f[x0] == 1) { art++; if (v.labels[x0] == Seg.VESSEL) ves++; } else if (v.labels[x0] != Seg.BG && v.labels[x0] != Seg.VESSEL) other++; }
            check("MR angiogram without background: vessels are vessels", ves >= art * 0.95 && other == 0, pct(ves / (double) art) + " of vessel voxels; " + other + " voxels of other classes; " + p.summary);
        }
        // A thigh: muscle and fat round a femur whose fatty marrow sits inside dark cortex. Not a brain: plain bands.
        {
            int nx = 160, ny = 160, nz = 120;
            Vol3D v = new Vol3D(nx, ny, nz, 1, 1, 1, new double[]{-79.5, -79.5, -59.5}, false, 400, 800, 0, 1200);
            float[] a = new float[v.n()];
            for (int k = 0; k < nz; k++) for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {
                double r = Math.sqrt(sq(-79.5 + i) + sq(-79.5 + j)), rb = Math.sqrt(sq(-79.5 + i - 10) + sq(-79.5 + j));
                a[v.idx(i, j, k)] = (float) (r > 72 ? 15 : r > 64 ? 900 : rb < 17 ? 900 : rb < 22 ? 40 : 450);
            }
            blurInto(v, a, 15, 3);
            Seg.Params p = Seg.estimate(v);
            Seg.segment(v, p, null);
            check("thigh MRI: bone marrow inside cortex isn't taken for a brain (plain intensity bands)", p.summary.startsWith("Intensity bands") && Seg.classCount(v, Seg.SKIN) == 0, p.summary);
        }
    }

    static double[] toD(float[] f) { double[] d = new double[f.length]; for (int i = 0; i < f.length; i++) d[i] = f[i]; return d; }
}
