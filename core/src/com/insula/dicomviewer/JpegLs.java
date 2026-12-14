/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * JPEG-LS decoder (ITU-T T.87 / ISO 14495-1, the LOCO-I algorithm): lossless and near-lossless, 2 to 16 bits, one or
 * more components, with components in separate scans (ILV 0), line-interleaved (ILV 1), or sample-interleaved (ILV 2).
 * Written from the standard; no third-party code. Used for DICOM transfer syntaxes 1.2.840.10008.1.2.4.80 and .81.
 */
final class JpegLs {
    final byte[] d;
    int width, height, bits, ncomp;
    int maxval = -1, t1, t2, t3, reset = 64;
    int[][] out;

    JpegLs(byte[] data) { d = data; }

    static final int[] J = {0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 9, 10, 11, 12, 13, 14, 15};

    // ---------------- markers ----------------
    int pos;
    int[] compIds;

    int u8() { if (pos >= d.length) throw new IllegalStateException("The JPEG-LS data ends too early."); return d[pos++] & 255; }
    int u16() { return (u8() << 8) | u8(); }

    int[][] decode() throws Exception {
        pos = 0;
        if (u8() != 0xFF || u8() != 0xD8) throw new Exception("Not a JPEG-LS stream (no start marker).");
        boolean frame = false;
        int scansDone = 0;
        while (pos < d.length) {
            int m = nextMarker();
            if (m < 0 || m == 0xD9) break;
            if (m >= 0xD0 && m <= 0xD7) continue;
            int len = u16(), start = pos;
            switch (m) {
                case 0xF7: {   // SOF55: JPEG-LS frame
                    bits = u8(); height = u16(); width = u16(); ncomp = u8();
                    if (bits < 2 || bits > 16) throw new Exception("JPEG-LS with " + bits + " bits per sample isn't supported.");
                    if (width <= 0 || height <= 0 || ncomp <= 0 || (long) width * height > 400_000_000L) throw new Exception("Invalid JPEG-LS image size.");
                    compIds = new int[ncomp];
                    for (int i = 0; i < ncomp; i++) { compIds[i] = u8(); int hv = u8(); u8(); if (hv != 0x11) throw new Exception("Subsampled JPEG-LS isn't supported."); }
                    out = new int[ncomp][width * height];
                    frame = true;
                    break;
                }
                case 0xF8: {   // LSE: preset coding parameters
                    int id = u8();
                    if (id == 1) { maxval = u16(); t1 = u16(); t2 = u16(); t3 = u16(); reset = u16(); }
                    else throw new Exception("JPEG-LS mapping tables (LSE " + id + ") aren't supported.");
                    break;
                }
                case 0xDA: {   // SOS
                    if (!frame) throw new Exception("JPEG-LS scan before the frame header.");
                    int ns = u8();
                    int[] comps = new int[ns];
                    for (int i = 0; i < ns; i++) {
                        int id = u8(); u8();
                        int k = -1;
                        for (int c = 0; c < ncomp; c++) if (compIds[c] == id) k = c;
                        if (k < 0) throw new Exception("JPEG-LS scan names an unknown component.");
                        comps[i] = k;
                    }
                    int near = u8(), ilv = u8(), pt = u8();
                    if ((pt & 15) != 0) throw new Exception("JPEG-LS point transform isn't supported.");
                    pos = start + len - 2;   // to the end of the header (len counts itself)
                    scan(comps, near, ilv);
                    scansDone++;
                    continue;
                }
                default: break;
            }
            pos = start + len - 2;
        }
        if (scansDone == 0) throw new Exception("No JPEG-LS image data found.");
        return out;
    }

    /** The next marker code after pos (skipping stuffed bytes), or -1. */
    int nextMarker() {
        while (pos + 1 < d.length) {
            if ((d[pos] & 255) == 0xFF) {
                int m = d[pos + 1] & 255;
                if (m >= 0x80 && m != 0xFF) { pos += 2; return m; }
            }
            pos++;
        }
        return -1;
    }

    // ---------------- bits ----------------
    int bitBuf, bitCnt;
    boolean lastFF;

