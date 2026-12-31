/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Digital subtraction angiography: shows each frame of an angiographic run minus a mask frame (or the average of
 * several), so contrast-filled vessels stand out from bone and soft tissue.
 *
 * <p>Each run (a multi-frame image, or a series of single frames) keeps its own mask, pixel shift and landmark
 * setting. The starting mask comes from the file's Mask Subtraction Sequence (0028,6100) when present, otherwise the
 * first frame. When pixel values are proportional to X-ray intensity (Pixel Intensity Relationship LIN), the
 * subtraction is done on logarithms, as angiography systems do, so vessel contrast doesn't depend on how thick the
 * overlying anatomy is. The result keeps the polarity of the native display: vessels dark on a mid-grey background.
 */
public final class Dsa {
    /** Scale for logarithmic results: 1000 per natural-log unit (so 10 = a 1% change in X-ray intensity). */
    static final double LOG_SCALE = 1000;

    public final SliceProvider base;
    final List<Run> runs = new ArrayList<>();
    final Run[] runOf;
    final int[] localOf;
    /** Fraction (0..1) of the mask's anatomy blended back for orientation ("landmarking"). */
    volatile double landmark;
    /** Bumped on every change, so cached results from older settings are never shown. */
    volatile int gen;
    final Map<Integer, RawImage> results = new LinkedHashMap<Integer, RawImage>(16, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<Integer, RawImage> e) { return size() > 12; }
    };
    int resultsGen = -1;

    /** One angiographic run: the provider indices of its frames, in acquisition order, and its settings. */
    public static final class Run {
        public int[] idx;
        public int[] mask = {0};
        /** TID: each frame minus the frame this many before it (negative: after it). 0 = fixed mask. */
        public int tid;
        public double shiftX, shiftY;
        public boolean log;
        public final Library.ImageInfo info;
        public final int[] fileMask;
        final double[] fileShift;
        final int fileTid;
        double[] window;
        // cache: the (averaged) mask in the subtraction domain, and the last shifted copy
        float[] maskVals; String maskKey;
        float[] shifted; String shiftedKey;
        int w, h;

        Run(Library.ImageInfo info, int[] idx) {
            this.info = info;
            this.idx = idx;
            int n = idx.length;
            int[] fm = null;
            if (info != null && info.maskFrames != null) {
                int c = 0;
                for (int f : info.maskFrames) if (f < n) c++;
                if (c > 0) { fm = new int[c]; c = 0; for (int f : info.maskFrames) if (f < n) fm[c++] = f; }
            }
            fileMask = fm;
            fileShift = info != null ? info.maskShift : null;
            fileTid = info != null && n > 1 ? (info.maskOp.equals("TID") ? info.tidOffset : info.maskOp.equals("REV_TID") ? -info.tidOffset : 0) : 0;
            log = info != null && info.pixelRelation.equals("LIN");
            reset();
        }

        /** Back to the file's mask and shift (or the first frame, unshifted). */
        public void reset() {
            mask = fileMask != null ? fileMask.clone() : new int[]{0};
            tid = fileTid;
            shiftX = fileShift != null ? fileShift[0] : 0;
            shiftY = fileShift != null ? fileShift[1] : 0;
            window = null;
        }

        public int frames() { return idx.length; }
        public boolean fromFile() { return fileMask != null || fileTid != 0; }
        /** True while the mask is still the one the file names. */
        public boolean fileMaskInUse() { return tid == 0 && fileMask != null && java.util.Arrays.equals(mask, fileMask); }

        public String maskLabel() {
            if (tid != 0) return "Each frame minus the frame " + Math.abs(tid) + (tid > 0 ? " before" : " after");
            if (mask.length == 1) return "Mask: frame " + (mask[0] + 1);
            boolean run = mask[mask.length - 1] - mask[0] == mask.length - 1;
            if (run) return "Mask: frames " + (mask[0] + 1) + "–" + (mask[mask.length - 1] + 1) + " averaged";
            StringBuilder sb = new StringBuilder("Mask: frames ");
            for (int k = 0; k < mask.length; k++) sb.append(k == 0 ? "" : ", ").append(mask[k] + 1);
            return sb.append(" averaged").toString();
        }
    }

    public Dsa(SliceProvider base) {
        this.base = base;
        int n = base.count();
        runOf = new Run[n];
        localOf = new int[n];
        Map<Library.ImageInfo, List<Integer>> multi = new IdentityHashMap<>();
        List<Integer> singles = new ArrayList<>();
        Library.ImageInfo firstSingle = null;
        List<Library.ImageInfo> order = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Library.SliceRef r = base.ref(i);
            if (r != null && r.info.frames > 1) {
                List<Integer> l = multi.get(r.info);
                if (l == null) { l = new ArrayList<>(); multi.put(r.info, l); order.add(r.info); }
                l.add(i);
            } else { singles.add(i); if (firstSingle == null && r != null) firstSingle = r.info; }
        }
        for (Library.ImageInfo info : order) {
            List<Integer> l = multi.get(info);
            Integer[] a = l.toArray(new Integer[0]);
            java.util.Arrays.sort(a, new java.util.Comparator<Integer>() {
                public int compare(Integer x, Integer y) { return Integer.compare(base.ref(x).frame, base.ref(y).frame); }
            });
            addRun(info, a);
        }
        if (!singles.isEmpty()) addRun(firstSingle, singles.toArray(new Integer[0]));
    }

    void addRun(Library.ImageInfo info, Integer[] a) {
        int[] idx = new int[a.length];
        for (int k = 0; k < a.length; k++) idx[k] = a[k];
        Run r = new Run(info, idx);
        runs.add(r);
        for (int k = 0; k < idx.length; k++) { runOf[idx[k]] = r; localOf[idx[k]] = k; }
    }

    /** True for a series worth subtracting: angiography or fluoroscopy, or anything that carries mask information. */
    public static boolean applicable(SliceProvider p) {
        if (!(p instanceof SliceProvider.SeriesProvider) || p.count() < 2) return false;
        Library.Series s = ((SliceProvider.SeriesProvider) p).series;
        String m = s.modality == null ? "" : s.modality.toUpperCase(java.util.Locale.ROOT);
        for (Library.ImageInfo i : s.images) if (i.maskFrames != null || !i.maskOp.isEmpty() || i.viewMode.equals("SUB")) return true;
        return m.equals("XA") || m.equals("RF");
    }

    /** True if the file asks for subtracted viewing (Recommended Viewing Mode SUB, or a mask in the file). */
    public static boolean recommended(SliceProvider p) {
        if (!(p instanceof SliceProvider.SeriesProvider)) return false;
        for (Library.ImageInfo i : ((SliceProvider.SeriesProvider) p).series.images)
            if (i.viewMode.equals("SUB") || i.maskFrames != null) return true;
        return false;
    }

    public Run run(int i) { return i >= 0 && i < runOf.length ? runOf[i] : null; }
    public int local(int i) { return i >= 0 && i < localOf.length ? localOf[i] : 0; }
    public double landmark() { return landmark; }
    public void setLandmark(double f) { landmark = Math.max(0, Math.min(1, f)); changed(); }
    public void changed() { gen++; }

    // ---------------- user actions (provider index i) ----------------
    /** Uses frame i alone as the mask for its run. */
    public void setMask(int i) { Run r = run(i); if (r == null) return; synchronized (r) { r.mask = new int[]{local(i)}; r.tid = 0; r.window = null; } changed(); }

    /** Adds frame i to the averaged mask, filling the gap so the mask stays a continuous block of frames. */
    public void extendMask(int i) {
        Run r = run(i); if (r == null) return;
        synchronized (r) {
            int f = local(i), lo = Math.min(f, r.mask[0]), hi = Math.max(f, r.mask[r.mask.length - 1]);
            if (r.tid != 0) { lo = hi = f; }
            int[] m = new int[hi - lo + 1];
            for (int k = 0; k < m.length; k++) m[k] = lo + k;
            r.mask = m; r.tid = 0; r.window = null;
        }
        changed();
    }

    public void shift(int i, double dx, double dy) {
        Run r = run(i); if (r == null) return;
        synchronized (r) { r.shiftX = clampShift(r.shiftX + dx); r.shiftY = clampShift(r.shiftY + dy); }
        changed();
    }

    public void setShift(int i, double x, double y) {
        Run r = run(i); if (r == null) return;
        synchronized (r) { r.shiftX = clampShift(x); r.shiftY = clampShift(y); }
        changed();
    }

    static double clampShift(double v) { return Math.max(-64, Math.min(64, Math.round(v * 100) / 100.0)); }

    public void setLog(int i, boolean on) { Run r = run(i); if (r == null) return; synchronized (r) { r.log = on; r.window = null; } changed(); }
    public void reset(int i) { Run r = run(i); if (r == null) return; synchronized (r) { r.reset(); } changed(); }

    // ---------------- subtraction ----------------
    public RawImage peek(int i) {
        synchronized (results) { if (resultsGen != gen) return null; return results.get(i); }
    }

    /** The subtracted frame i (frames of single-frame runs, and colour images, come back unchanged). */
    public RawImage image(int i) throws Exception {
        int g = gen;
        synchronized (results) { if (resultsGen == g) { RawImage c = results.get(i); if (c != null) return c; } }
        Run r = run(i);
        RawImage out;
        if (r == null || r.frames() < 2) out = base.image(i);
        else synchronized (r) { out = subtract(r, local(i)); }
        if (out == null) return null;
        synchronized (results) {
            if (resultsGen != g) { results.clear(); resultsGen = g; }
            if (g == gen) results.put(i, out);
        }
        return out;
    }

    RawImage frame(Run r, int f) throws Exception { return base.image(r.idx[Math.max(0, Math.min(r.frames() - 1, f))]); }

    /** One frame's values in the subtraction domain: modality values, or LOG_SCALE·ln(value) for logarithmic runs. */
    static float[] domain(RawImage img, boolean log) {
        int n = img.w * img.h;
        float[] d = new float[n];
        long range = (long) img.max - img.min + 1;
        if (range > 0 && range <= (1 << 20)) {
            float[] lut = new float[(int) range];
            for (int k = 0; k < range; k++) { double v = img.modality(img.min + k); lut[k] = (float) (log ? LOG_SCALE * Math.log(Math.max(1, v)) : v); }
            int mn = img.min;
            for (int k = 0; k < n; k++) d[k] = lut[img.pix[k] - mn];
        } else for (int k = 0; k < n; k++) { double v = img.modality(img.pix[k]); d[k] = (float) (log ? LOG_SCALE * Math.log(Math.max(1, v)) : v); }
        return d;
    }

    float[] maskFor(Run r, int f) throws Exception {
        int[] frames = r.tid != 0 ? new int[]{Math.max(0, Math.min(r.frames() - 1, f - r.tid))} : r.mask;
        String key = java.util.Arrays.toString(frames) + r.log;
        if (key.equals(r.maskKey) && r.maskVals != null) return r.maskVals;
        float[] acc = null;
        for (int m : frames) {
            RawImage img = frame(r, m);
            if (img.rgb) return null;
            float[] d = domain(img, r.log);
            if (acc == null) { acc = d; r.w = img.w; r.h = img.h; }
            else if (d.length == acc.length) for (int k = 0; k < acc.length; k++) acc[k] += d[k];
        }
        if (acc != null && frames.length > 1) { float inv = 1f / frames.length; for (int k = 0; k < acc.length; k++) acc[k] *= inv; }
        r.maskVals = acc; r.maskKey = key; r.shifted = null; r.shiftedKey = null;
        return acc;
    }

    float[] shiftedMask(Run r, int f) throws Exception {
        float[] m = maskFor(r, f);
        if (m == null) return null;
        if (r.shiftX == 0 && r.shiftY == 0) return m;
        String key = r.maskKey + "@" + r.shiftX + "," + r.shiftY;
        if (key.equals(r.shiftedKey) && r.shifted != null) return r.shifted;
        r.shifted = shift(m, r.w, r.h, r.shiftX, r.shiftY);
        r.shiftedKey = key;
        return r.shifted;
    }

    /** The image moved right by sx and down by sy pixels (sub-pixel, bilinear); NaN where it moved away from. */
    static float[] shift(float[] src, int w, int h, double sx, double sy) {
        float[] o = new float[src.length];
        for (int y = 0; y < h; y++) {
            double yy = y - sy;
            int y0 = (int) Math.floor(yy); float fy = (float) (yy - y0);
            int ya = clamp(y0, h), yb = clamp(y0 + 1, h);
            boolean outY = yy < -0.001 || yy > h - 0.999;
            for (int x = 0; x < w; x++) {
                double xx = x - sx;
                if (outY || xx < -0.001 || xx > w - 0.999) { o[y * w + x] = Float.NaN; continue; }
                int x0 = (int) Math.floor(xx); float fx = (float) (xx - x0);
                int xa = clamp(x0, w), xb = clamp(x0 + 1, w);
                float a = src[ya * w + xa], b = src[ya * w + xb], c = src[yb * w + xa], d = src[yb * w + xb];
                o[y * w + x] = (a + (b - a) * fx) * (1 - fy) + (c + (d - c) * fx) * fy;
            }
        }
        return o;
    }

    static int clamp(int v, int n) { return v < 0 ? 0 : v >= n ? n - 1 : v; }

    RawImage subtract(Run r, int f) throws Exception {
        RawImage live = frame(r, f);
        if (live.rgb) return live;
        float[] m = shiftedMask(r, f);
        if (m == null || m.length != live.w * live.h) return live;
        float[] l = domain(live, r.log);
        double lm = landmark, mean = 0;   // landmarking adds back a fraction of the mask's anatomy
        if (lm > 0) { int c = 0; for (float v : m) if (!Float.isNaN(v)) { mean += v; c++; } mean /= Math.max(1, c); }
        int sign = live.mono1 ? -1 : 1;   // keep the native display's polarity
        RawImage o = new RawImage();
        // the size of a pixel and how it is known ("at detector", your calibration) stay true of the subtracted image
        o.w = live.w; o.h = live.h; o.rowSp = live.rowSp; o.colSp = live.colSp; o.calib = live.calib; o.pixelAspect = live.pixelAspect; o.regions = live.regions; o.patientOrient = live.patientOrient;
        o.truncated = live.truncated;
        o.pix = new int[l.length];
        for (int k = 0; k < l.length; k++) {
            if (Float.isNaN(m[k])) continue;   // no mask data here (the mask was shifted away): blank
            double d = l[k] - m[k];
            if (lm > 0) d += lm * (m[k] - mean);
            o.pix[k] = (int) Math.round(sign * d);
        }
        o.computeRange();
        if (r.window == null) r.window = windowFor(r);
        if (r.window != null) { o.wc = r.window[0]; o.ww = r.window[1]; }
        o.units = r.log ? "log" : "";
        return o;
    }

    /** A starting window: centred on zero, wide enough for the contrast in a frame from the middle of the run. */
    double[] windowFor(Run r) throws Exception {
        int f = r.frames() / 2;
        if (r.tid == 0 && r.mask.length > 0 && f >= r.mask[0] && f <= r.mask[r.mask.length - 1]) f = Math.min(r.frames() - 1, r.mask[r.mask.length - 1] + Math.max(1, r.frames() / 3));
        RawImage live = frame(r, f);
        float[] m = shiftedMask(r, f);
        if (live.rgb || m == null || m.length != live.w * live.h) return null;
        float[] l = domain(live, r.log);
        int n = l.length, step = Math.max(1, n / 200000), c = 0;
        float[] s = new float[(n + step - 1) / step];
        for (int k = 0; k < n; k += step) if (!Float.isNaN(m[k])) s[c++] = Math.abs(l[k] - m[k]);
        java.util.Arrays.sort(s, 0, c);
        double p = c == 0 ? 0 : s[Math.min(c - 1, (int) (c * 0.995))];
        double width = Math.max(r.log ? 40 : 8, 2 * p);
        return new double[]{0, Math.round(width)};
    }

    // ---------------- automatic pixel shift ----------------
    /**
     * Finds the mask shift that best lines the mask up with frame i (to undo patient movement), sets it and returns
     * it. It minimises the edges left in the subtracted image, over a range of ±16 pixels, to a quarter pixel.
     */
    public double[] autoShift(int i) throws Exception {
        Run r = run(i);
        if (r == null || r.frames() < 2) return null;
        synchronized (r) {
            int f = local(i);
            RawImage live = frame(r, f);
            float[] m = maskFor(r, f);
            if (live.rgb || m == null || m.length != live.w * live.h) return null;
            float[] l = domain(live, r.log);
            double[] best = register(l, m, live.w, live.h);
            r.shiftX = clampShift(best[0]); r.shiftY = clampShift(best[1]);
            changed();
            return new double[]{r.shiftX, r.shiftY};
        }
    }

    /**
     * "Magic mask": picks the mask frame for frame i automatically. Frames before the contrast arrives are found from
     * how much each frame has darkened since the first (iodine lowers the values), allowing for noise; among those,
     * the one that matches frame i best after lining up (least patient movement) becomes the mask, and the shift is
     * fine-tuned. Returns {mask frame (run-local), shift x, shift y}, or null for colour or single-frame runs.
     */
    public double[] magicMask(int i) throws Exception {
        Run r = run(i);
        if (r == null || r.frames() < 3) return null;
        synchronized (r) {
            int f = local(i);
            RawImage live = frame(r, f);
            if (live.rgb) return null;
            int w = live.w, h = live.h, k = 4, lw = Math.max(1, w / k), lh = Math.max(1, h / k);
            float[] L = down(domain(live, r.log), w, h, k);
            int n = Math.max(1, f);   // candidates: frames before i (or frame 0 when i is first)
            float[][] cand = new float[n][];
            float[] first = down(domain(frame(r, 0), r.log), w, h, k);
            double[] dark = new double[n];
            for (int c = 0; c < n; c++) {
                cand[c] = c == 0 ? first : down(domain(frame(r, c), r.log), w, h, k);
                double s = 0;
                for (int q = 0; q < cand[c].length; q++) { double d = first[q] - cand[c][q]; if (d > 0) s += d; }
                dark[c] = s / cand[c].length;
            }
            // Noise level: the smallest frame-to-frame change among the earliest frames.
            double noise = Double.MAX_VALUE;
            for (int c = 1; c < Math.min(n, 6); c++) noise = Math.min(noise, Math.abs(dark[c] - dark[c - 1]));
            if (noise == Double.MAX_VALUE) noise = 0;
            double lim = dark[0] + Math.max(noise * 3, 1e-4 * Math.abs(mean(first)) + 1e-6);
            int best = 0;
            double bc = Double.MAX_VALUE;
            for (int c = 0; c < n; c++) {
                if (dark[c] > lim) break;   // contrast has arrived: later frames can't be masks
                double[] sh = register(L, cand[c], lw, lh);
                double cost = cost(L, cand[c], lw, lh, sh[0], sh[1]);
                if (cost < bc) { bc = cost; best = c; }
            }
            r.mask = new int[]{best};
            r.tid = 0;
            r.window = null;
            changed();
            float[] m = maskFor(r, f);
            double[] sh = register(domain(live, r.log), m, w, h);
            r.shiftX = clampShift(sh[0]); r.shiftY = clampShift(sh[1]);
            changed();
            return new double[]{best, r.shiftX, r.shiftY};
        }
    }

    static double mean(float[] a) { double s = 0; for (float v : a) s += v; return a.length == 0 ? 0 : s / a.length; }

    static double[] register(float[] l, float[] m, int w, int h) {
        double bx = 0, by = 0;
        for (int f = 4; f >= 1; f /= 2) {
            int lw = Math.max(1, w / f), lh = Math.max(1, h / f);
            float[] L = f == 1 ? l : down(l, w, h, f), M = f == 1 ? m : down(m, w, h, f);
            double cx = bx / f, cy = by / f, bc = Double.MAX_VALUE, nx = cx, ny = cy;
            int span = f == 4 ? 4 : 1;
            for (int dy = -span; dy <= span; dy++)
                for (int dx = -span; dx <= span; dx++) {
                    double c = cost(L, M, lw, lh, cx + dx, cy + dy);
                    if (c < bc) { bc = c; nx = cx + dx; ny = cy + dy; }
                }
            bx = nx * f; by = ny * f;
        }
        double bc = cost(l, m, w, h, bx, by), nx = bx, ny = by;
        for (int dy = -3; dy <= 3; dy++)
            for (int dx = -3; dx <= 3; dx++) {
                if (dx == 0 && dy == 0) continue;
                double c = cost(l, m, w, h, bx + dx * 0.25, by + dy * 0.25);
                if (c < bc) { bc = c; nx = bx + dx * 0.25; ny = by + dy * 0.25; }
            }
        return new double[]{nx, ny};
    }

    static float[] down(float[] s, int w, int h, int f) {
        int ow = w / f, oh = h / f;
        float[] o = new float[ow * oh];
        float inv = 1f / (f * f);
        for (int y = 0; y < oh; y++)
            for (int x = 0; x < ow; x++) {
                float a = 0;
                for (int j = 0; j < f; j++) { int row = (y * f + j) * w + x * f; for (int i = 0; i < f; i++) a += s[row + i]; }
                o[y * ow + x] = a * inv;
            }
        return o;
    }

    /** Total variation of (live − mask moved by (sx, sy)) over the central part of the image: misalignment leaves edges. */
    static double cost(float[] l, float[] m, int w, int h, double sx, double sy) {
        int x0 = w / 5, x1 = w - w / 5 - 1, y0 = h / 5, y1 = h - h / 5 - 1;
        double tv = 0;
        int step = Math.max(1, (int) Math.sqrt((double) (x1 - x0) * (y1 - y0) / 90000));
        for (int y = y0; y < y1; y += step)
            for (int x = x0; x < x1; x += step) {
                double d0 = l[y * w + x] - sample(m, w, h, x - sx, y - sy);
                double dx = l[y * w + x + 1] - sample(m, w, h, x + 1 - sx, y - sy);
                double dy = l[(y + 1) * w + x] - sample(m, w, h, x - sx, y + 1 - sy);
                tv += Math.abs(dx - d0) + Math.abs(dy - d0);
            }
        return tv;
    }

    /** m at a fractional position (bilinear; edges repeat). */
    static float sample(float[] m, int w, int h, double x, double y) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        float fx = (float) (x - x0), fy = (float) (y - y0);
        int xa = clamp(x0, w), xb = clamp(x0 + 1, w), ya = clamp(y0, h), yb = clamp(y0 + 1, h);
        float a = m[ya * w + xa], b = m[ya * w + xb], c = m[yb * w + xa], d = m[yb * w + xb];
        return (a + (b - a) * fx) * (1 - fy) + (c + (d - c) * fx) * fy;
    }

    // ---------------- timing ----------------
    /** Milliseconds to show frame i before the next one, from the run's recorded timing; 0 if unknown. */
    public static double frameDelay(SliceProvider p, int i) {
        Library.SliceRef r = p.ref(i);
        if (r == null) return 0;
        double[] t = r.info.frameTimes;
        if (t != null && r.info.frames > 1) {
            int next = r.frame + 1 < t.length ? r.frame + 1 : 1;   // wrapping round: use the first interval
            if (next < t.length && t[next] > 0) return t[next];
        }
        return r.info.frameTime > 0 ? r.info.frameTime : 0;
    }

    /** True if the series records its frame timing (Frame Time or Frame Time Vector). */
    public static boolean timed(SliceProvider p) {
        Library.SliceRef r = p == null ? null : p.ref(0);
        return r != null && (r.info.frameTimes != null || r.info.frameTime > 0);
    }

    // ---------------- provider ----------------
    /** The subtracted series, paged like the original (annotations and key images stay with the original frames). */
    public static final class Provider implements SliceProvider {
        public final Dsa dsa;
        final SliceProvider b;

        public Provider(Dsa d) { dsa = d; b = d.base; }

        public int count() { return b.count(); }
        public RawImage image(int i) throws Exception { return dsa.image(i); }
        public double[] orientation(int i) { return b.orientation(i); }
        public double[] position(int i) { return b.position(i); }
        public String frameOfRef() { return b.frameOfRef(); }
        public String[] patientLines() { return b.patientLines(); }
        public String[] studyLines() { return b.studyLines(); }
        public String sliceInfo(int i) {
            Run r = dsa.run(i);
            String s = b.sliceInfo(i);
            if (r == null || r.frames() < 2) return s;
            StringBuilder t = new StringBuilder("DSA");
            if (r.tid == 0) t.append(r.mask.length == 1 ? " mask " + (r.mask[0] + 1) : " mask " + (r.mask[0] + 1) + "–" + (r.mask[r.mask.length - 1] + 1));
            else t.append(" TID ").append(r.tid);
            if (r.shiftX != 0 || r.shiftY != 0) t.append(String.format(java.util.Locale.ROOT, " shift %.2f, %.2f", r.shiftX, r.shiftY));
            if (dsa.landmark > 0) t.append(" LM ").append(Math.round(dsa.landmark * 100)).append('%');
            return s.isEmpty() ? t.toString() : s + "  " + t;
        }
        public Set<Integer> keyImages() { return b.keyImages(); }
        public Library.SliceRef ref(int i) { return b.ref(i); }
        public String seriesName() { return b.seriesName() + " (subtracted)"; }
        public int seriesNumber() { return b.seriesNumber(); }
        public boolean async() { return true; }
        public RawImage peek(int i) { return dsa.peek(i); }
        public void load(final int i, final Library.Done cb) {
            Library.UI_DECODE.submit(new Runnable() {
                public void run() {
                    if (cb instanceof Library.Wanted && !((Library.Wanted) cb).wanted()) return;
                    RawImage r = null; Throwable err = null;
                    try { r = dsa.image(i); } catch (Throwable t) { err = t; }
                    cb.done(r, err);
                }
            });
        }
    }

    /** The original series behind a provider (unwrapping subtraction), or null. */
    public static Library.Series seriesOf(SliceProvider p) {
        if (p instanceof Provider) p = ((Provider) p).b;
        if (p instanceof PlaneProvider) return ((PlaneProvider) p).series;
        return p instanceof SliceProvider.SeriesProvider ? ((SliceProvider.SeriesProvider) p).series : null;
    }
}
