/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;


/** One decoded frame: stored values (grayscale) or packed ARGB (color), plus calibration. */
public final class RawImage {
    public int w, h;
    public int[] pix;
    public boolean rgb, mono1;
    public double slope = 1, intercept = 0, rowSp, colSp, wc = Double.NaN, ww = Double.NaN;
    /** Where the pixel size came from when not Pixel Spacing ("ultrasound region", "your calibration"), or null. */
    public String calib;
    /** The file ends before the image does: the missing part is shown as zero, so the viewer warns about it. */
    public boolean truncated;
    /** DICOM overlay planes (60xx) for this frame: w × h, 1 = overlay pixel; null when there are none. */
    public byte[] overlay;
    public int min, max;
    public String units = "";
    /** PET: multiply a value (Bq/ml) by this for SUV (body weight); 0 when not available. */
    public double suv;
    /** Height of a pixel relative to its width, from Pixel Aspect Ratio, for images with no pixel size (1 = square). */
    public double pixelAspect = 1;
    /**
     * Ultrasound: the parts of the screen that have their own scale, each {x0, y0, x1, y1, unitX, unitY, perPixelX,
     * perPixelY} (units as in Physical Units, 0018,6024: 3 = cm, 4 = seconds, 7 = cm/s), or null. A length is in
     * millimetres only inside a part measured in centimetres; a Doppler trace beside it has other units.
     */
    public double[][] regions;

    /** Patient Orientation (0020,0020): which way the rows and columns run ("L", "F"), for X-rays with no position; or null. */
    public String[] patientOrient;

    /** Copies everything that says what the pixels mean and how large they are (not the pixels, size or range). */
    RawImage describedLike(RawImage s) {
        mono1 = s.mono1; slope = s.slope; intercept = s.intercept; rowSp = s.rowSp; colSp = s.colSp; wc = s.wc; ww = s.ww;
        calib = s.calib; truncated = s.truncated; overlay = s.overlay; units = s.units; suv = s.suv;
        pixelAspect = s.pixelAspect; regions = s.regions; patientOrient = s.patientOrient;
        modLut = s.modLut; voiLuts = s.voiLuts; wcs = s.wcs; wws = s.wws; windowNames = s.windowNames;
        voiFunction = s.voiFunction; presInverse = s.presInverse;
        return this;
    }

    /** Height ÷ width of a pixel for drawing and for angles: from the pixel size when known, else Pixel Aspect Ratio. */
    public double aspect() { return rowSp > 0 && colSp > 0 ? rowSp / colSp : pixelAspect > 0 ? pixelAspect : 1; }

    // ---- the file's grayscale display settings (DICOM PS3.3 C.11), set by GrayLut.readDisplay ----
    /** Modality LUT: replaces slope and intercept when present. */
    public GrayLut modLut;
    /** VOI LUTs from the file (alternatives to the window), or null. */
    public GrayLut[] voiLuts;
    /** Every Window Center / Width pair in the file with its explanation (may be ""), or null. */
    public double[] wcs, wws;
    public String[] windowNames;
    /** VOI LUT Function: GrayLut.LINEAR, LINEAR_EXACT or SIGMOID; applies to any window, the file's or yours. */
    public int voiFunction = GrayLut.LINEAR;
    /** Presentation LUT Shape INVERSE: show low values bright, as for MONOCHROME1. */
    public boolean presInverse;

