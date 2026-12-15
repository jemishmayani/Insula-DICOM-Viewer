/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.Arrays;

/**
 * Digital subtraction angiography on a synthetic run (tests/python/make_dsa_phantom.py): the file's mask and timing
 * are read, logarithmic subtraction leaves only the vessels at their true contrast, a new mask frame and landmarking
 * work, and automatic pixel shift undoes patient movement.
 */
public class DsaTest {
    static int fails = 0;
    static void check(String n, boolean ok, String d) { System.out.println((ok ? "PASS " : "FAIL ") + n + "  " + d); if (!ok) fails++; }

    static final int W = 256;

    static double curve1(int x) { return 128 + 30 * Math.sin(x / 40.0); }
    static double curve2(int y) { return 200 + 10 * Math.cos(y / 30.0); }

    /** True for pixels well away from both vessels and from the image border. */
    static boolean background(int x, int y) {
        return Math.abs(y - curve1(x)) > 12 && Math.abs(x - curve2(y)) > 12 && x > 20 && x < W - 20 && y > 20 && y < W - 20;
    }

    /** The strongest value (furthest from zero) on vessel 1's centre line at column x. */
    static int vesselPeak(RawImage r, int x) {
        int yc = (int) Math.round(curve1(x)), m = 0;
        for (int y = yc - 1; y <= yc + 1; y++) { int v = r.pix[y * W + x]; if (Math.abs(v) > Math.abs(m)) m = v; }
        return m;
    }

    static double[] vesselStats(RawImage r) {
        double s = 0, s2 = 0; int n = 0;
        for (int x = 10; x < W - 10; x++) {
            if (Math.abs(x - curve2((int) Math.round(curve1(x)))) < 20) continue;   // where the vessels cross
            double v = vesselPeak(r, x); s += v; s2 += v * v; n++;
        }
        double mean = s / n;
        return new double[]{mean, Math.sqrt(Math.max(0, s2 / n - mean * mean))};
    }

    static double backgroundRms(RawImage r) {
        double s2 = 0; int n = 0;
        for (int y = 0; y < W; y++) for (int x = 0; x < W; x++) if (background(x, y)) { double v = r.pix[y * W + x]; s2 += v * v; n++; }
        return Math.sqrt(s2 / n);
    }

    static int backgroundP99(RawImage r) {
        int[] a = new int[W * W]; int n = 0;
        for (int y = 0; y < W; y++) for (int x = 0; x < W; x++) if (background(x, y)) a[n++] = Math.abs(r.pix[y * W + x]);
        Arrays.sort(a, 0, n);
        return a[(int) (n * 0.99)];
    }

