/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.List;

/** Measurement results (lengths, angles, ROI statistics, hematoma volume) for an image, shared by Android and desktop. */
public final class Measure {
    public static String describe(RawImage img, Ann a) {
        switch (a.type) {
            case Ann.T_LENGTH: return (a.text.isEmpty() ? "Length" : a.text) + "  " + fmtLen(img, a.p[0], a.p[1], a.p[2], a.p[3]);
            case Ann.T_ANGLE: return String.format("Angle  %.1f°", angleAt(img, a.p[0], a.p[1], a.p[2], a.p[3], a.p[4], a.p[5]));
            case Ann.T_COBB: return Float.isNaN(a.p[4]) ? "Cobb angle" : String.format("Cobb angle  %.1f°", cobb(img, a.p));
            case Ann.T_ELLIPSE: case Ann.T_RECT: {
                List<String> st = roiStats(img, a);
                return (a.type == Ann.T_ELLIPSE ? "Ellipse  " : "Rectangle  ") + st.get(0) + (st.size() > 1 ? "  " + st.get(1) : "");
            }
            case Ann.T_PROBE: return "Pixel value  " + valueAt(img, a.p[0], a.p[1]);
            case Ann.T_ARROW: return a.text.isEmpty() ? "Arrow (no label)" : "Arrow  \u201c" + a.text + "\u201d";
            case Ann.T_PTLINE: return (a.text.isEmpty() ? "Point to line" : a.text) + (Float.isNaN(a.p[4]) ? "" : "  " + ptLineText(img, a.p));
            case Ann.T_CIRCLE: {
                List<String> st = roiStats(img, a);
                return "Circle  " + st.get(0) + (st.size() > 1 ? "  " + st.get(1) : "");
            }
            case Ann.T_FREEHAND: {
                List<String> st = polygonStats(img, a.p);
                return (a.text.isEmpty() ? "Freehand ROI" : a.text) + "  " + st.get(0) + (st.size() > 1 ? "  " + st.get(1) : "");
            }
            case Ann.T_PATH: return (a.text.isEmpty() ? "Curve length" : a.text) + "  " + pathLength(img, a.p);
            case Ann.T_RATIO: return (a.text.isEmpty() ? "Ratio" : a.text) + (Float.isNaN(a.p[4]) ? "" : "  " + ratioText(img, a.p));
            case Ann.T_TEXT: return a.text.isEmpty() ? "Text (empty)" : "Text  \u201c" + a.text + "\u201d";
            case Ann.T_ABC: return "Hematoma ABC/2" + (Float.isNaN(a.p[4]) ? "" : "  A " + fmtLen(img, a.p[0], a.p[1], a.p[2], a.p[3]) + ", B " + fmtLen(img, a.p[4], a.p[5], a.p[6], a.p[7])) + (abcVolume(img, a).isEmpty() ? "" : "  " + abcVolume(img, a));
        }
        return "Annotation";
    }

    /**
     * The size of a pixel (mm, {across, down}) for a measurement through these points (x, y pairs), or null when a
     * length there has no millimetres: an image without a pixel size, or on ultrasound a measurement that isn't inside
     * one part of the screen drawn in centimetres (a Doppler or M-mode trace has seconds and cm/s along its sides).
     */
    static double[] scale(RawImage img, float... p) {
        if (img == null) return null;
        double[] whole = calibrated(img) ? new double[]{img.colSp, img.rowSp} : null;
        if (img.regions == null) return whole;
        double[] r = regionAt(img, p);
        if (r != null) return r[4] == 3 && r[5] == 3 && r[6] > 0 && r[7] > 0 ? new double[]{r[6] * 10, r[7] * 10} : null;
        // Outside or across the regions the file gives no scale, unless you calibrated the image yourself or it has Pixel Spacing.
        if (whole == null || "ultrasound region".equals(img.calib)) return null;
        for (double[] q : img.regions) if (q[4] != 3 || q[5] != 3) for (int i = 0; i + 1 < p.length; i += 2) if (inRegion(q, p[i], p[i + 1], 0)) return null;
        return whole;
    }

