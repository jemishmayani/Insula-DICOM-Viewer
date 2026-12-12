/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * JPEG sequential DCT decoder with Huffman coding: Baseline (process 1, 8-bit) and Extended (processes 2 and 4,
 * 8- or 12-bit), as used by DICOM transfer syntaxes 1.2.840.10008.1.2.4.50 and .51. Neither Android's nor Java's
 * built-in decoder reads 12-bit JPEG, which angiography (XA) and some CT/MR archives use.
 * Supports 1 to 4 components, any sampling factors, restart intervals, and the Adobe colour transform flag.
 */
final class JpegDct {
    int width, height, precision, ncomp;
    /** True when a 3-component image is YCbCr and must be converted to RGB (the default for JFIF and DICOM YBR). */
    boolean ycc = true;

    final byte[] d;
    int pos;
    final int[][] qt = new int[4][64];
    final Huff[] dcT = new Huff[4], acT = new Huff[4];
    Comp[] comps;
    int restart, hmax = 1, vmax = 1, mcux, mcuy;
    boolean adobe, jfif;
    /** From the DICOM header: Photometric Interpretation RGB, used only when the stream has no colour-space marker. */
    boolean headerSaysRgb;
    int adobeTransform = -1;

    static final int[] ZZ = {0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5, 12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21,
            28, 35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51, 58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63};
    static final double[][] COS = new double[8][8];
    static {
        for (int x = 0; x < 8; x++) for (int u = 0; u < 8; u++) COS[x][u] = (u == 0 ? Math.sqrt(0.5) : 1) * Math.cos((2 * x + 1) * u * Math.PI / 16) / 2;
    }

    static final class Huff {
        final int[] maxcode = new int[18], valptr = new int[17], mincode = new int[17];
        int[] vals;
        // Fast lookup for codes up to 9 bits: (length << 8) | value, or 0.
        final int[] fast = new int[512];
    }

    static final class Comp {
        int id, h, v, tq, td, ta, bw, bh, pred;
        float[] plane;
        int pw, ph;
    }

    JpegDct(byte[] data) { d = data; }