    int bit() {
        if (bitCnt == 0) {
            if (pos >= d.length) { bitBuf = 0; bitCnt = 8; lastFF = false; }
            else {
                int b = d[pos] & 255;
                if (lastFF && b >= 0x80) { bitBuf = 0; bitCnt = 8; lastFF = false; }   // a marker: the data has ended
                else { pos++; bitBuf = b; bitCnt = lastFF ? 7 : 8; lastFF = b == 0xFF; }
            }
        }
        bitCnt--;
        return (bitBuf >> bitCnt) & 1;
    }

    int bits(int n) { int v = 0; for (int i = 0; i < n; i++) v = (v << 1) | bit(); return v; }

    int highBits() {
        int n = 0;
        while (bit() == 0) { if (++n > 65536) throw new IllegalStateException("Corrupt JPEG-LS data."); }
        return n;
    }

    // ---------------- scan ----------------
    int near, range, qbpp, limit, mv;
    int[] A, B, C, N;          // 365 regular contexts
    int[] rA = new int[2], rN = new int[2], rNn = new int[2];
    int[] runIndex;

    void scan(int[] comps, int nearV, int ilv) throws Exception {
        bitCnt = 0; lastFF = false;
        near = nearV;
        mv = maxval > 0 ? maxval : (1 << bits) - 1;
        if (maxval <= 0 || t1 == 0) defaults();
        range = (mv + 2 * near) / (2 * near + 1) + 1;
        qbpp = log2ceil(range);
        int bpp = Math.max(2, log2ceil(mv + 1));
        limit = 2 * (bpp + Math.max(8, bpp));
        int a0 = Math.max(2, (range + 32) >> 6);
        A = new int[365]; B = new int[365]; C = new int[365]; N = new int[365];
        java.util.Arrays.fill(A, a0); java.util.Arrays.fill(N, 1);
        rA[0] = rA[1] = a0; rN[0] = rN[1] = 1; rNn[0] = rNn[1] = 0;
        int nc = comps.length;
        runIndex = new int[nc];
        if (ilv == 0 || nc == 1) {
            for (int c : comps) {
                int[] prev = new int[width + 2], cur = new int[width + 2];
                int[] o = out[c];
                runIndex[0] = 0;
                for (int y = 0; y < height; y++) {
                    cur[0] = prev[1];
                    prev[width + 1] = prev[width];
                    line(prev, cur, 0);
                    System.arraycopy(cur, 1, o, y * width, width);
                    int[] t = prev; prev = cur; cur = t;
                }
                if (c != comps[comps.length - 1]) throw new Exception("JPEG-LS: several components in a non-interleaved scan.");
            }
        } else if (ilv == 1) {
            int[][] prev = new int[nc][width + 2], cur = new int[nc][width + 2];
            for (int y = 0; y < height; y++) {
                for (int i = 0; i < nc; i++) {
                    cur[i][0] = prev[i][1];
                    prev[i][width + 1] = prev[i][width];
                    line(prev[i], cur[i], i);
                    System.arraycopy(cur[i], 1, out[comps[i]], y * width, width);
                }
                int[][] t = prev; prev = cur; cur = t;
            }
        } else if (ilv == 2) {
            int[][] prev = new int[nc][width + 2], cur = new int[nc][width + 2];
            for (int y = 0; y < height; y++) {
                for (int i = 0; i < nc; i++) { cur[i][0] = prev[i][1]; prev[i][width + 1] = prev[i][width]; }
                lineSampleInterleaved(prev, cur, nc);
                for (int i = 0; i < nc; i++) System.arraycopy(cur[i], 1, out[comps[i]], y * width, width);
                int[][] t = prev; prev = cur; cur = t;
            }
        } else throw new Exception("Unknown JPEG-LS interleave mode " + ilv + ".");
    }

