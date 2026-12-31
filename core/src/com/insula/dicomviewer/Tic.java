/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Time–intensity curve: the mean value inside a region (ellipse, circle, rectangle, polygon, or freehand) on every
 * frame of a run (angiography, ultrasound, MR or CT cine), or, for dynamic stacks that repeat the same slice
 * positions over time (perfusion), on every image at the current slice position. Time comes from the recorded frame
 * timing, then the acquisition times; otherwise the frame number is used.
 */
public final class Tic {
    private Tic() { }

    public static final class Curve {
        public double[] t, v;
        public int[] index;
        public String timeLabel = "Frame", valueUnit = "";
        public double peak, timeToPeak, auc;
        /** Contrast darkens the region (angiography): peak is then the lowest value. */
        public boolean falls;
        public String csv() {
            StringBuilder b = new StringBuilder(timeLabel + ",Mean" + (valueUnit.isEmpty() ? "" : " (" + valueUnit + ")") + ",Image\n");
            for (int i = 0; i < t.length; i++) b.append(String.format(Locale.ROOT, "%.3f,%.3f,%d%n", t[i], v[i], index[i] + 1));
            return b.toString();
        }
        public String summary() {
            String u = valueUnit.isEmpty() ? "" : " " + valueUnit;
            String tl = timeLabel.startsWith("Time") ? " s" : "";
            return String.format(Locale.ROOT, (falls ? "Darkest" : "Peak") + " %.1f%s at %s%s · area under the curve %.1f · %d points", peak, u, Measure.fmtVal(Math.round(timeToPeak * 100) / 100.0), tl, auc, t.length);
        }
    }

    public interface Progress { void update(int done, int total); }

    static boolean isRegion(Ann a) {
        return a != null && (a.type == Ann.T_ELLIPSE || a.type == Ann.T_RECT || a.type == Ann.T_CIRCLE || a.type == Ann.T_FREEHAND);
    }

