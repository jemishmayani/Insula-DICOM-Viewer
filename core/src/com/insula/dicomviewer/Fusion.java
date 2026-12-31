/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.List;

/**
 * Fusion: a functional series (PET, SPECT, or any second series in the same frame of reference) drawn in colour over
 * the image you're reading. Each pixel of the base image is mapped to patient coordinates, then to the nearest slice of
 * the overlay series and its pixel (bilinear), coloured with a lookup table, and blended by its value: low uptake
 * stays transparent, so the anatomy shows through. Works on any plane, including MPR reformats.
 */
public final class Fusion {
    public final SliceProvider over;
    public final String name;
    /** Window of the overlay in stored values (lo maps to transparent, hi to full colour). */
    public double lo, hi;
    public double opacity = 0.6;
    public int lut = HOT;
    public static final int HOT = 0, RAINBOW = 1, GRAY = 2;
    public static final String[] LUTS = {"Hot iron", "Rainbow", "Grey"};
    /** SUV factor of the overlay (PET), or 0. */
    public double suv;

    final double[][] pos, nrm;
    final double[][] orient;
    final double[] along;

    public Fusion(SliceProvider over) throws Exception {
        this.over = over;
        this.name = over.seriesName();
        int n = over.count();
        pos = new double[n][];
        orient = new double[n][];
        nrm = new double[n][];
        along = new double[n];
        for (int i = 0; i < n; i++) {
            pos[i] = over.position(i);
            orient[i] = over.orientation(i);
            if (pos[i] != null && orient[i] != null) {
                double[] o = orient[i];
                nrm[i] = new double[]{o[1] * o[5] - o[2] * o[4], o[2] * o[3] - o[0] * o[5], o[0] * o[4] - o[1] * o[3]};
            }
        }
        if (n == 0 || pos[n / 2] == null || orient[n / 2] == null) throw new Exception("The overlay series has no position information, so it can't be fused.");
        RawImage mid = over.image(n / 2);
        suv = mid.suv;
        // Default window: 0 to SUV 5 when SUV is known, else 0 to 60% of the brightest value in the middle slice.
        if (suv > 0) { lo = 0; hi = 5 / suv; }
        else { lo = Math.max(0, mid.value(0, 0)); double mx = 0; for (int y = 0; y < mid.h; y += 2) for (int x = 0; x < mid.w; x += 2) mx = Math.max(mx, mid.value(x, y)); hi = mx * 0.6 > lo ? mx * 0.6 : lo + 1; }
    }

    /** Whether the overlay belongs on images from p: only when both are in the same frame of reference. */
    public boolean fits(SliceProvider p) {
        String a = p == null ? null : p.frameOfRef(), b = over.frameOfRef();
        return a != null && b != null && !a.trim().isEmpty() && a.trim().equals(b.trim());
    }

    /** The overlay slice nearest to patient point p (within 1.5 slice spacings), or -1. */
    int sliceFor(double px, double py, double pz) {
        int best = -1;
        double bd = Double.MAX_VALUE;
        for (int i = 0; i < pos.length; i++) {
            double[] q = pos[i], m = nrm[i];
            if (q == null || m == null) continue;
            double d = Math.abs((px - q[0]) * m[0] + (py - q[1]) * m[1] + (pz - q[2]) * m[2]);
            if (d < bd) { bd = d; best = i; }
        }
        double gap = pos.length > 1 && pos[0] != null && pos[1] != null && nrm[0] != null
                ? Math.abs((pos[1][0] - pos[0][0]) * nrm[0][0] + (pos[1][1] - pos[0][1]) * nrm[0][1] + (pos[1][2] - pos[0][2]) * nrm[0][2]) : 5;
        return bd <= Math.max(2, gap * 1.5) ? best : -1;
    }