    static boolean inRegion(double[] r, float x, float y, double tol) { return x >= r[0] - tol && y >= r[1] - tol && x <= r[2] + 1 + tol && y <= r[3] + 1 + tol; }

    /** The ultrasound region holding every point, or null. */
    static double[] regionAt(RawImage img, float... p) {
        double[] best = null;
        for (double[] r : img.regions) {
            boolean all = true;
            for (int i = 0; i + 1 < p.length && all; i += 2) all = Float.isNaN(p[i]) || inRegion(r, p[i], p[i + 1], 2);
            // a colour box or an inset lies on top of the picture around it: the smaller region is the one meant
            if (all && (best == null || area(r) < area(best))) best = r;
        }
        return best;
    }

    private static double area(double[] r) { return Math.abs((r[2] - r[0]) * (r[3] - r[1])); }

    /** A line on a Doppler or M-mode trace: time across, and velocity or depth down; null when it isn't on one. */
    static String traceText(RawImage img, float x1, float y1, float x2, float y2) {
        if (img == null || img.regions == null) return null;
        double[] r = regionAt(img, x1, y1, x2, y2);
        if (r == null || r[4] != 4 || !(r[6] > 0) || !(r[7] > 0)) return null;
        String t = String.format("%.2f s", Math.abs(x2 - x1) * r[6]);
        double dy = Math.abs(y2 - y1) * r[7];
        return r[5] == 7 ? t + "  \u0394v " + String.format("%.1f cm/s", dy) : r[5] == 3 ? t + "  \u2195 " + String.format("%.1f mm", dy * 10) : t;
    }

    /** How much taller than wide a pixel counts for angles and round shapes at these points: {across, down}. */
    static double[] shape(RawImage img, float... p) {
        double[] k = scale(img, p);
        return k != null ? k : new double[]{1, img == null ? 1 : img.aspect()};
    }

    static double sx(RawImage img) { return img != null && img.colSp > 0 ? img.colSp : 0; }
    static double sy(RawImage img) { return img != null && img.rowSp > 0 ? img.rowSp : 0; }

    /**
     * Length in mm for an on-screen scale bar: the longest round value (1, 2, 5 × 10ⁿ mm) that fits in maxPx at the given
     * screen pixels per mm, or 0 when even 1 mm doesn't fit or the image isn't calibrated.
     */
    static double scaleBarMm(double pxPerMm, double maxPx) {
        if (!(pxPerMm > 0)) return 0;
        double best = 0;
        for (double mm : new double[]{1, 2, 5, 10, 20, 50, 100, 200, 500}) if (mm * pxPerMm <= maxPx) best = mm;
        return best;
    }

    /** Where the pixel size came from, for the scale bar: empty for Pixel Spacing in the patient plane. */
    public static String calibNote(RawImage img) {
        if (img == null || img.calib == null) return "";
        if (img.calib.startsWith("your")) return " · calibrated";
        if (img.calib.startsWith("ultrasound")) return " · US region";
        if (img.calib.startsWith("detector")) return " · at detector";
        if (img.calib.startsWith("magnification")) return " · magnif. corrected";
        return "";
    }

    static String scaleLabel(double mm) { return mm >= 10 ? Measure.fmt1(mm / 10) + " cm" : Measure.fmt1(mm) + " mm"; }

    static String fmt1(double v) { return Math.abs(v - Math.rint(v)) < 1e-9 ? String.valueOf((long) Math.rint(v)) : String.format(java.util.Locale.US, "%.1f", v); }
    static boolean calibrated(RawImage img) { return sx(img) > 0 && sy(img) > 0; }

