/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.swing.*;

/**
 * Scrolls and plays a stack whose images take longer to read than the time between two steps, on a (virtual) screen.
 * The number on the image must always be that of the image itself (each one carries its own number in a pixel), a long
 * scroll must keep moving, playing must show every image in order, and an unread image must not be drawn on.
 */
public final class DeskMotionTest {
    static int fails;
    static void check(boolean ok, String what) { System.out.println((ok ? "  ok  " : "  FAILED  ") + what); if (!ok) fails++; }
    static void on(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); }

    /** n images that take ms to read, one at a time; image i holds i + 1 in every pixel. */
    static final class Slow implements SliceProvider {
        final int n, ms;
        final RawImage[] got;
        final ExecutorService ex = Executors.newSingleThreadExecutor(Library.daemon("slow"));
        Slow(int n, int ms) { this.n = n; this.ms = ms; got = new RawImage[n]; }
        public int count() { return n; }
        public RawImage image(int i) { RawImage r = new RawImage(); r.w = r.h = 64; r.pix = new int[64 * 64]; java.util.Arrays.fill(r.pix, i + 1); r.computeRange(); return r; }
        public double[] orientation(int i) { return null; }
        public double[] position(int i) { return null; }
        public String frameOfRef() { return null; }
        public String[] patientLines() { return new String[0]; }
        public String[] studyLines() { return new String[0]; }
        public String sliceInfo(int i) { return ""; }
        public Set<Integer> keyImages() { return new java.util.HashSet<>(); }
        public Library.SliceRef ref(int i) { return null; }
        public String seriesName() { return "slow"; }
        public int seriesNumber() { return 1; }
        public boolean async() { return true; }
        public RawImage peek(int i) { return null; }
        public void load(int i, Library.Done cb) {
            ex.submit(() -> {
                if (cb instanceof Library.Wanted && !((Library.Wanted) cb).wanted()) return;
                try { Thread.sleep(ms); } catch (InterruptedException e) { return; }
                cb.done(image(i), null);
            });
        }
    }

    /** What a viewer sees after every repaint: {number drawn, number in the image}. */
    static List<int[]> seen = new ArrayList<>();
    static void watch(DeskView d) {
        RepaintManager.setCurrentManager(new RepaintManager() {
            public void paintDirtyRegions() { super.paintDirtyRegions(); if (d.img != null) seen.add(new int[]{d.index + 1, d.img.pix[0]}); }
        });
    }
    static int changes() { int c = 0; for (int i = 1; i < seen.size(); i++) if (seen.get(i)[1] != seen.get(i - 1)[1]) c++; return c; }
    static int wrong() { int c = 0; for (int[] s : seen) if (s[0] != s[1]) c++; return c; }

    public static void main(String[] a) throws Exception {
        File data = new File(a[0], "motion-data");
        System.setProperty("insula.data", data.getAbsolutePath());
        DeskPlatform pl = new DeskPlatform();
        Platform.set(pl);
        pl.prefs("insula").edit().putBoolean("disclaimer", true).putBoolean("desk_viewer_tips2", true).putInt("fps", 25).commit();
        Library.init(pl.data, pl.cache);
        Library.scan((d, t, m) -> { });
        DemoStudy.create(null);
        on(() -> { DeskUi.install(); DeskViewer.open(Library.study(DemoStudy.studyUid(1)), null); });
        Thread.sleep(1500);
        DeskViewer v = DeskViewer.OPEN.get(DemoStudy.studyUid(1));
        DeskView d = v.av();
        watch(d);

        System.out.println("Scrolling past images that take 60 ms each to read");
        on(() -> { d.setProvider(new Slow(400, 60), 0); });
        Thread.sleep(300);
        on(seen::clear);
        for (int i = 1; i <= 150; i++) { int to = i; on(() -> d.setIndex(to)); Thread.sleep(10); }
        int[] r = new int[3];
        on(() -> { r[0] = changes(); r[1] = wrong(); r[2] = seen.size(); });
        check(r[0] >= 12, "the picture keeps moving while scrolling: " + r[0] + " images shown on the way");
        check(r[1] == 0, "the number always belongs to the image: wrong in " + r[1] + " of " + r[2] + " repaints");
        Thread.sleep(400);
        on(() -> r[0] = d.img.pix[0]);
        check(r[0] == 151 && d.index == 150, "it ends on the image asked for");

        System.out.println("Playing 25 images a second that take 60 ms each to read");
        on(() -> { d.setIndex(0); });
        Thread.sleep(400);
        on(() -> { seen.clear(); v.setLoop(true); });
        Thread.sleep(3000);
        on(() -> v.setLoop(false));
        on(() -> {
            int skipped = 0;
            for (int i = 1; i < seen.size(); i++) { int s = seen.get(i)[1] - seen.get(i - 1)[1]; if (s > 1) skipped += s - 1; if (s < 0) skipped++; }
            r[0] = changes(); r[1] = wrong(); r[2] = skipped;
        });
        check(r[0] >= 20 && r[2] == 0, "every image is shown, in order: " + r[0] + " images, " + r[2] + " left out");
        check(r[1] == 0, "the number always belongs to the image: wrong in " + r[1] + " repaints");

        System.out.println("Drawing while the next image is being read");
        on(() -> { d.setIndex(10); }); Thread.sleep(300);
        on(() -> {
            d.setTool(DeskView.T_LENGTH);
            d.setIndex(11);                                    // asked for, not there yet
            d.down(d.getWidth() / 2f, d.getHeight() / 2f);     // drawn on image 11 of the stack (index 10)
            d.move(d.getWidth() / 2f + 60, d.getHeight() / 2f, 60, 0);
            r[0] = d.annotations().size();
        });
        Thread.sleep(300);
        on(() -> { d.up(d.getWidth() / 2f + 60, d.getHeight() / 2f); r[1] = d.annotations().size(); d.setIndex(10); });
        Thread.sleep(300);
        on(() -> r[2] = d.annotations().size());
        check(r[0] == 1 && r[1] == 0 && r[2] == 0, "an unfinished measurement never lands on another image");

        System.out.println("Zoom");
        on(() -> { d.setTool(DeskView.T_SCROLL); d.zoom = 3; d.panX = 200; d.resetView(); });
        float half = d.zoom;
        Thread.sleep(500);
        check(half > 1 && d.zoom == 1 && d.panX == 0, "back to full view in one movement, exactly");
        Motion.reduced = true;
        on(() -> { d.zoom = 3; d.resetView(); r[0] = Math.round(d.zoom * 100); });
        check(r[0] == 100, "at once when the system asks for less motion");
        System.out.println(fails == 0 ? "DESKTOP MOTION TEST PASSED" : "DESKTOP MOTION TEST FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