    void defaults() {
        int f;
        if (mv >= 128) {
            f = (Math.min(mv, 4095) + 128) >> 8;
            t1 = clampT(f * (3 - 2) + 2 + 3 * near, near + 1);
            t2 = clampT(f * (7 - 3) + 3 + 5 * near, t1);
            t3 = clampT(f * (21 - 4) + 4 + 7 * near, t2);
        } else {
            f = 256 / (mv + 1);
            t1 = clampT(Math.max(2, 3 / f + 3 * near), near + 1);
            t2 = clampT(Math.max(3, 7 / f + 5 * near), t1);
            t3 = clampT(Math.max(4, 21 / f + 7 * near), t2);
        }
    }

    int clampT(int i, int j) { return i > mv || i < j ? j : i; }

    static int log2ceil(int v) { int k = 0; while ((1 << k) < v) k++; return k; }

    int quant(int di) {
        if (di <= -t3) return -4;
        if (di <= -t2) return -3;
        if (di <= -t1) return -2;
        if (di < -near) return -1;
        if (di <= near) return 0;
        if (di < t1) return 1;
        if (di < t2) return 2;
        if (di < t3) return 3;
        return 4;
    }

    /** One line of one component; prev and cur have one extra sample at each end (index 0 and width + 1). */
    void line(int[] prev, int[] cur, int ri) {
        int x = 1;
        while (x <= width) {
            int ra = cur[x - 1], rb = prev[x], rc = prev[x - 1], rd = prev[x + 1];
            int q1 = quant(rd - rb), q2 = quant(rb - rc), q3 = quant(rc - ra);
            if (q1 == 0 && q2 == 0 && q3 == 0) { x = run(prev, cur, x, ri); continue; }
            cur[x] = regular(q1, q2, q3, ra, rb, rc);
            x++;
        }
    }

    int regular(int q1, int q2, int q3, int ra, int rb, int rc) {
        int qs = (q1 * 9 + q2) * 9 + q3, sign = 1;
        if (qs < 0) { sign = -1; qs = -qs; }
        int px;
        if (rc >= Math.max(ra, rb)) px = Math.min(ra, rb);
        else if (rc <= Math.min(ra, rb)) px = Math.max(ra, rb);
        else px = ra + rb - rc;
        px += sign * C[qs];
        if (px < 0) px = 0; else if (px > mv) px = mv;
        int k = 0;
        while ((N[qs] << k) < A[qs]) k++;
        int m = golomb(k, limit);
        int e = (m & 1) != 0 ? -((m + 1) >> 1) : m >> 1;
        if (near == 0 && k == 0 && 2 * B[qs] <= -N[qs]) e = -e - 1;
        update(qs, e);
        return recon(px, sign * e);
    }

    void update(int q, int e) {
        int a = A[q] + Math.abs(e), b = B[q] + e * (2 * near + 1), n = N[q];
        if (n == reset) { a >>= 1; b >>= 1; n >>= 1; }
        n++;
        A[q] = a; N[q] = n;
        if (b + n <= 0) { b += n; if (b <= -n) b = -n + 1; if (C[q] > -128) C[q]--; }
        else if (b > 0) { b -= n; if (b > 0) b = 0; if (C[q] < 127) C[q]++; }
        B[q] = b;
    }

    int recon(int px, int e) {
        int rx = px + e * (2 * near + 1);
        if (rx < -near) rx += range * (2 * near + 1);
        else if (rx > mv + near) rx -= range * (2 * near + 1);
        return rx < 0 ? 0 : rx > mv ? mv : rx;
    }

    int golomb(int k, int lim) {
        int hb = highBits();
        if (hb >= lim - (qbpp + 1)) return bits(qbpp) + 1;
        if (k == 0) return hb;
        return (hb << k) + bits(k);
    }

