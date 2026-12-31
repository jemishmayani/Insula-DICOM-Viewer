/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * DICOM overlay planes (groups 6000–601E): 1-bit graphics or regions of interest stored beside the pixels (Overlay
 * Data, 60xx,3000), such as annotations, measurements, or text burned in by the modality. Multi-frame overlays follow
 * Image Frame Origin. Overlays embedded in unused pixel bits (retired) are read when Overlay Data is absent.
 */
final class Overlays {
    private Overlays() { }

    /** A w × h mask (1 = overlay pixel) for this frame, from every overlay plane, or null when there is none. */
    static byte[] mask(Dicom.DataSet ds, int frame, int w, int h, int[] rawPixels) {
        byte[] m = null;
        for (int g = 0x6000; g <= 0x601E; g += 2) {
            int base = g << 16;
            int rows = ds.getInt(base | 0x0010, 0), cols = ds.getInt(base | 0x0011, 0);
            if (rows <= 0 || cols <= 0) continue;
            int[] origin = ds.getIntArray(base | 0x0050);
            // the origin may be negative (an overlay that starts outside the image): it is a signed number
            int r0 = origin != null && origin.length >= 2 ? (short) origin[0] - 1 : 0, c0 = origin != null && origin.length >= 2 ? (short) origin[1] - 1 : 0;
            int frames = Math.max(1, ds.getInt(base | 0x0015, 1)), first = Math.max(1, ds.getInt(base | 0x0051, 1)) - 1;
            int f = frame - first;
            if (f < 0 || f >= frames) continue;
            Dicom.Element e = ds.get(base | 0x3000);
            if (m == null) m = new byte[w * h];
            boolean any = false;
            if (e != null && e.length > 0 && e.fragments == null) {
                long bitStart = (long) f * rows * cols;
                byte[] buf = ds.buf;
                for (int y = 0; y < rows; y++) {
                    int iy = y + r0;
                    if (iy < 0 || iy >= h) continue;
                    for (int x = 0; x < cols; x++) {
                        int ix = x + c0;
                        if (ix < 0 || ix >= w) continue;
                        long bit = bitStart + (long) y * cols + x;
                        long byteIdx = e.offset + (bit >> 3);
                        if (byteIdx >= e.offset + e.length || byteIdx >= buf.length) continue;
                        if (((buf[(int) byteIdx] >> (bit & 7)) & 1) != 0) { m[iy * w + ix] = 1; any = true; }
                    }
                }
            } else if (rawPixels != null && ds.getInt(base | 0x0100, 1) > 1) {
                // retired: the overlay lives in an unused bit of the pixel data itself
                int bp = ds.getInt(base | 0x0102, -1);
                if (bp < 0 || bp > 15) continue;
                for (int y = Math.max(0, -r0); y < rows && y + r0 < h; y++)
                    for (int x = Math.max(0, -c0); x < cols && x + c0 < w; x++) {
                        int i = (y + r0) * w + x + c0;
                        if (i >= 0 && i < rawPixels.length && ((rawPixels[i] >> bp) & 1) != 0) { m[i] = 1; any = true; }
                    }
            }
            if (!any && m != null) { boolean blank = true; for (byte b : m) if (b != 0) { blank = false; break; } if (blank) m = null; }
        }
        return m;
    }

    /** True when an overlay is stored in spare bits of the pixels themselves (retired, but still found in old files). */
    static boolean embedded(Dicom.DataSet ds) {
        for (int g = 0x6000; g <= 0x601E; g += 2) {
            int base = g << 16;
            Dicom.Element e = ds.get(base | 0x3000);
            if ((e == null || e.length <= 0) && ds.getInt(base | 0x0010, 0) > 0 && ds.getInt(base | 0x0100, 1) > 1 && ds.getInt(base | 0x0102, -1) >= 0) return true;
        }
        return false;
    }

    /** Overlay planes' descriptions, for the image info. */
    static boolean has(Dicom.DataSet ds) {
        for (int g = 0x6000; g <= 0x601E; g += 2) if (ds.getInt((g << 16) | 0x0010, 0) > 0) return true;
        return false;
    }
}
