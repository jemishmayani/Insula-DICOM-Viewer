/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.List;

/**
 * A grayscale lookup table from the file: a Modality LUT (stored values to modality units) or a VOI LUT (modality
 * units to display shades), DICOM PS3.3 C.11.1 and C.11.2. Also reads the rest of a file's grayscale display settings
 * (every window, the VOI LUT Function, Presentation LUT Shape) into a decoded frame.
 */
public final class GrayLut {
    /** VOI LUT Function (0028,1056): how Window Center and Width are applied. */
    public static final int LINEAR = 0, LINEAR_EXACT = 1, SIGMOID = 2;

    /** The first input value mapped; inputs below it map to the first entry. */
    public final int first;
    public final int[] data;
    /** Bits per output entry: the output range is 0 .. 2^bits - 1. */
    public final int bits;
    /** LUT Explanation (0028,3003), or "". */
    public final String explanation;

    GrayLut(int first, int[] data, int bits, String explanation) {
        this.first = first; this.data = data; this.bits = bits; this.explanation = explanation == null ? "" : explanation;
    }

    /** The output for an input value; inputs past the last entry map to the last entry (C.11.2.1.1). */
    public int at(double x) {
        double i = Math.floor(x) - first;
        if (!(i > 0)) return data[0];
        if (i >= data.length) return data[data.length - 1];
        return data[(int) i];
    }

    /** The largest output value the table can give: 2^bits - 1. */
    public int maxOut() { return (1 << bits) - 1; }

    /** Smallest and largest output for inputs lo..hi. */
    double[] range(double lo, double hi) {
        int a = (int) Math.max(0, Math.min(data.length - 1, Math.floor(lo) - first));
        int b = (int) Math.max(0, Math.min(data.length - 1, Math.floor(hi) - first));
        double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
        for (int i = Math.min(a, b); i <= Math.max(a, b); i++) { mn = Math.min(mn, data[i]); mx = Math.max(mx, data[i]); }
        return new double[]{mn, mx};
    }

    /**
     * Reads one LUT item (LUT Descriptor, LUT Data, LUT Explanation), or null when it is missing or damaged.
     * signedFirst: read the descriptor's first value as SS rather than US.
     */
    static GrayLut read(Dicom.DataSet item, boolean signedFirst) {
        if (item == null) return null;
        int[] desc = item.getIntArray(0x00283002);
        Dicom.Element de = item.get(0x00283006);
        if (desc == null || desc.length < 3 || de == null || de.items != null || de.length <= 0) return null;
        int n = desc[0] == 0 ? 65536 : desc[0] & 0xFFFF;
        int first = desc[1] & 0xFFFF;
        if (signedFirst && first > 32767) first -= 65536;
        int bits = desc[2];
        if (bits < 1 || bits > 16) bits = 16;
        int[] data = new int[n];
        if (de.length >= 2 * n) {
            for (int i = 0; i < n; i++) data[i] = item.u16(de.offset + 2 * i);
        } else if (de.length >= n && bits <= 8) {
            // 8-bit entries stored one per byte (PS3.3 C.11.1.1.1); the usual alternative pads each to 16 bits
            for (int i = 0; i < n; i++) data[i] = item.buf[de.offset + i] & 255;
        } else return null;
        // Some files declare fewer bits than the data uses: trust the data so the brightest entries don't wrap
        int mx = 0;
        for (int v : data) mx = Math.max(mx, v);
        while (bits < 16 && mx > (1 << bits) - 1) bits++;
        return new GrayLut(first, data, bits, item.getString(0x00283003));
    }

    static int function(String s) {
        if (s == null) return LINEAR;
        s = s.trim().toUpperCase(java.util.Locale.ROOT);
        return s.equals("SIGMOID") ? SIGMOID : s.equals("LINEAR_EXACT") ? LINEAR_EXACT : LINEAR;
    }

    /**
     * Copies the file's grayscale display settings for one frame into r: the Modality LUT (which replaces Rescale
     * Slope and Intercept), every Window Center / Width pair with its explanation, the VOI LUT Function, every VOI
     * LUT, and the Presentation LUT Shape. Enhanced multi-frame files can give the window, function, and VOI LUTs
     * per frame (Frame VOI LUT Sequence). Call after r.computeRange().
     */
    static void readDisplay(Dicom.DataSet ds, int frame, RawImage r) {
        if (r.rgb) return;
        int pr = ds.getInt(0x00280103, 0);
        r.modLut = read(ds.item(0x00283000, 0), pr == 1);

        Dicom.DataSet voiSrc = ds;
        Dicom.DataSet fv = Library.fg(ds, frame, 0x00289132);
        double[] wc = ds.getDoubles(0x00281050), ww = ds.getDoubles(0x00281051);
        String[] names = ds.getStrings(0x00281055);
        String fn = ds.getString(0x00281056);
        if (fv != null) {
            double[] a = fv.getDoubles(0x00281050), b = fv.getDoubles(0x00281051);
            if (a != null && b != null) { wc = a; ww = b; names = fv.getStrings(0x00281055); }
            if (fv.getString(0x00281056) != null) fn = fv.getString(0x00281056);
            if (fv.has(0x00283010)) voiSrc = fv;
        }
        r.voiFunction = function(fn);
        if (wc != null && ww != null) {
            List<double[]> pairs = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for (int i = 0; i < Math.min(wc.length, ww.length); i++) {
                if (!(ww[i] > 0) || Double.isNaN(wc[i])) continue;
                pairs.add(new double[]{wc[i], ww[i]});
                labels.add(names != null && i < names.length ? names[i].trim() : "");
            }
            if (!pairs.isEmpty()) {
                r.wcs = new double[pairs.size()]; r.wws = new double[pairs.size()];
                for (int i = 0; i < pairs.size(); i++) { r.wcs[i] = pairs.get(i)[0]; r.wws[i] = pairs.get(i)[1]; }
                r.windowNames = labels.toArray(new String[0]);
            }
        }

        // The VOI LUT's first input value is in the Modality LUT's output units: signed when those can be negative
        boolean signedIn = r.modLut == null && (pr == 1 || r.modMin() < 0);
        Dicom.Element seq = voiSrc.get(0x00283010);
        if (seq != null && seq.items != null) {
            List<GrayLut> l = new ArrayList<>();
            for (Dicom.DataSet it : seq.items) { GrayLut g = read(it, signedIn); if (g != null) l.add(g); }
            if (!l.isEmpty()) r.voiLuts = l.toArray(new GrayLut[0]);
        }

        String shape = ds.getString(0x20500020);
        r.presInverse = shape != null && shape.trim().equalsIgnoreCase("INVERSE");
    }
}
