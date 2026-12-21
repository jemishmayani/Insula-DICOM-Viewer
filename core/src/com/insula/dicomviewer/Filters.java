/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * Display filters for grayscale images: smooth (Gaussian, σ ≈ 1 pixel), sharpen (unsharp mask, radius 1, amount 1),
 * and edge enhance (unsharp mask, radius 2, amount 1.5). They change what is shown only: measurements, pixel values,
 * and saved files always use the original pixels.
 */
public final class Filters {
    private Filters() { }

    public static final int NONE = 0, SMOOTH = 1, SHARPEN = 2, EDGE = 3;
    public static final String[] NAMES = {"None", "Smooth", "Sharpen", "Edge enhance"};

    /** A filtered copy of img for display (pixel values filtered in the stored range), or img itself for NONE or colour. */
    public static RawImage apply(RawImage img, int kind) {
        if (kind == NONE || img == null || img.rgb || img.pix == null) return img;
        int w = img.w, h = img.h;
        int r = kind == EDGE ? 2 : 1;
        float[] blur = gauss(img.pix, w, h, r == 1 ? 1.0 : 2.0);
        RawImage o = new RawImage();
        o.w = w; o.h = h; o.rgb = false; o.mono1 = img.mono1;
        o.slope = img.slope; o.intercept = img.intercept; o.rowSp = img.rowSp; o.colSp = img.colSp;
        o.wc = img.wc; o.ww = img.ww; o.units = img.units; o.calib = img.calib; o.truncated = img.truncated; o.overlay = img.overlay; o.suv = img.suv;
        o.modLut = img.modLut; o.voiLuts = img.voiLuts; o.wcs = img.wcs; o.wws = img.wws; o.windowNames = img.windowNames;
        o.voiFunction = img.voiFunction; o.presInverse = img.presInverse;
        o.pix = new int[w * h];
        double amount = kind == EDGE ? 1.5 : 1.0;
        int lo = img.min, hi = img.max;
        for (int i = 0; i < o.pix.length; i++) {
            double v = kind == SMOOTH ? blur[i] : img.pix[i] + amount * (img.pix[i] - blur[i]);
            o.pix[i] = (int) Math.max(lo, Math.min(hi, Math.round(v)));
        }
        o.min = lo; o.max = hi;
        return o;
    }

    /** Separable Gaussian blur with edge clamping. */
    static float[] gauss(int[] src, int w, int h, double sigma) {
        int rad = (int) Math.ceil(sigma * 2.5);
        float[] k = new float[2 * rad + 1];
        float sum = 0;
        for (int i = -rad; i <= rad; i++) { k[i + rad] = (float) Math.exp(-i * i / (2 * sigma * sigma)); sum += k[i + rad]; }
        for (int i = 0; i < k.length; i++) k[i] /= sum;
        float[] tmp = new float[w * h], out = new float[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                float s = 0;
                for (int i = -rad; i <= rad; i++) { int xx = Math.max(0, Math.min(w - 1, x + i)); s += k[i + rad] * src[row + xx]; }
                tmp[row + x] = s;
            }
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float s = 0;
            for (int i = -rad; i <= rad; i++) { int yy = Math.max(0, Math.min(h - 1, y + i)); s += k[i + rad] * tmp[yy * w + x]; }
            out[y * w + x] = s;
        }
        return out;
    }
}