    /** Which images to use: all, or only those at the current slice position when positions repeat. */
    static List<Integer> frames(SliceProvider p, int current) {
        List<Integer> out = new ArrayList<>();
        int n = p.count();
        double[] here = p.position(current);
        boolean repeat = false;
        if (here != null) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int i = 0; i < n && !repeat; i++) {
                double[] q = p.position(i);
                if (q == null) continue;
                Library.SliceRef r = p.ref(i);
                if (r != null && r.info.frames > 1) continue;   // a multi-frame run: frames share a position by design
                if (!seen.add(Math.round(q[0] * 10) + "," + Math.round(q[1] * 10) + "," + Math.round(q[2] * 10))) repeat = true;
            }
        }
        for (int i = 0; i < n; i++) {
            if (repeat) {
                double[] q = p.position(i);
                if (q == null || Math.abs(q[0] - here[0]) > 0.05 || Math.abs(q[1] - here[1]) > 0.05 || Math.abs(q[2] - here[2]) > 0.05) continue;
            }
            out.add(i);
        }
        return out;
    }

    public static Curve compute(SliceProvider p, int current, Ann roi, Progress prog) throws Exception {
        if (!isRegion(roi)) throw new Exception("Select an ellipse, circle, rectangle, or freehand region first.");
        List<Integer> idx = frames(p, current);
        if (idx.size() < 2) throw new Exception("A time–intensity curve needs a run of frames, or a dynamic series that repeats this slice over time.");
        Curve c = new Curve();
        c.t = new double[idx.size()]; c.v = new double[idx.size()]; c.index = new int[idx.size()];
        // Time axis.
        boolean timed = Dsa.timed(p);
        double[] acq = new double[idx.size()];
        boolean haveAcq = true;
        for (int k = 0; k < idx.size(); k++) {
            Library.SliceRef r = p.ref(idx.get(k));
            acq[k] = r == null ? Double.NaN : r.info.acqTime;
            if (Double.isNaN(acq[k])) haveAcq = false;
        }
        boolean acqVaries = false;
        if (haveAcq) {
            // Past midnight the clock starts again; otherwise an earlier time means the images aren't stored in time order.
            double latest = acq[0];
            for (double a : acq) latest = Math.max(latest, a);
            for (int k = 0; k < acq.length; k++) if (latest - acq[k] > 43200) acq[k] += 86400;
            if (!timed) {
                Integer[] order = new Integer[acq.length];
                for (int k = 0; k < order.length; k++) order[k] = k;
                final double[] at = acq;
                java.util.Arrays.sort(order, new java.util.Comparator<Integer>() { public int compare(Integer a, Integer b) { return Double.compare(at[a], at[b]); } });
                double[] sorted = new double[acq.length];
                List<Integer> ids = new ArrayList<>();
                for (int k = 0; k < order.length; k++) { sorted[k] = acq[order[k]]; ids.add(idx.get(order[k])); }
                acqVaries = sorted[sorted.length - 1] != sorted[0];
                if (acqVaries) { acq = sorted; idx = ids; }
            }
        }
        double tAcc = 0;
        for (int k = 0; k < idx.size(); k++) {
            int i = idx.get(k);
            c.index[k] = i;
            if (timed) { if (k > 0) tAcc += Dsa.frameDelay(p, idx.get(k - 1)) / 1000.0; c.t[k] = tAcc; c.timeLabel = "Time (s)"; }
            else if (acqVaries) { c.t[k] = acq[k] - acq[0]; c.timeLabel = "Time (s)"; }
            else c.t[k] = i + 1;
            RawImage img = p.image(i);
            if (img.rgb) throw new Exception("Time–intensity curves work on grayscale images.");
            c.v[k] = mean(img, roi);
            if (k == 0) c.valueUnit = img.units;
            if (prog != null) prog.update(k + 1, idx.size());
        }
        if (Double.isNaN(c.v[0])) throw new Exception("The region covers no pixels. Draw it on the image.");
        int pk = 0, low = 0;
        for (int k = 1; k < c.v.length; k++) { if (c.v[k] > c.v[pk]) pk = k; if (c.v[k] < c.v[low]) low = k; }
        Library.SliceRef r0 = p.ref(idx.get(0));
        String mod = r0 == null ? "" : r0.info.modality;
        // Iodine is dark on angiography, so its arrival is the lowest value, not the highest.
        if (("XA".equals(mod) || "RF".equals(mod)) && c.v[0] - c.v[low] > c.v[pk] - c.v[0]) { c.falls = true; pk = low; }
        c.peak = c.v[pk]; c.timeToPeak = c.t[pk] - c.t[0];
        for (int k = 1; k < c.v.length; k++) c.auc += (c.t[k] - c.t[k - 1]) * (c.v[k] + c.v[k - 1]) / 2;
        return c;
    }

    /** Mean value inside a region on one image. */
    static double mean(RawImage img, Ann a) {
        if (a.type == Ann.T_CIRCLE) a = new Ann(Ann.T_ELLIPSE, Measure.circleBox(img, a.p));
        float x0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y0 = Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
        for (int i = 0; i + 1 < a.p.length; i += 2) { x0 = Math.min(x0, a.p[i]); x1 = Math.max(x1, a.p[i]); y0 = Math.min(y0, a.p[i + 1]); y1 = Math.max(y1, a.p[i + 1]); }
        double cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, rx = (x1 - x0) / 2, ry = (y1 - y0) / 2;
        int ix0 = Math.max(0, (int) Math.floor(x0)), ix1 = Math.min(img.w - 1, (int) Math.ceil(x1)),
                iy0 = Math.max(0, (int) Math.floor(y0)), iy1 = Math.min(img.h - 1, (int) Math.ceil(y1));
        double sum = 0;
        long n = 0;
        for (int y = iy0; y <= iy1; y++) for (int x = ix0; x <= ix1; x++) {
            float px = x + 0.5f, py = y + 0.5f;
            if (px < x0 || px > x1 || py < y0 || py > y1) continue;
            if (a.type == Ann.T_ELLIPSE && rx > 0 && ry > 0) { double dx = (px - cx) / rx, dy = (py - cy) / ry; if (dx * dx + dy * dy > 1) continue; }
            if (a.type == Ann.T_FREEHAND && !Measure.inside(a.p, px, py)) continue;
            sum += img.value(x, y); n++;
        }
        return n == 0 ? Double.NaN : sum / n;
    }
}