    public void computeRange() {
        if (rgb || pix == null || pix.length == 0) { min = 0; max = 255; return; }
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int v : pix) { if (v < lo) lo = v; if (v > hi) hi = v; }
        min = lo; max = hi;
    }

    /** A stored value in modality units: through the Modality LUT when the file has one, else slope and intercept. */
    public double modality(double stored) { return modLut != null ? modLut.at(stored) : stored * slope + intercept; }

    public double modMin() { return modLut != null ? modLut.range(min, max)[0] : Math.min(min * slope + intercept, max * slope + intercept); }
    public double modMax() { return modLut != null ? modLut.range(min, max)[1] : Math.max(min * slope + intercept, max * slope + intercept); }

    boolean hasFileWindow() { return !Double.isNaN(wc) && !Double.isNaN(ww) && ww > 0; }

    public double[] defaultWindow() {
        if (rgb) return new double[]{127.5, 256};
        if (hasFileWindow()) return new double[]{wc, ww};
        if (voiLuts != null) { GrayLut l = voiLuts[0]; return new double[]{l.first + l.data.length / 2.0, Math.max(1, l.data.length)}; }
        return autoWindow();
    }

    /**
     * The file's VOI LUT to show by default (an index into voiLuts), or -1 for the window. The standard leaves the
     * choice between a window and a VOI LUT to the viewer; the window is used when the file gives one, as most
     * PACS do, and the VOI LUT when it is the only setting.
     */
    public int defaultVoiLut() { return !rgb && voiLuts != null && !hasFileWindow() ? 0 : -1; }

    /** The VOI LUT with this index, or null for none or out of range. */
    public GrayLut voiLut(int k) { return voiLuts != null && k >= 0 && k < voiLuts.length ? voiLuts[k] : null; }

    /** Name of the file's k-th window (its explanation, or "Window k+1"). */
    public String windowName(int k) {
        String n = windowNames != null && k < windowNames.length ? windowNames[k] : "";
        return n == null || n.isEmpty() ? "Window " + (k + 1) : n;
    }

    /** Name of the file's k-th VOI LUT (its explanation, or "Curve k+1"). */
    public String voiLutName(int k) {
        GrayLut l = voiLut(k);
        return l == null || l.explanation.isEmpty() ? "Curve " + (k + 1) : l.explanation;
    }

    /** True for maps of small fractional numbers (diffusion coefficients, ratios), where a window narrower than 1 makes sense. */
    boolean fineValues() {
        if (rgb || slope == Math.rint(slope) || modLut != null) return false;
        double span = Math.abs(max - (double) min) * Math.abs(slope);
        return span > 0 && span < 100;
    }

    /** The narrowest window worth offering: 1 for whole-number images, a thousandth of the range for fine maps. */
    public double minWindow() { return fineValues() ? Math.abs(max - (double) min) * Math.abs(slope) / 1000 : 1; }

    /** A window level or width as text: whole numbers, or enough decimals to be useful for fine maps. */
    public String windowText(double v) {
        if (!fineValues()) return Measure.fmtVal(Math.round(v));
        double span = Math.abs(max - (double) min) * Math.abs(slope);
        return String.format(java.util.Locale.US, "%." + Math.max(0, Math.min(8, 2 - (int) Math.floor(Math.log10(span)))) + "f", v);
    }

    public double[] autoWindow() {
        double lo = modMin(), hi = modMax();
        // Maps of small numbers (diffusion coefficients, ratios, fractions) span less than 1: a width of 1 would show
        // them as one flat grey. Whole-number images keep the standard's minimum width.
        return new double[]{(lo + hi) / 2, fineValues() ? hi - lo : Math.max(1, hi - lo)};
    }

    public double value(int x, int y) { return modality(pix[y * w + x]); }
    public long bytes() {
        long b = (long) w * h * 4 + 64;
        if (modLut != null) b += 4L * modLut.data.length;
        if (voiLuts != null) for (GrayLut l : voiLuts) b += 4L * l.data.length;
        return b;
    }

    public void render(int[] out, double c, double width, boolean invert) { render(out, c, width, invert, 1, null); }
    public void render(int[] out, double c, double width, boolean invert, int step) { render(out, c, width, invert, step, null); }

    /**
     * Maps stored values to ARGB: Modality LUT (or slope and intercept), then the VOI LUT voi when given, else the
     * window through the file's VOI LUT Function, then the Presentation LUT (MONOCHROME1 or INVERSE shows low values
     * bright). step > 1 renders a (w/step) x (h/step) preview by sampling. Large images are split across CPU cores.
     */
    public void render(final int[] out, double c, double width, boolean invert, final int step, final GrayLut voi) {
        final int ow = Math.max(1, w / step), oh = Math.max(1, h / step);
        if (rgb) {
            final boolean inv = invert;
            Volume.RowTask t = new Volume.RowTask() {
                public void rows(int y0, int y1) {
                    for (int y = y0; y < y1; y++) {
                        int so = y * step * w, o = y * ow;
                        for (int x = 0; x < ow; x++) { int p = pix[so + x * step]; out[o + x] = inv ? (0xFF000000 | (~p & 0xFFFFFF)) : (p | 0xFF000000); }
                    }
                }
            };
            if ((long) ow * oh > 250000) Volume.parallelRows(oh, t); else t.rows(0, oh);
            return;
        }
        final boolean inv = invert ^ (mono1 || presInverse);
        // The standard's LINEAR window moves by half a unit and needs a width of 1 or more, which only suits
        // whole-number values: narrower windows (maps of small fractions) use the exact form, which has no such limit.
        final boolean exact = width < 1 || (fineValues() && !hasFileWindow());
        final double ww2 = exact ? Math.max(1e-12, width) : Math.max(1, width);
        final double lo = c - 0.5 - (ww2 - 1) / 2, hi = c - 0.5 + (ww2 - 1) / 2, cc = c;
        long range = (long) max - min + 1;
        Volume.RowTask t;
        if (range > 0 && range <= (1 << 20)) {
            final int[] lut = new int[(int) range];
            for (int i = 0; i < range; i++) lut[i] = shade(modality(min + i), c, ww2, lo, hi, inv, voi, exact);
            final int mn = min;
            t = new Volume.RowTask() {
                public void rows(int y0, int y1) {
                    for (int y = y0; y < y1; y++) {
                        int so = y * step * w, o = y * ow;
                        if (step == 1) for (int x = 0; x < ow; x++) out[o + x] = lut[pix[so + x] - mn];
                        else for (int x = 0; x < ow; x++) out[o + x] = lut[pix[so + x * step] - mn];
                    }
                }
            };
        } else {
            t = new Volume.RowTask() {
                public void rows(int y0, int y1) {
                    for (int y = y0; y < y1; y++) {
                        int so = y * step * w, o = y * ow;
                        for (int x = 0; x < ow; x++) out[o + x] = shade(modality(pix[so + x * step]), cc, ww2, lo, hi, inv, voi, exact);
                    }
                }
            };
        }
        if ((long) ow * oh > 250000) Volume.parallelRows(oh, t); else t.rows(0, oh);
    }

    /** One modality value to a gray ARGB pixel: through voi when given, else the window with this image's VOI LUT Function. */
    int shade(double v, double c, double w, double lo, double hi, boolean inv, GrayLut voi, boolean exact) {
        int y;
        if (voi != null) y = (int) Math.round(voi.at(v) * 255.0 / voi.maxOut());
        else if (voiFunction == GrayLut.SIGMOID) y = (int) Math.round(255 / (1 + Math.exp(-4 * (v - c) / w)));
        else if (voiFunction == GrayLut.LINEAR_EXACT || exact) {
            if (v <= c - w / 2) y = 0;
            else if (v > c + w / 2) y = 255;
            else y = (int) (((v - c) / w + 0.5) * 255);
        } else return gray(v, c, w, lo, hi, inv);
        if (y < 0) y = 0; if (y > 255) y = 255;
        if (inv) y = 255 - y;
        return 0xFF000000 | (y << 16) | (y << 8) | y;
    }

    /** The standard LINEAR window (PS3.3 C.11.2.1.2.1). */
    static int gray(double v, double c, double w, double lo, double hi, boolean inv) {
        int y;
        if (v <= lo) y = 0;
        else if (v > hi) y = 255;
        else { y = (int) (((v - (c - 0.5)) / (w - 1) + 0.5) * 255); if (y < 0) y = 0; if (y > 255) y = 255; }
        if (inv) y = 255 - y;
        return 0xFF000000 | (y << 16) | (y << 8) | y;
    }

    /** A small preview, at most size pixels across, with the default window; wh receives {width, height}. */
    public int[] thumbPixels(int size, int[] wh) {
        double[] d = defaultWindow();
        int[] full = new int[w * h];
        render(full, d[0], d[1], false, 1, voiLut(defaultVoiLut()));
        float s = Math.min(1f, (float) size / Math.max(w, h));
        int tw = Math.max(1, Math.round(w * s)), th = Math.max(1, Math.round(h * s));
        int[] t = new int[tw * th];
        for (int y = 0; y < th; y++) {
            int sy = Math.min(h - 1, (int) (y / s));
            for (int x = 0; x < tw; x++) t[y * tw + x] = full[sy * w + Math.min(w - 1, (int) (x / s))];
        }
        wh[0] = tw; wh[1] = th;
        return t;
    }
}