    /** The sample precision of a JPEG stream (8 or 12), or 0 if no frame header is found. */
    static int precisionOf(byte[] b) {
        int p = 2;
        while (p + 4 < b.length) {
            if ((b[p] & 255) != 0xFF) { p++; continue; }
            int m = b[p + 1] & 255;
            if (m == 0xFF || m == 0x01 || (m >= 0xD0 && m <= 0xD8)) { p += m == 0xFF ? 1 : 2; continue; }
            if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) return p + 4 < b.length ? b[p + 4] & 255 : 0;
            if (m == 0xDA) return 0;
            int len = ((b[p + 2] & 255) << 8) | (b[p + 3] & 255);
            p += 2 + len;
        }
        return 0;
    }

    int u16() { int v = ((d[pos] & 255) << 8) | (d[pos + 1] & 255); pos += 2; return v; }

    /** Decodes to one plane per component, each width x height, with values 0 .. 2^precision - 1. */
    int[][] decode() throws Exception {
        if (d.length < 4 || (d[0] & 255) != 0xFF || (d[1] & 255) != 0xD8) throw new Exception("Not a JPEG stream.");
        pos = 2;
        boolean frame = false;
        while (pos + 4 <= d.length) {
            if ((d[pos] & 255) != 0xFF) { pos++; continue; }
            int m = d[pos + 1] & 255;
            pos += 2;
            if (m == 0xFF) { pos--; continue; }
            if (m == 0xD8 || m == 0x01 || (m >= 0xD0 && m <= 0xD7)) continue;
            if (m == 0xD9) break;
            int len = u16(), end = pos + len - 2;
            switch (m) {
                case 0xC0: case 0xC1: frameHeader(); frame = true; break;
                case 0xC2: case 0xC3: case 0xC5: case 0xC6: case 0xC7: case 0xC9: case 0xCA: case 0xCB: case 0xCD: case 0xCE: case 0xCF:
                    throw new Exception("This JPEG uses a coding process that isn't supported (SOF" + (m - 0xC0) + ").");
                case 0xC4: huffTables(end); break;
                case 0xDB: quantTables(end); break;
                case 0xDD: restart = u16(); break;
                case 0xE0:
                    if (len >= 7 && d[pos] == 'J' && d[pos + 1] == 'F' && d[pos + 2] == 'I' && d[pos + 3] == 'F') jfif = true;
                    break;
                case 0xEE:
                    // A truncated Adobe segment has no transform flag, so it's ignored.
                    if (len - 2 >= 12 && d[pos] == 'A' && d[pos + 1] == 'd' && d[pos + 2] == 'o' && d[pos + 3] == 'b' && d[pos + 4] == 'e') {
                        adobe = true;
                        adobeTransform = d[pos + 11] & 255;
                    }
                    break;
                case 0xDA:
                    if (!frame) throw new Exception("JPEG scan before frame header.");
                    scan();
                    continue;
                default: break;
            }
            pos = end;
        }
        if (!frame) throw new Exception("No JPEG frame header.");
        if (ncomp == 3) {
            boolean idsRgb = comps[0].id == 'R' && comps[1].id == 'G' && comps[2].id == 'B';
            // The stream's own markers decide first (Adobe transform flag, component IDs 'R','G','B', JFIF);
            // with none of them, the DICOM Photometric Interpretation does.
            if (adobe) ycc = adobeTransform != 0;
            else if (idsRgb) ycc = false;
            else if (jfif) ycc = true;
            else ycc = !headerSaysRgb;
        }
        return output();
    }

    void frameHeader() throws Exception {
        precision = d[pos++] & 255;
        height = u16();
        width = u16();
        ncomp = d[pos++] & 255;
        if (precision != 8 && precision != 12) throw new Exception("Unsupported JPEG precision " + precision + ".");
        if (width <= 0 || height <= 0 || ncomp < 1 || ncomp > 4) throw new Exception("Invalid JPEG frame header.");
        comps = new Comp[ncomp];
        for (int i = 0; i < ncomp; i++) {
            Comp c = new Comp();
            c.id = d[pos++] & 255;
            int hv = d[pos++] & 255;
            c.h = Math.max(1, hv >> 4); c.v = Math.max(1, hv & 15);
            c.tq = d[pos++] & 3;
            comps[i] = c;
            hmax = Math.max(hmax, c.h); vmax = Math.max(vmax, c.v);
        }
        mcux = (width + 8 * hmax - 1) / (8 * hmax);
        mcuy = (height + 8 * vmax - 1) / (8 * vmax);
        for (Comp c : comps) {
            c.bw = mcux * c.h; c.bh = mcuy * c.v;
            c.pw = c.bw * 8; c.ph = c.bh * 8;
            c.plane = new float[c.pw * c.ph];
        }
    }

    void quantTables(int end) {
        while (pos < end) {
            int pq = (d[pos] & 255) >> 4, tq = d[pos] & 3;
            pos++;
            for (int k = 0; k < 64; k++) { qt[tq][ZZ[k]] = pq == 0 ? d[pos] & 255 : ((d[pos] & 255) << 8) | (d[pos + 1] & 255); pos += pq == 0 ? 1 : 2; }
        }
    }

    void huffTables(int end) {
        while (pos < end) {
            int tc = (d[pos] & 255) >> 4, th = d[pos] & 3;
            pos++;
            int[] counts = new int[17];
            int total = 0;
            for (int i = 1; i <= 16; i++) { counts[i] = d[pos++] & 255; total += counts[i]; }
            Huff h = new Huff();
            h.vals = new int[total];
            for (int i = 0; i < total; i++) h.vals[i] = d[pos++] & 255;
            int code = 0, k = 0;
            for (int l = 1; l <= 16; l++) {
                h.valptr[l] = k;
                h.mincode[l] = code;
                for (int i = 0; i < counts[l]; i++) {
                    if (l <= 9) {
                        int shift = 9 - l, base = code << shift;
                        for (int f = 0; f < (1 << shift); f++) h.fast[base + f] = (l << 8) | h.vals[k];
                    }
                    code++; k++;
                }
                h.maxcode[l] = counts[l] == 0 ? -1 : code - 1;
                code <<= 1;
            }
            h.maxcode[17] = Integer.MAX_VALUE;
            if (tc == 0) dcT[th] = h; else acT[th] = h;
        }
    }

    // ---- bit reader ----
    int bitBuf, bitCnt;
    boolean marker;

    int fill() {
        while (bitCnt <= 24) {
            int b = 0;
            if (!marker && pos < d.length) {
                b = d[pos] & 255;
                if (b == 0xFF) {
                    int n = pos + 1 < d.length ? d[pos + 1] & 255 : 0;
                    if (n == 0) pos += 2;
                    else { marker = true; b = 0; }
                } else pos++;
            }
            bitBuf |= b << (24 - bitCnt);
            bitCnt += 8;
        }
        return bitBuf;
    }

    int bits(int n) {
        if (n == 0) return 0;
        fill();
        int v = bitBuf >>> (32 - n);
        bitBuf <<= n;
        bitCnt -= n;
        return v;
    }

    int decodeHuff(Huff h) throws Exception {
        if (h == null) throw new Exception("Missing JPEG Huffman table.");
        fill();
        int f = h.fast[bitBuf >>> 23];
        if (f != 0) { int l = f >> 8; bitBuf <<= l; bitCnt -= l; return f & 255; }
        int code = 0;
        for (int l = 1; l <= 16; l++) {
            code = (code << 1) | bits(1);
            if (code <= h.maxcode[l]) return h.vals[h.valptr[l] + code - h.mincode[l]];
        }
        throw new Exception("Corrupt JPEG data (bad Huffman code).");
    }

    static int extend(int v, int t) { return t == 0 ? 0 : v < (1 << (t - 1)) ? v - (1 << t) + 1 : v; }

    void resetBits() {
        bitBuf = 0; bitCnt = 0;
        if (marker) {
            // Skip the RSTn marker.
            while (pos + 1 < d.length && !((d[pos] & 255) == 0xFF && (d[pos + 1] & 255) >= 0xD0 && (d[pos + 1] & 255) <= 0xD7)) pos++;
            pos += 2;
            marker = false;
        }
    }

    void scan() throws Exception {
        int ns = d[pos++] & 255; // the segment length was read by decode()
        Comp[] sc = new Comp[ns];
        for (int i = 0; i < ns; i++) {
            int id = d[pos++] & 255, t = d[pos++] & 255;
            for (Comp c : comps) if (c.id == id) sc[i] = c;
            if (sc[i] == null) throw new Exception("JPEG scan names an unknown component.");
            sc[i].td = t >> 4; sc[i].ta = t & 15;
        }
        pos += 3; // Ss, Se, Ah/Al: fixed for sequential DCT
        for (Comp c : comps) c.pred = 0;
        bitBuf = 0; bitCnt = 0; marker = false;
        int[] blk = new int[64];
        float[] out = new float[64];
        int count = 0;
        if (ns == 1) {
            Comp c = sc[0];
            int bx = (c.h * width + 8 * hmax - 1) / (8 * hmax), by = (c.v * height + 8 * vmax - 1) / (8 * vmax);
            for (int y = 0; y < by; y++) for (int x = 0; x < bx; x++) {
                if (restart > 0 && count > 0 && count % restart == 0) { resetBits(); c.pred = 0; }
                block(c, blk, out, x, y);
                count++;
            }
        } else {
            for (int my = 0; my < mcuy; my++) for (int mx = 0; mx < mcux; mx++) {
                if (restart > 0 && count > 0 && count % restart == 0) { resetBits(); for (Comp c : sc) c.pred = 0; }
                for (Comp c : sc) for (int v = 0; v < c.v; v++) for (int h = 0; h < c.h; h++) block(c, blk, out, mx * c.h + h, my * c.v + v);
                count++;
            }
        }
        // Resume after the entropy-coded data at the next marker.
        while (pos + 1 < d.length && !((d[pos] & 255) == 0xFF && (d[pos + 1] & 255) != 0 && ((d[pos + 1] & 255) < 0xD0 || (d[pos + 1] & 255) > 0xD7))) pos++;
    }

    void block(Comp c, int[] blk, float[] out, int bx, int by) throws Exception {
        java.util.Arrays.fill(blk, 0);
        int t = decodeHuff(dcT[c.td]);
        c.pred += extend(bits(t), t);
        int[] q = qt[c.tq];
        blk[0] = c.pred * q[0];
        Huff ac = acT[c.ta];
        for (int k = 1; k < 64; ) {
            int rs = decodeHuff(ac), r = rs >> 4, s = rs & 15;
            if (s == 0) { if (r == 15) { k += 16; continue; } break; }
            k += r;
            if (k > 63) break;
            blk[ZZ[k]] = extend(bits(s), s) * q[ZZ[k]];
            k++;
        }
        idct(blk, out);
        if (bx >= c.bw || by >= c.bh) return;
        int off = (by * 8) * c.pw + bx * 8;
        for (int y = 0; y < 8; y++) System.arraycopy(out, y * 8, c.plane, off + y * c.pw, 8);
    }

    /** Separable floating-point inverse DCT (more accurate than libjpeg's integer version). */
    static void idct(int[] in, float[] out) {
        double[] tmp = new double[64];
        for (int u = 0; u < 8; u++) {
            boolean zero = true;
            for (int v = 1; v < 8; v++) if (in[v * 8 + u] != 0) { zero = false; break; }
            for (int y = 0; y < 8; y++) {
                double s = 0;
                if (zero) s = in[u] * COS[y][0];
                else for (int v = 0; v < 8; v++) s += in[v * 8 + u] * COS[y][v];
                tmp[y * 8 + u] = s;
            }
        }
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
            double s = 0;
            for (int u = 0; u < 8; u++) s += tmp[y * 8 + u] * COS[x][u];
            out[y * 8 + x] = (float) s;
        }
    }

    int[][] output() {
        int n = width * height, shift = 1 << (precision - 1), max = (1 << precision) - 1;
        int[][] res = new int[ncomp][n];
        for (int ci = 0; ci < ncomp; ci++) {
            Comp c = comps[ci];
            int[] o = res[ci];
            float sx = c.h / (float) hmax, sy = c.v / (float) vmax;
            boolean full = c.h == hmax && c.v == vmax;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    float v;
                    if (full) v = c.plane[y * c.pw + x];
                    else {
                        // Upsample chroma by centred bilinear interpolation.
                        float fx = Math.max(0, (x + 0.5f) * sx - 0.5f), fy = Math.max(0, (y + 0.5f) * sy - 0.5f);
                        int x0 = (int) fx, y0 = (int) fy, x1 = Math.min(x0 + 1, c.pw - 1), y1 = Math.min(y0 + 1, c.ph - 1);
                        float ax = fx - x0, ay = fy - y0;
                        v = (c.plane[y0 * c.pw + x0] * (1 - ax) + c.plane[y0 * c.pw + x1] * ax) * (1 - ay)
                                + (c.plane[y1 * c.pw + x0] * (1 - ax) + c.plane[y1 * c.pw + x1] * ax) * ay;
                    }
                    int iv = Math.round(v) + shift;
                    o[y * width + x] = iv < 0 ? 0 : iv > max ? max : iv;
                }
            }
            c.plane = null;
        }
        return res;
    }

    /** Packs a decoded 3-component image as ARGB, converting YCbCr to RGB when needed (8-bit output). */
    int[] argb(int[][] p) {
        int n = width * height, sh = precision - 8;
        float half = 1 << (precision - 1);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            int r, g, b;
            if (ycc) {
                float y = p[0][i], cb = p[1][i] - half, cr = p[2][i] - half;
                r = Math.round(y + 1.402f * cr); g = Math.round(y - 0.344136f * cb - 0.714136f * cr); b = Math.round(y + 1.772f * cb);
            } else { r = p[0][i]; g = p[1][i]; b = p[2][i]; }
            r = clamp(r >> sh); g = clamp(g >> sh); b = clamp(b >> sh);
            out[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        return out;
    }

    static int clamp(int v) { return v < 0 ? 0 : v > 255 ? 255 : v; }
}