    /**
     * Blends the overlay into out (ARGB pixels of the base image, w × h), for a base image at position basePos with
     * orientation baseOri and spacing rowSp × colSp. step > 1 renders a reduced preview (out is w/step × h/step).
     */
    public void blend(int[] out, int w, int h, int step, double[] basePos, double[] baseOri, double rowSp, double colSp) throws Exception {
        if (basePos == null || baseOri == null) return;
        int ow = Math.max(1, w / step), oh = Math.max(1, h / step);
        int[] pal = palette(lut);
        // Slice choice by the base image centre (planes are flat; one overlay slice per base image for parallel planes).
        double cx = (w / 2.0) * colSp, cy = (h / 2.0) * rowSp;
        double[] c = {basePos[0] + baseOri[0] * cx + baseOri[3] * cy, basePos[1] + baseOri[1] * cx + baseOri[4] * cy, basePos[2] + baseOri[2] * cx + baseOri[5] * cy};
        boolean parallel = true;
        int s0 = sliceFor(c[0], c[1], c[2]);
        if (s0 >= 0) {
            double[] m = nrm[s0];
            double[] bn = {baseOri[1] * baseOri[5] - baseOri[2] * baseOri[4], baseOri[2] * baseOri[3] - baseOri[0] * baseOri[5], baseOri[0] * baseOri[4] - baseOri[1] * baseOri[3]};
            parallel = Math.abs(m[0] * bn[0] + m[1] * bn[1] + m[2] * bn[2]) > 0.999;
        }
        RawImage cache = null;
        int cacheIdx = -1;
        double range = Math.max(1e-9, hi - lo);
        for (int oy = 0; oy < oh; oy++) {
            double ry = (double) oy * step * rowSp;
            for (int ox = 0; ox < ow; ox++) {
                double rx = (double) ox * step * colSp;
                double px = basePos[0] + baseOri[0] * rx + baseOri[3] * ry, py = basePos[1] + baseOri[1] * rx + baseOri[4] * ry, pz = basePos[2] + baseOri[2] * rx + baseOri[5] * ry;
                int s = parallel ? s0 : sliceFor(px, py, pz);
                if (s < 0) continue;
                if (s != cacheIdx) { cache = over.image(s); cacheIdx = s; }
                double[] q = pos[s], o = orient[s];
                double dx = px - q[0], dy = py - q[1], dz = pz - q[2];
                double u = (dx * o[0] + dy * o[1] + dz * o[2]) / cache.colSp, v = (dx * o[3] + dy * o[4] + dz * o[5]) / cache.rowSp;
                if (u < 0 || v < 0 || u > cache.w - 1 || v > cache.h - 1) continue;
                int iu = (int) u, iv = (int) v;
                int iu1 = Math.min(cache.w - 1, iu + 1), iv1 = Math.min(cache.h - 1, iv + 1);
                double fu = u - iu, fv = v - iv;
                double val = (cache.value(iu, iv) * (1 - fu) + cache.value(iu1, iv) * fu) * (1 - fv) + (cache.value(iu, iv1) * (1 - fu) + cache.value(iu1, iv1) * fu) * fv;
                double t = (val - lo) / range;
                if (t <= 0.1) continue;   // the lowest tenth of the window stays transparent, so background uptake doesn't tint the anatomy
                if (t > 1) t = 1;
                int col = pal[(int) (t * 255)];
                double a = opacity * Math.min(1, (t - 0.1) * 4);   // fade in just above that
                int idx = oy * ow + ox, b = out[idx];
                int r = (int) (((b >> 16) & 255) * (1 - a) + ((col >> 16) & 255) * a), g = (int) (((b >> 8) & 255) * (1 - a) + ((col >> 8) & 255) * a), bl = (int) ((b & 255) * (1 - a) + (col & 255) * a);
                out[idx] = 0xFF000000 | (r << 16) | (g << 8) | bl;
            }
        }
    }

