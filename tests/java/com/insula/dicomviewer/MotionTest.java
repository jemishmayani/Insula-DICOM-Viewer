/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.*;
import java.util.concurrent.*;

/** Timing of movement: playing keeps its speed and never leaves out an image, momentum, zooming, and quick pictures. */
public class MotionTest {
    static int fails = 0;
    static void check(String n, boolean ok, String d) { System.out.println((ok ? "PASS " : "FAIL ") + n + "  " + d); if (!ok) fails++; }

    /** Plays for secs on a screen refreshing hz times a second; drawing a frame takes cost(frame) ms. Returns the times. */
    static List<Double> play(double fps, double hz, double secs, java.util.function.IntToDoubleFunction cost) {
        Motion.Play p = new Motion.Play();
        double tick = 1000 / hz, now = 0, delay = 1000 / fps;
        List<Double> at = new ArrayList<>();
        p.start(now, delay);
        while (now < secs * 1000) {
            if (p.ready(now, tick / 2)) {
                at.add(now);
                p.shown(now, delay);
                double busy = now + cost.applyAsDouble(at.size());
                while (now + tick < busy) now += tick;
            }
            now += tick;
        }
        return at;
    }

    static double spread(List<Double> t) { double lo = 1e9, hi = 0; for (int i = 1; i < t.size(); i++) { double g = t.get(i) - t.get(i - 1); lo = Math.min(lo, g); hi = Math.max(hi, g); } return hi - lo; }