    /** Run mode from x: returns the next x to code. */
    int run(int[] prev, int[] cur, int x, int ri) {
        int ra = cur[x - 1], left = width - x + 1, n = 0;
        while (bit() == 1) {
            int cnt = Math.min(1 << J[runIndex[ri]], left - n);
            n += cnt;
            if (cnt == (1 << J[runIndex[ri]]) && runIndex[ri] < 31) runIndex[ri]++;
            if (n == left) break;
        }
        if (n != left && J[runIndex[ri]] > 0) n += bits(J[runIndex[ri]]);
        if (n > left) n = left;
        for (int i = 0; i < n; i++) cur[x + i] = ra;
        x += n;
        if (x > width) return x;
        // run interruption sample
        int rb = prev[x];
        int rt = Math.abs(ra - rb) <= near ? 1 : 0;
        int temp = rt == 0 ? rA[rt] : rA[rt] + (rN[rt] >> 1);
        int k = 0;
        while ((rN[rt] << k) < temp) k++;
        int em = golomb(k, limit - J[runIndex[ri]] - 1);
        int t = em + rt;
        int map = t & 1, abs = (t + map) / 2;
        int e = ((k != 0 || 2 * rNn[rt] >= rN[rt]) == (map == 1)) ? -abs : abs;
        if (e < 0) rNn[rt]++;
        rA[rt] += (em + 1 - rt) >> 1;
        if (rN[rt] == reset) { rA[rt] >>= 1; rN[rt] >>= 1; rNn[rt] >>= 1; }
        rN[rt]++;
        cur[x] = rt == 1 ? recon(ra, e) : recon(rb, ra > rb ? -e : e);
        if (runIndex[ri] > 0) runIndex[ri]--;
        return x + 1;
    }

    /** Sample-interleaved line: each pixel codes all components; run mode only when every component is flat. */
    void lineSampleInterleaved(int[][] prev, int[][] cur, int nc) {
        int x = 1;
        int[] q1 = new int[nc], q2 = new int[nc], q3 = new int[nc];
        while (x <= width) {
            boolean flat = true;
            for (int i = 0; i < nc; i++) {
                q1[i] = quant(prev[i][x + 1] - prev[i][x]); q2[i] = quant(prev[i][x] - prev[i][x - 1]); q3[i] = quant(prev[i][x - 1] - cur[i][x - 1]);
                if (q1[i] != 0 || q2[i] != 0 || q3[i] != 0) flat = false;
            }
            if (flat) { x = runTriplet(prev, cur, x, nc); continue; }
            for (int i = 0; i < nc; i++) cur[i][x] = regular(q1[i], q2[i], q3[i], cur[i][x - 1], prev[i][x], prev[i][x - 1]);
            x++;
        }
    }

    int runTriplet(int[][] prev, int[][] cur, int x, int nc) {
        int left = width - x + 1, n = 0;
        while (bit() == 1) {
            int cnt = Math.min(1 << J[runIndex[0]], left - n);
            n += cnt;
            if (cnt == (1 << J[runIndex[0]]) && runIndex[0] < 31) runIndex[0]++;
            if (n == left) break;
        }
        if (n != left && J[runIndex[0]] > 0) n += bits(J[runIndex[0]]);
        if (n > left) n = left;
        for (int i = 0; i < nc; i++) { int ra = cur[i][x - 1]; for (int j = 0; j < n; j++) cur[i][x + j] = ra; }
        x += n;
        if (x > width) return x;
        // interruption: each component predicted from Rb, always with the first run-interruption context
        for (int i = 0; i < nc; i++) {
            int ra = cur[i][x - 1], rb = prev[i][x];
            int rt = 0;
            int temp = rt == 0 ? rA[rt] : rA[rt] + (rN[rt] >> 1);
            int k = 0;
            while ((rN[rt] << k) < temp) k++;
            int em = golomb(k, limit - J[runIndex[0]] - 1);
            int t = em + rt, map = t & 1, abs = (t + map) / 2;
            int e = ((k != 0 || 2 * rNn[rt] >= rN[rt]) == (map == 1)) ? -abs : abs;
            if (e < 0) rNn[rt]++;
            rA[rt] += (em + 1 - rt) >> 1;
            if (rN[rt] == reset) { rA[rt] >>= 1; rN[rt] >>= 1; rNn[rt] >>= 1; }
            rN[rt]++;
            cur[i][x] = recon(rb, ra > rb ? -e : e);
        }
        if (runIndex[0] > 0) runIndex[0]--;
        return x + 1;
    }
}