    /** Foot of the perpendicular from (px, py) to the line through (ax, ay)-(bx, by). */
    public static float[] foot(float ax, float ay, float bx, float by, float px, float py) {
        float ux = bx - ax, uy = by - ay, l2 = ux * ux + uy * uy;
        float t = l2 < 1e-9f ? 0 : ((px - ax) * ux + (py - ay) * uy) / l2;
        return new float[]{ax + t * ux, ay + t * uy};
    }

    /** Perpendicular distance from point p[4..5] to the line p[0..3], in the image's units. */
    static String ptLineText(RawImage img, float[] p) {
        // square to the line on the patient, which isn't square in pixels when they're taller than wide
        float[] k = new float[2];
        double[] sh = shape(img, p[0], p[1], p[2], p[3], p[4], p[5]);
        k[0] = (float) sh[0]; k[1] = (float) sh[1];
        float[] f = foot(p[0] * k[0], p[1] * k[1], p[2] * k[0], p[3] * k[1], p[4] * k[0], p[5] * k[1]);
        return fmtLen(img, p[4], p[5], f[0] / k[0], f[1] / k[1]);
    }

    /** Length in millimetres, or NaN if the image has no pixel spacing. */
    static double lenMm(RawImage img, float x1, float y1, float x2, float y2) {
        double[] k = scale(img, x1, y1, x2, y2);
        return k != null ? Math.hypot((x2 - x1) * k[0], (y2 - y1) * k[1]) : Double.NaN;
    }

    /** "ABC/2 = 24.1 mL" once the number of slices (C) has been entered; stored in the annotation text as "C=<cm>". */
    static String abcVolume(RawImage img, Ann a) {
        if (a.type != Ann.T_ABC || Float.isNaN(a.p[4]) || !a.text.startsWith("C=")) return "";
        try {
            double c = Double.parseDouble(a.text.substring(2));
            double A = lenMm(img, a.p[0], a.p[1], a.p[2], a.p[3]) / 10, B = lenMm(img, a.p[4], a.p[5], a.p[6], a.p[7]) / 10;
            if (Double.isNaN(A) || Double.isNaN(B)) return "";
            return String.format("ABC/2 \u2248 %.1f mL (C %.1f cm)", A * B * c / 2, c);
        } catch (Exception e) { return ""; }
    }

    /** mm per pixel so that this line measures mm (square pixels), or 0 if the line is too short. */
    static double calibrationFor(Ann a, double mm) { return calibrationFor(a, mm, null); }

    /** As above for an image whose pixels may not be square: the width of a pixel in mm. */
    static double calibrationFor(Ann a, double mm, RawImage img) {
        if (a == null || a.p.length < 4 || !(mm > 0)) return 0;
        double px = Math.hypot(a.p[2] - a.p[0], (a.p[3] - a.p[1]) * (img == null ? 1 : img.aspect()));
        return px < 3 ? 0 : mm / px;
    }

    static String fmtLen(RawImage img, float x1, float y1, float x2, float y2) {
        double[] k = scale(img, x1, y1, x2, y2);
        if (k != null) return mmText(Math.hypot((x2 - x1) * k[0], (y2 - y1) * k[1])) + atDetector(img);
        String t = traceText(img, x1, y1, x2, y2);
        return t != null ? t : String.format("%.1f px", Math.hypot(x2 - x1, y2 - y1));
    }

    static String mmText(double d) { return d >= 100 ? String.format("%.1f cm", d / 10) : String.format("%.1f mm", d); }

    /** Lengths from Imager Pixel Spacing with no magnification factor are at the detector, larger than at the patient. */
    static String atDetector(RawImage img) { return img != null && img.calib != null && img.calib.startsWith("detector") ? " (at detector)" : ""; }