    public static void main(String[] a) throws Exception {
        // 1. Playing
        for (double fps : new double[]{7.5, 10, 24, 29.97, 30, 60}) {
            int n = play(fps, 60, 20, i -> 3).size();
            check("plays at " + fps + " a second", Math.abs(n - 20 * fps) <= 1.5, n + " images in 20 s");
        }
        check("30 a second is even on a 60 Hz screen", spread(play(30, 60, 10, i -> 3)) < 0.01, "");
        check("24 a second differs by at most one refresh", spread(play(24, 60, 10, i -> 3)) < 17, "");
        List<Double> slow = play(30, 60, 10, i -> 90);
        double min = 1e9;
        for (int i = 1; i < slow.size(); i++) min = Math.min(min, slow.get(i) - slow.get(i - 1));
        check("too slow to keep up: plays slower, never bunches images together", min >= 80 && slow.size() > 90, slow.size() + " images, shortest shown " + Math.round(min) + " ms");
        List<Double> hiccup = play(20, 60, 5, i -> i == 30 ? 400 : 2);
        min = 1e9;
        for (int i = 1; i < hiccup.size(); i++) min = Math.min(min, hiccup.get(i) - hiccup.get(i - 1));
        check("after a delay the next images aren't rushed", min >= 33, "shortest shown " + Math.round(min) + " ms");

        // 2. Momentum: one slice at most per refresh, always onwards, slowing down to a readable pace
        for (double v : new double[]{12, 60, 120, -120}) {
            Motion.Fling f = new Motion.Fling();
            f.start(v);
            int total = 0, back = 0, big = 0, ticks = 0, lastGap = 0, gap = 0;
            while (f.moving() && ticks++ < 2000) { int s = f.step(1 / 60.0); gap++; if (s != 0) { lastGap = gap; gap = 0; } total += s; if (s * v < 0) back++; if (Math.abs(s) > 1) big++; }
            check("flick at " + (int) v + " slices a second", back == 0 && big == 0 && total * v > 0 && ticks < 600 && lastGap >= 8, Math.abs(total) + " slices in " + ticks * 16 / 1000.0 + " s, the last after " + lastGap * 16 + " ms");
        }

        // 3. Zooming to a new place
        Motion.Glide g = new Motion.Glide();
        g.begin(0, 4, 300, -200, 1, 0, 0);
        double pz = 4, worst = 0;
        boolean down = true;
        for (int t = 16; t < Motion.MOVE_MS; t += 16) { double z = g.at(t)[0]; down &= z <= pz; worst = Math.max(worst, pz / z); pz = z; }
        double[] e = g.at(Motion.MOVE_MS);
        check("zoom glides one way and lands exactly", down && worst < 1.5 && e[0] == 1 && e[1] == 0 && e[2] == 0 && !g.on, String.format("largest step %.2fx", worst));
        Motion.reduced = true;
        g.begin(0, 4, 300, -200, 1, 0, 0);
        e = g.at(0);
        check("less motion: goes straight there", e[0] == 1 && e[1] == 0 && !g.on, "");
        Motion.reduced = false;

        // 4. Quick pictures: sized to the time they take
        Motion.Pace p = new Motion.Pace(40);
        double full = 1500 * 900, s = 0.24;
        for (int i = 0; i < 30; i++) { s = p.scale(full, 0.15, 0.6, 0.24); p.took(full * s * s * 0.0004, full * s * s); }
        check("size settles at what fits the time", full * s * s * 0.0004 <= 40 && full * (s + 0.05) * (s + 0.05) * 0.0004 > 40, "share of the window " + s);

        // 5. MPR: the quick picture and the full one are the same plane, and full quality always follows
        Volume v = MprPhantomTest.make(new double[]{-100, -100, -40}, new double[]{1, 0, 0}, new double[]{0, 1, 0}, new double[]{0, 0, 2.5}, 201, 201, 41);
        LivePlane l = new LivePlane(v);
        Volume.Plane pl = v.planeThrough(new double[]{10, -5, 15}, new double[]{1, 0, 0}, new double[]{0, 0, -1}, 512);
        RawImage quick = l.get(pl, 20, Volume.MIP, true), want = v.reslice(pl, 20, Volume.MIP);
        boolean rough = l.rough(), same = quick.w == want.w && quick.h == want.h && quick.rowSp == want.rowSp;
        RawImage better = l.full().call();
        check("quick MPR picture has the size and spacing of the full one", rough && same, quick.w + "x" + quick.h);
        check("the full picture replaces it, pixel for pixel", l.improve(quick, better) && !l.rough() && Arrays.equals(better.pix, want.pix), "");
        check("and is kept while nothing moves", l.get(v.planeThrough(new double[]{10, -5, 15}, new double[]{1, 0, 0}, new double[]{0, 0, -1}, 512), 20, Volume.MIP, true) == better, "");
        RawImage moved = l.get(v.planeThrough(new double[]{10, -4, 15}, new double[]{1, 0, 0}, new double[]{0, 0, -1}, 512), 20, Volume.MIP, true);
        check("a picture of an earlier position never comes back", !l.improve(better, want) && l.image() == moved, "");

        // 6. 3D keeps moving under the finger although each picture takes longer than the time between touches
        final ExecutorService worker = Executors.newSingleThreadExecutor(), ui = Executors.newSingleThreadExecutor();
        final int[] angle = {0};
        final List<Integer> shown = Collections.synchronizedList(new ArrayList<Integer>());
        final LiveRender<int[], Integer> live = new LiveRender<int[], Integer>(worker) {
            int[] prepare(boolean fast) { return new int[]{angle[0], fast ? 1 : 0}; }
            Integer draw(int[] j) throws Exception { for (int i = 0; i < (j[1] == 1 ? 3 : 60); i++) { Thread.sleep(10); if (stopped()) return null; } return j[0]; }
            void show(int[] j, Integer r) { shown.add(r); }
            void ui(Runnable r) { ui.execute(r); }
        };
        for (int i = 1; i <= 100; i++) { final int at = i; ui.execute(() -> { angle[0] = at; live.request(true); }); Thread.sleep(8); }
        int during = shown.size();
        ui.execute(() -> live.request(false));
        Thread.sleep(150);
        long t0 = System.nanoTime();
        ui.execute(() -> { angle[0] = 200; live.request(true); });   // turned again while the sharp picture is being drawn
        while (shown.get(shown.size() - 1) != 200 && System.nanoTime() - t0 < 2e9) Thread.sleep(2);
        double wait = (System.nanoTime() - t0) / 1e6;
        boolean order = true;
        for (int i = 1; i < shown.size(); i++) order &= shown.get(i) >= shown.get(i - 1);
        check("3D shows new pictures throughout a turn", during >= 12, during + " pictures during 100 touches");
        check("in order, ending where the finger is", order && shown.get(shown.size() - 1) == 200, "");
        check("a sharp picture makes way for the next turn", wait < 200, Math.round(wait) + " ms until the turned view shows");
        worker.shutdownNow(); ui.shutdownNow();

        // 7. The processor renderer steps over empty space without changing a pixel
        Vol3D v3 = Vol3D.from(v, 3);
        Seg.Params sp = Seg.estimate(v3);
        Seg.segment(v3, sp, new Seg.Progress() { public void update(String m, int pct) { } });
        boolean equal = true;
        for (int preset = 0; preset < 7; preset++) {
            VrtState st = new VrtState();
            st.defaults(true, sp.vessel);
            st.preset(preset, true);
            st.cam.rotate(0.7, 0.4);
            CpuVrt c = new CpuVrt(v3, st);
            int w = 90, h = 70;
            int[] fast = c.render(w, h, 1.5);
            CpuVrt.Row row = new CpuVrt.Row();
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                c.pixel(x, y, w, h, 1.5, null, row);
                equal &= fast[y * w + x] == (0xFF000000 | (CpuVrt.to8(row.out[0]) << 16) | (CpuVrt.to8(row.out[1]) << 8) | CpuVrt.to8(row.out[2]));
            }
        }
        check("3D pictures are the same with and without stepping over empty space", equal, "7 presets");

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        System.exit(fails > 0 ? 1 : 0);
    }
}