    /** The overlay's value (and SUV when known) at a patient point, for the probe; null outside the overlay. */
    public String valueAt(double px, double py, double pz) throws Exception {
        int s = sliceFor(px, py, pz);
        if (s < 0) return null;
        RawImage im = over.image(s);
        double[] q = pos[s], o = orient[s];
        double dx = px - q[0], dy = py - q[1], dz = pz - q[2];
        int u = (int) Math.round((dx * o[0] + dy * o[1] + dz * o[2]) / im.colSp), v = (int) Math.round((dx * o[3] + dy * o[4] + dz * o[5]) / im.rowSp);
        if (u < 0 || v < 0 || u >= im.w || v >= im.h) return null;
        double val = im.value(u, v);
        return suv > 0 ? String.format(java.util.Locale.ROOT, "SUV %.2f", val * suv) : Measure.fmtVal(Math.round(val * 10) / 10.0) + (im.units.isEmpty() ? "" : " " + im.units);
    }

    public String windowLabel() { return suv > 0 ? String.format(java.util.Locale.ROOT, "SUV %.1f–%.1f", lo * suv, hi * suv) : Measure.fmtVal(Math.round(lo)) + "–" + Measure.fmtVal(Math.round(hi)); }

    /** Sets the window in SUV (when known) or stored values. */
    public void setWindow(double a, double b) { double f = suv > 0 ? 1 / suv : 1; lo = a * f; hi = Math.max(a + 1e-6, b) * f; }

    static int[] palette(int kind) {
        int[] p = new int[256];
        for (int i = 0; i < 256; i++) {
            double t = i / 255.0;
            int r, g, b;
            if (kind == GRAY) { r = g = b = i; }
            else if (kind == RAINBOW) {
                double h = (1 - t) * 0.7;   // blue → red
                int[] c = hsv(h, 1, 1);
                r = c[0]; g = c[1]; b = c[2];
            } else {   // hot iron: black → red → yellow → white
                r = (int) Math.min(255, t * 3 * 255); g = (int) Math.max(0, Math.min(255, (t * 3 - 1) * 255)); b = (int) Math.max(0, Math.min(255, (t * 3 - 2) * 255));
                if (i > 0 && r < 60) r = 60;
            }
            p[i] = (r << 16) | (g << 8) | b;
        }
        return p;
    }

    static String frameOf(Library.Series s) {
        if (s == null || s.slices().isEmpty()) return "";
        String f = s.slices().get(0).info.frameOfRef;
        return f == null ? "" : f.trim();
    }

    static int[] hsv(double h, double s, double v) {
        double hh = (h * 6) % 6;
        int i = (int) hh;
        double f = hh - i, p = v * (1 - s), q = v * (1 - s * f), t = v * (1 - s * (1 - f));
        double r, g, b;
        switch (i) { case 0: r = v; g = t; b = p; break; case 1: r = q; g = v; b = p; break; case 2: r = p; g = v; b = t; break; case 3: r = p; g = q; b = v; break; case 4: r = t; g = p; b = v; break; default: r = v; g = p; b = q; }
        return new int[]{(int) (r * 255), (int) (g * 255), (int) (b * 255)};
    }

    /**
     * Series of the same study that can be fused onto base: PET/NM first, then others. Only series in the base's frame
     * of reference are offered: fusion blends in patient coordinates, so a series from another session or another
     * registration would be drawn out of place with nothing to show it.
     */
    public static List<Library.Series> candidates(Library.Study st, Library.Series base) {
        List<Library.Series> out = new java.util.ArrayList<>();
        String baseFor = frameOf(base);
        for (Library.Series s : Library.displaySeries(st)) {
            if (s == base || s.slices().size() < 2) continue;
            if (base != null && (baseFor.isEmpty() || !baseFor.equals(frameOf(s)))) continue;
            if ("PT".equals(s.modality) || "NM".equals(s.modality)) out.add(0, s);
            else if (!s.modality.equals(base == null ? "" : base.modality) && !"SR".equals(s.modality) && !"PR".equals(s.modality) && !"KO".equals(s.modality)) out.add(s);
        }
        return out;
    }
}