    static double angleAt(RawImage img, float ax, float ay, float vx, float vy, float bx, float by) {
        double[] sh = shape(img, ax, ay, vx, vy, bx, by);
        double kx = sh[0], ky = sh[1];
        double ux = (ax - vx) * kx, uy = (ay - vy) * ky, wx = (bx - vx) * kx, wy = (by - vy) * ky;
        double l = Math.hypot(ux, uy) * Math.hypot(wx, wy);
        if (!(l > 0)) return 0;   // an arm of no length has no direction
        double c = (ux * wx + uy * wy) / l;
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, c))));
    }

    static double cobb(RawImage img, float[] p) {
        double[] sh = shape(img, p);
        double kx = sh[0], ky = sh[1];
        double a1 = Math.atan2((p[3] - p[1]) * ky, (p[2] - p[0]) * kx), a2 = Math.atan2((p[7] - p[5]) * ky, (p[6] - p[4]) * kx);
        double d = Math.abs(Math.toDegrees(a1 - a2)) % 180;
        return d > 90 ? 180 - d : d;
    }

    static String valueAt(RawImage img, float fx, float fy) {
        int x = (int) Math.floor(fx), y = (int) Math.floor(fy);
        if (img == null || x < 0 || y < 0 || x >= img.w || y >= img.h) return "outside image";
        if (img.rgb) { int p = img.pix[y * img.w + x]; return "RGB " + ((p >> 16) & 255) + "," + ((p >> 8) & 255) + "," + (p & 255); }
        double v = img.value(x, y);
        if (img.suv > 0) return String.format("SUV %.2f", v * img.suv) + (img.units.isEmpty() ? "" : "  (" + fmtVal(v) + " " + img.units + ")");
        return (img.fineValues() ? fineText(v) : fmtVal(v)) + (img.units.isEmpty() ? "" : " " + img.units);
    }

    /** A small fractional value with four significant digits (0.0008123 rather than 0.00). */
    static String fineText(double v) {
        if (v == 0) return "0";
        int d = 3 - (int) Math.floor(Math.log10(Math.abs(v)));
        return String.format("%." + Math.max(0, Math.min(10, d)) + "f", v);
    }

    /** Text for an average or spread, with decimals to suit the image's values. */
    private static String avg(RawImage img, double v) { return img.fineValues() ? fineText(v) : String.format("%.1f", v); }
    private static String one(RawImage img, double v) { return img.fineValues() ? fineText(v) : fmtVal(v); }

    static String fmtVal(double v) { return Math.abs(v - Math.rint(v)) < 1e-6 ? String.valueOf((long) Math.rint(v)) : String.format("%.2f", v); }

    /** The bounding box of a circle ROI (centre p0, edge p1), as an ellipse in image pixels with the true aspect. */
    public static float[] circleBox(RawImage img, float[] p) {
        double[] sh = shape(img, p[0], p[1], p[2], p[3]);
        double kx = sh[0], ky = sh[1];
        double r = Math.hypot((p[2] - p[0]) * kx, (p[3] - p[1]) * ky);
        float rx = (float) (r / kx), ry = (float) (r / ky);
        return new float[]{p[0] - rx, p[1] - ry, p[0] + rx, p[1] + ry};
    }

    static List<String> roiStats(RawImage img, Ann a) {
        if (a.type == Ann.T_CIRCLE) { Ann e = new Ann(Ann.T_ELLIPSE, circleBox(img, a.p)); return roiStats(img, e); }
        List<String> out = new ArrayList<>();
        float x0 = Math.min(a.p[0], a.p[2]), x1 = Math.max(a.p[0], a.p[2]), y0 = Math.min(a.p[1], a.p[3]), y1 = Math.max(a.p[1], a.p[3]);
        double cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, rx = (x1 - x0) / 2, ry = (y1 - y0) / 2;
        double area;
        if (a.type == Ann.T_ELLIPSE) area = Math.PI * rx * ry; else area = (x1 - x0) * (y1 - y0);
        out.add(fmtArea(img, area, x0, y0, x1, y1));
        if (img == null || img.rgb) return out;
        int ix0 = Math.max(0, (int) Math.floor(x0)), ix1 = Math.min(img.w - 1, (int) Math.ceil(x1)),
                iy0 = Math.max(0, (int) Math.floor(y0)), iy1 = Math.min(img.h - 1, (int) Math.ceil(y1));
        double sum = 0, sum2 = 0, mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
        long n = 0;
        for (int y = iy0; y <= iy1; y++) for (int x = ix0; x <= ix1; x++) {
            double px = x + 0.5, py = y + 0.5;
            if (px < x0 || px > x1 || py < y0 || py > y1) continue;
            if (a.type == Ann.T_ELLIPSE && rx > 0 && ry > 0) { double dx = (px - cx) / rx, dy = (py - cy) / ry; if (dx * dx + dy * dy > 1) continue; }
            double v = img.value(x, y);
            sum += v; sum2 += v * v; n++;
            if (v < mn) mn = v; if (v > mx) mx = v;
        }
        if (n > 0) {
            double mean = sum / n, sd = Math.sqrt(Math.max(0, sum2 / n - mean * mean));
            String u = img.units.isEmpty() ? "" : " " + img.units;
            if (img.suv > 0) out.add(String.format("SUVmax %.2f  SUVmean %.2f", mx * img.suv, mean * img.suv));
            out.add("Mean " + avg(img, mean) + u + "  SD " + avg(img, sd));
            out.add("Min " + one(img, mn) + "  Max " + one(img, mx) + "  n=" + n);
        }
        return out;
    }

    /** An area of px2 square pixels inside the box x0, y0 to x1, y1. */
    static String fmtArea(RawImage img, double px2, float x0, float y0, float x1, float y1) {
        double[] k = scale(img, x0, y0, x1, y1);
        if (k != null) { double mm2 = px2 * k[0] * k[1]; return (mm2 >= 100 ? String.format("Area %.2f cm²", mm2 / 100) : String.format("Area %.1f mm²", mm2)) + atDetector(img); }
        return String.format("Area %.0f px²", px2);
    }

    /** Area, mean, SD, min and max inside a closed polygon (x, y pairs in image pixels). */
    public static List<String> polygonStats(RawImage img, float[] p) {
        List<String> out = new ArrayList<>();
        int n = p.length / 2;
        double area = 0;
        float x0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y0 = Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            area += p[2 * i] * p[2 * j + 1] - p[2 * j] * p[2 * i + 1];
            x0 = Math.min(x0, p[2 * i]); x1 = Math.max(x1, p[2 * i]); y0 = Math.min(y0, p[2 * i + 1]); y1 = Math.max(y1, p[2 * i + 1]);
        }
        out.add(fmtArea(img, Math.abs(area) / 2, x0, y0, x1, y1));
        if (img == null || img.rgb || n < 3) return out;
        int ix0 = Math.max(0, (int) Math.floor(x0)), ix1 = Math.min(img.w - 1, (int) Math.ceil(x1)),
                iy0 = Math.max(0, (int) Math.floor(y0)), iy1 = Math.min(img.h - 1, (int) Math.ceil(y1));
        double sum = 0, sum2 = 0, mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
        long c = 0;
        for (int y = iy0; y <= iy1; y++) for (int x = ix0; x <= ix1; x++) {
            if (!inside(p, x + 0.5f, y + 0.5f)) continue;
            double v = img.value(x, y);
            sum += v; sum2 += v * v; c++;
            if (v < mn) mn = v; if (v > mx) mx = v;
        }
        if (c > 0) {
            double mean = sum / c, sd = Math.sqrt(Math.max(0, sum2 / c - mean * mean));
            String u = img.units.isEmpty() ? "" : " " + img.units;
            if (img.suv > 0) out.add(String.format("SUVmax %.2f  SUVmean %.2f", mx * img.suv, mean * img.suv));
            out.add("Mean " + avg(img, mean) + u + "  SD " + avg(img, sd));
            out.add("Min " + one(img, mn) + "  Max " + one(img, mx) + "  n=" + c);
        }
        return out;
    }

    /** Even-odd point-in-polygon test. */
    public static boolean inside(float[] p, float x, float y) {
        int n = p.length / 2;
        boolean in = false;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float xi = p[2 * i], yi = p[2 * i + 1], xj = p[2 * j], yj = p[2 * j + 1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) in = !in;
        }
        return in;
    }

    /** Length along an open path (x, y pairs). */
    public static String pathLength(RawImage img, float[] p) {
        double[] k = scale(img, p);
        double kx = k == null ? 1 : k[0], ky = k == null ? 1 : k[1], d = 0;
        for (int i = 0; i + 3 < p.length; i += 2) d += Math.hypot((p[i + 2] - p[i]) * kx, (p[i + 3] - p[i + 1]) * ky);
        return k == null ? String.format("%.1f px", d) : mmText(d) + atDetector(img);
    }

    /** Two lengths and their ratio, for example a cardiothoracic ratio (first line ÷ second line). */
    public static String ratioText(RawImage img, float[] p) {
        double[] k1 = shape(img, p[0], p[1], p[2], p[3]), k2 = shape(img, p[4], p[5], p[6], p[7]);
        boolean mm1 = scale(img, p[0], p[1], p[2], p[3]) != null, mm2 = scale(img, p[4], p[5], p[6], p[7]) != null;
        if (mm1 != mm2) return "\u2013 (" + fmtLen(img, p[0], p[1], p[2], p[3]) + " \u00f7 " + fmtLen(img, p[4], p[5], p[6], p[7]) + ")";   // different units: no ratio
        double a = Math.hypot((p[2] - p[0]) * k1[0], (p[3] - p[1]) * k1[1]), b = Math.hypot((p[6] - p[4]) * k2[0], (p[7] - p[5]) * k2[1]);
        if (b < 1e-9) return "";
        return String.format("%.2f", a / b) + " (" + fmtLen(img, p[0], p[1], p[2], p[3]) + " ÷ " + fmtLen(img, p[4], p[5], p[6], p[7]) + ")";
    }

    /**
     * The letters for a direction on an image that only has Patient Orientation (an X-ray): po says which way the rows
     * and columns run, and the opposite way gets the opposite letter.
     */
    public static String letters(double ix, double iy, String[] po) {
        if (po == null || po.length < 2) return "";
        boolean row = Math.abs(ix) >= Math.abs(iy);
        String s = row ? po[0] : po[1];
        if ((row ? ix : iy) >= 0) return s;
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) { int k = "LRAPHF".indexOf(c); b.append(k < 0 ? c : "RLPAFH".charAt(k)); }
        return b.toString();
    }

    /** Patient direction letters (for example "LP") for an image-plane direction, given the image orientation. */
    public static String letters(double ix, double iy, double[] o) {
        double x = ix * o[0] + iy * o[3], y = ix * o[1] + iy * o[4], z = ix * o[2] + iy * o[5];
        double n = Math.sqrt(x * x + y * y + z * z);
        if (n == 0) return "";
        x /= n; y /= n; z /= n;
        double[] a = {Math.abs(x), Math.abs(y), Math.abs(z)};
        String[] l = {x > 0 ? "L" : "R", y > 0 ? "P" : "A", z > 0 ? "H" : "F"};
        int i0 = 0, i1 = 1, i2 = 2;
        if (a[i1] > a[i0]) { int t = i0; i0 = i1; i1 = t; }
        if (a[i2] > a[i0]) { int t = i0; i0 = i2; i2 = t; }
        if (a[i2] > a[i1]) { int t = i1; i1 = i2; i2 = t; }
        StringBuilder sb = new StringBuilder(l[i0]);
        if (a[i1] > 0.25) sb.append(l[i1]);
        return sb.toString();
    }
}