    public static void main(String[] args) throws Exception {
        String work = System.getProperty("work", "tests/.work");
        Library.dir = new File(work, "dsa-lib");
        Library.dir.mkdirs();
        Library.ImageInfo info = Library.importBytes(Library.readFile(new File(work, "dsa/xa.dcm")), new int[3]);
        check("phantom imported", info != null, "");
        if (info == null) System.exit(1);

        // 1. What the file says
        check("mask frames read from the Mask Subtraction Sequence", Arrays.equals(info.maskFrames, new int[]{0, 1, 2}) && info.maskOp.equals("AVG_SUB"), Arrays.toString(info.maskFrames));
        check("pixel intensity relationship and viewing mode read", info.pixelRelation.equals("LIN") && info.viewMode.equals("SUB"), info.pixelRelation + " " + info.viewMode);
        check("frame time vector read", info.frameTimes != null && info.frameTimes.length == 24, info.frameTimes == null ? "none" : info.frameTimes.length + " values");

        Library.Series se = Library.series(info.seriesUid);
        SliceProvider.SeriesProvider base = new SliceProvider.SeriesProvider(se);
        check("subtraction offered and recommended for this run", Dsa.applicable(base) && Dsa.recommended(base), "");
        check("recorded speed: 66.7 ms early, 250 ms later", Math.abs(Dsa.frameDelay(base, 3) - 66.7) < 1e-6 && Dsa.frameDelay(base, 12) == 250 && Dsa.timed(base),
                Dsa.frameDelay(base, 3) + " / " + Dsa.frameDelay(base, 12) + " ms");

        Dsa dsa = new Dsa(base);
        Dsa.Provider p = new Dsa.Provider(dsa);
        Dsa.Run run = dsa.run(8);
        check("one run, logarithmic, mask from the file", dsa.runs.size() == 1 && run.log && run.maskLabel().equals("Mask: frames 1–3 averaged"), run.maskLabel());

        // 2. Logarithmic subtraction: only the vessels remain, at the same contrast over bone and soft tissue
        long t0 = System.nanoTime();
        RawImage f8 = p.image(8);
        long ms = (System.nanoTime() - t0) / 1000000;
        double[] vs = vesselStats(f8);
        int bg = backgroundP99(f8);
        check("background cancels (99% of pixels within 4)", bg <= 4, "p99 |value| = " + bg + ", " + ms + " ms for the first frame");
        check("vessel contrast is the true 0.15 attenuation (about -150)", vs[0] < -138 && vs[0] > -158, String.format("mean %.1f", vs[0]));
        check("vessel contrast is the same over bone and soft tissue", vs[1] / -vs[0] < 0.05, String.format("spread %.1f%%", 100 * vs[1] / -vs[0]));
        check("default window is centred on zero and shows the vessels", f8.wc == 0 && f8.ww >= 100 && f8.ww <= 600, "C " + f8.wc + " W " + f8.ww);
        check("subtracted frame is cached for scrolling back", p.peek(8) == f8, "");
        check("mask frames come out blank", backgroundRms(p.image(1)) < 3, "");

        dsa.setLog(8, false);
        check("a settings change drops cached results", p.peek(8) == null, "");
        double[] lin = vesselStats(p.image(8));
        check("linear subtraction instead: vessel contrast varies with the anatomy", lin[1] / -lin[0] > 0.2, String.format("spread %.1f%%", 100 * lin[1] / -lin[0]));
        dsa.setLog(8, true);

        // 3. Choosing a mask, and landmarking
        dsa.setMask(10);
        RawImage self = p.image(10);
        int max = 0; for (int v : self.pix) max = Math.max(max, Math.abs(v));
        check("frame used as the mask subtracts to zero", max == 0, "max |value| " + max);
        check("contrast-filled mask: earlier frames show the vessels bright", vesselStats(p.image(2))[0] > 138, String.format("%.1f", vesselStats(p.image(2))[0]));
        dsa.extendMask(12);
        check("mask extended to frames 11-13", dsa.run(10).maskLabel().equals("Mask: frames 11–13 averaged"), dsa.run(10).maskLabel());
        dsa.reset(10);
        check("reset goes back to the file's mask", dsa.run(10).maskLabel().equals("Mask: frames 1–3 averaged"), "");
        dsa.setLandmark(0.5);
        double lmRms = backgroundRms(p.image(8));
        check("landmarking brings back some anatomy", lmRms > 50, String.format("background rms %.0f", lmRms));
        check("status line shows mask and landmark", p.sliceInfo(8).contains("DSA mask 1–3") && p.sliceInfo(8).contains("LM 50%"), p.sliceInfo(8));
        dsa.setLandmark(0);

        // 4. Patient movement from frame 14: automatic pixel shift
        double before = backgroundRms(p.image(18));
        t0 = System.nanoTime();
        double[] sh = dsa.autoShift(18);
        ms = (System.nanoTime() - t0) / 1000000;
        double after = backgroundRms(p.image(18));
        check("automatic pixel shift finds the movement (2.5 right, 1.5 up)", sh != null && Math.abs(sh[0] - 2.5) <= 0.26 && Math.abs(sh[1] + 1.5) <= 0.26,
                (sh == null ? "none" : sh[0] + ", " + sh[1]) + " in " + ms + " ms");
        check("shifted mask removes the movement artefact", after < before / 4, String.format("background rms %.1f -> %.1f", before, after));
        dsa.setShift(18, 0, 0);
        dsa.shift(18, 2.5, -1.5);
        check("manual shift gives the same result", Math.abs(backgroundRms(p.image(18)) - after) < 0.5, "");

        // 5. The provider stands in for the series
        check("annotations and key images stay with the original frames", p.ref(8) == base.ref(8) && p.keyImages() == base.keyImages(), "");
        check("Dsa.seriesOf unwraps the subtraction", Dsa.seriesOf(p) == se && Dsa.seriesOf(base) == se, "");
        final RawImage[] got = new RawImage[1];
        final Object lock = new Object();
        p.load(20, (r, err) -> { synchronized (lock) { got[0] = r; lock.notifyAll(); } });
        synchronized (lock) { if (got[0] == null) lock.wait(5000); }
        check("background loading works", got[0] != null && got[0].w == W, "");

        // 6. Magic mask: a contrast-free frame chosen automatically, and the movement taken out
        dsa.reset(18);
        double[] mm = dsa.magicMask(18);
        double rms = backgroundRms(p.image(18));
        check("magic mask picks a frame before the contrast (frames 1–6)", mm != null && mm[0] < 6, mm == null ? "none" : "frame " + ((int) mm[0] + 1));
        check("magic mask lines it up (2.5 right, 1.5 up) and the background is clean", mm != null && Math.abs(mm[1] - 2.5) <= 0.26 && Math.abs(mm[2] + 1.5) <= 0.26 && rms < before / 4,
                mm == null ? "" : String.format("shift %.2f, %.2f; background rms %.1f", mm[1], mm[2], rms));
        double[] mm2 = dsa.magicMask(10);
        check("for an unmoved frame, no shift is added", mm2 != null && mm2[0] < 6 && Math.abs(mm2[1]) <= 0.26 && Math.abs(mm2[2]) <= 0.26, mm2 == null ? "" : String.format("frame %d, shift %.2f, %.2f", (int) mm2[0] + 1, mm2[1], mm2[2]));

        System.out.println(fails == 0 ? "All DSA checks passed." : fails + " DSA check(s) failed.");
        System.exit(fails == 0 ? 0 : 1);
    }
}
