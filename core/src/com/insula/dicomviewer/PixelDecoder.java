/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;


import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

public final class PixelDecoder {

    static final long MAX_PIXELS = 150_000_000L;

    public static RawImage decode(Dicom.DataSet ds, int frame) throws Exception {
        int rows = ds.getInt(0x00280010, 0), cols = ds.getInt(0x00280011, 0);
        if (rows <= 0 || cols <= 0) throw new Exception("This object has no image (rows/columns missing).");
        // A damaged or hostile header can claim any size; refuse before allocating (the largest real images,
        // whole-slide tiles and digital mammograms aside, are well under 100 megapixels)
        if ((long) rows * cols > MAX_PIXELS) throw new Exception("This image claims " + rows + " × " + cols + " pixels, too large to open.");
        int spp = ds.getInt(0x00280002, 1), ba = ds.getInt(0x00280100, 16), bs = ds.getInt(0x00280101, ba);
        int pr = ds.getInt(0x00280103, 0), planar = ds.getInt(0x00280006, 0);
        String photo = ds.getString(0x00280004);
        if (photo == null || photo.isEmpty()) photo = spp == 3 ? "RGB" : "MONOCHROME2";
        photo = photo.toUpperCase();
        int nFrames = Math.max(1, ds.getInt(0x00280008, 1));
        if (frame >= nFrames) frame = nFrames - 1;
        Dicom.Element pe = ds.get(Dicom.PIXEL_DATA);
        if (pe == null) throw new Exception("No pixel data. Open Tags to see this object's contents.");
        RawImage r = new RawImage();
        r.w = cols; r.h = rows;
        r.mono1 = photo.equals("MONOCHROME1");
        int n = rows * cols;
        int[][] comps;
        boolean fromJpegRgb = false;

        if (pe.fragments != null) {
            String ts = ds.transferSyntax;
            boolean video = ts.startsWith("1.2.840.10008.1.2.4.10");   // one stream for all frames
            byte[] comp = video ? null : frameBytes(ds, pe, frame, nFrames);
            if (ts.equals(Dicom.TS_RLE)) {
                comps = Rle.decode(comp, n, spp, ba);
            } else if (ts.equals("1.2.840.10008.1.2.4.57") || ts.equals("1.2.840.10008.1.2.4.70")) {
                JpegLossless j = new JpegLossless(comp);
                comps = j.decode();
                r.w = j.width; r.h = j.height; n = r.w * r.h;
                if (j.ncomp != spp) spp = j.ncomp;
            } else if (ts.startsWith("1.2.840.10008.1.2.4.9") || ts.startsWith("1.2.840.10008.1.2.4.20")) {
                // JPEG 2000 and HTJ2K (High-Throughput JPEG 2000, 4.201/.202/.203) share the codestream decoder
                J2k j = new J2k();
                try { comps = j.decode(comp); }
                catch (Throwable e) { throw new Exception("Couldn't decode this " + (ts.startsWith("1.2.840.10008.1.2.4.20") ? "HTJ2K" : "JPEG 2000") + " image: " + e.getMessage()); }
                r.w = j.width; r.h = j.height; n = r.w * r.h;
                spp = j.ncomp;
                if (spp >= 3 && j.bits > 8) for (int[] cc : comps) for (int i = 0; i < cc.length; i++) cc[i] = clamp8(cc[i] >> (j.bits - 8));
            } else if (ts.equals("1.2.840.10008.1.2.4.80") || ts.equals("1.2.840.10008.1.2.4.81")) {
                JpegLs j = new JpegLs(comp);
                try { comps = j.decode(); }
                catch (Exception e) { throw e; }
                catch (Throwable e) { throw new Exception("Couldn't decode this JPEG-LS image: " + e.getMessage()); }
                r.w = j.width; r.h = j.height; n = r.w * r.h;
                spp = j.ncomp;
                if (spp >= 3 && j.bits > 8) for (int[] cc : comps) for (int i = 0; i < cc.length; i++) cc[i] = clamp8(cc[i] >> (j.bits - 8));
            } else if (video) {
                int[] f = videoFrame(ds, pe, ts, cols, rows, frame, nFrames);
                r.rgb = true; r.pix = f; r.w = cols; r.h = rows;
                r.computeRange();
                return r;
            } else if (ts.startsWith("1.2.840.10008.1.2.4.8")) {
                throw new Exception("Compression not supported yet: " + Dicom.tsName(ts));
            } else if (JpegDct.precisionOf(comp) == 12 || ts.equals("1.2.840.10008.1.2.4.51")) {
                // JPEG Extended (12-bit, common in angiography): the platforms' decoders only read 8-bit.
                JpegDct j = new JpegDct(comp);
                j.headerSaysRgb = photo.equals("RGB");
                int[][] p = j.decode();
                r.w = j.width; r.h = j.height; n = r.w * r.h;
                if (j.ncomp >= 3) { r.rgb = true; r.pix = j.argb(p); fromJpegRgb = true; comps = null; }
                else { comps = new int[][]{p[0]}; spp = 1; bs = j.precision; ba = j.precision > 8 ? 16 : 8; }
                pr = 0;
            } else {
                int[] wh = new int[2];
                int[] px = null;
                try { px = Platform.get().decodeJpeg(comp, wh); } catch (Throwable ignored) { }
                if (px == null) {
                    // Fall back to Insula's own decoder (for streams the platform rejects).
                    JpegDct j = new JpegDct(comp);
                    j.headerSaysRgb = photo.equals("RGB");
                    int[][] p = j.decode();
                    wh[0] = j.width; wh[1] = j.height;
                    if (j.ncomp >= 3) px = j.argb(p);
                    else { px = p[0]; for (int i = 0; i < px.length; i++) px[i] = (px[i] & 255) << 16; }
                }
                r.w = wh[0]; r.h = wh[1]; n = r.w * r.h;
                if (spp == 1 && !photo.startsWith("PALETTE")) {
                    for (int i = 0; i < n; i++) px[i] = (px[i] >> 16) & 255;
                    comps = new int[][]{px};
                } else if (spp == 1) {
                    for (int i = 0; i < n; i++) px[i] = (px[i] >> 16) & 255;
                    comps = new int[][]{px};
                } else {
                    r.rgb = true; r.pix = px; fromJpegRgb = true; comps = null;
                }
                bs = Math.min(bs, 8); pr = 0;
            }
        } else {
            comps = decodeNative(ds, pe, frame, n, spp, ba, planar, photo);
            if (ba > 1) {
                long need = (long) n * spp * Math.max(1, ba / 8);
                long have = (long) pe.length - (long) frame * need;
                if (have < need) r.truncated = true;   // the end of the image is missing and shows as zero
            }
        }

        if (fromJpegRgb) { r.computeRange(); return r; }

        if (spp == 1) {
            int[] v = comps[0];
            if (pe.fragments != null && ba == 16 && bs > 0 && bs < 16) {
                // Bits beyond the stored ones may hold an old-style overlay, and the value may not start at bit 0
                String ts = ds.transferSyntax;
                boolean whole = ts.equals(Dicom.TS_RLE) || ts.equals("1.2.840.10008.1.2.4.57") || ts.equals("1.2.840.10008.1.2.4.70") || ts.equals("1.2.840.10008.1.2.4.80");
                int hb = ds.getInt(0x00280102, bs - 1), sh = hb >= bs && hb < ba ? hb - bs + 1 : 0;
                if (whole) {
                    if (Overlays.embedded(ds)) { try { r.overlay = Overlays.mask(ds, frame, r.w, r.h, v); } catch (Exception ignored) { } }
                    for (int i = 0; i < v.length; i++) v[i] = (v[i] >>> sh) & ((1 << bs) - 1);
                }
            }
            if (pe.fragments == null && ba == 16 && bs < 16 && Overlays.embedded(ds)) { try { r.overlay = Overlays.mask(ds, frame, cols, rows, words(ds, pe, frame, n)); } catch (Exception ignored) { } }
            if (pe.fragments != null && pr == 1 && bs > 0 && bs < 32) {
                int sign = 1 << (bs - 1), full = 1 << bs;
                for (int i = 0; i < v.length; i++) if ((v[i] & sign) != 0) v[i] = (v[i] & (full - 1)) - full;
            }
            if (photo.startsWith("PALETTE")) {
                int[] rl = paletteLut(ds, 0x00281101, 0x00281201), gl = paletteLut(ds, 0x00281102, 0x00281202), bl = paletteLut(ds, 0x00281103, 0x00281203);
                if (rl != null && gl != null && bl != null) {
                    int first = palFirst(ds);
                    int[] out = new int[v.length];
                    for (int i = 0; i < v.length; i++) {
                        int idx = v[i] - first;
                        int ri = clampIdx(idx, rl.length), gi = clampIdx(idx, gl.length), bi = clampIdx(idx, bl.length);
                        out[i] = 0xFF000000 | (rl[ri] << 16) | (gl[gi] << 8) | bl[bi];
                    }
                    r.rgb = true; r.pix = out; r.computeRange();
                    return r;
                }
            }
            r.pix = v;
        } else {
            int[] out = new int[n];
            int shift = (pe.fragments != null && ds.transferSyntax.equals(Dicom.TS_RLE)) ? Math.max(0, ba - 8) : 0;
            if (shift > 0) for (int[] cc : comps) for (int i = 0; i < cc.length; i++) cc[i] = (cc[i] >>> shift) & 255;
            int[] c0 = comps[0], c1 = comps[1], c2 = comps[2];
            String cts = ds.transferSyntax;
            // The JPEG 2000 decoder undoes its own colour transform; lossless JPEG and JPEG-LS leave colours as stored
            boolean ybr = photo.startsWith("YBR") && (pe.fragments == null || cts.equals(Dicom.TS_RLE) || (photo.startsWith("YBR_FULL")
                    && (cts.equals("1.2.840.10008.1.2.4.57") || cts.equals("1.2.840.10008.1.2.4.70") || cts.equals("1.2.840.10008.1.2.4.80") || cts.equals("1.2.840.10008.1.2.4.81"))));
            for (int i = 0; i < n; i++) {
                int a = c0[i], b = c1[i], c = c2[i];
                if (ybr) {
                    double y = a, cb = b - 128, cr = c - 128;
                    a = clamp8((int) Math.round(y + 1.402 * cr));
                    b = clamp8((int) Math.round(y - 0.344136 * cb - 0.714136 * cr));
                    c = clamp8((int) Math.round(y + 1.772 * cb));
                }
                out[i] = 0xFF000000 | (clamp8(a) << 16) | (clamp8(b) << 8) | clamp8(c);
            }
            r.rgb = true; r.pix = out;
        }
        r.computeRange();
        return r;
    }

    static int clamp8(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
    static int clampIdx(int i, int n) { return i < 0 ? 0 : (i >= n ? n - 1 : i); }

    /** One frame's 16-bit words as they are in the file, before Bits Stored and High Bit are applied. */
    static int[] words(Dicom.DataSet ds, Dicom.Element pe, int frame, int n) {
        int[] v = new int[n];
        long s = pe.offset + (long) frame * n * 2, lim = (long) pe.offset + pe.length;
        for (int i = 0; i < n && s + 2L * i + 1 < lim; i++) v[i] = ds.u16((int) (s + 2L * i));
        return v;
    }

    static int[][] decodeNative(Dicom.DataSet ds, Dicom.Element pe, int frame, int n, int spp, int ba, int planar, String photo) throws Exception {
        byte[] b = ds.buf;
        int bs = ds.getInt(0x00280101, ba), pr = ds.getInt(0x00280103, 0);
        if (photo.equals("YBR_FULL_422") && spp == 3 && ba == 8) {
            long fb = (long) n * 2;
            int start = (int) (pe.offset + frame * fb);
            if (start + fb > (long) pe.offset + pe.length) throw new Exception("Pixel data is truncated.");
            int[][] c = new int[3][n];
            for (int i = 0; i + 1 < n; i += 2) {
                int o = start + i * 2;
                c[0][i] = b[o] & 255; c[0][i + 1] = b[o + 1] & 255;
                c[1][i] = c[1][i + 1] = b[o + 2] & 255;
                c[2][i] = c[2][i + 1] = b[o + 3] & 255;
            }
            return c;
        }
        if (ba == 1) {
            long bitStart = (long) frame * n;
            int[] v = new int[n];
            for (int i = 0; i < n; i++) {
                long bit = bitStart + i;
                int o = (int) (pe.offset + bit / 8);
                if (o >= b.length) break;
                v[i] = (b[o] >> (int) (bit % 8)) & 1;
            }
            return new int[][]{v};
        }
        if (ba == 12 && spp == 1) {   // retired: two 12-bit values packed into three bytes
            long bit0 = (long) frame * n * 12;
            int[] v = new int[n];
            for (int i = 0; i < n; i++) {
                long nib = (bit0 + 12L * i) / 4, o = pe.offset + nib / 2;
                if (o + 1 >= (long) pe.offset + pe.length) break;
                int a = b[(int) o] & 255, c = b[(int) o + 1] & 255;
                int x = (nib & 1) == 0 ? a | ((c & 15) << 8) : (a >> 4) | (c << 4);
                v[i] = pr == 1 && (x & 0x800) != 0 ? x - 4096 : x;
            }
            return new int[][]{v};
        }
        if (ba != 8 && ba != 16 && ba != 32) throw new Exception("Pixels of " + ba + " bits aren't supported.");
        int bp = Math.max(1, ba / 8);
        long frameBytes = (long) n * spp * bp;
        long start = pe.offset + frame * frameBytes;
        if (start + frameBytes > (long) pe.offset + pe.length) {
            if (frame == 0 && pe.length >= (long) n * spp * bp * 0.5) { /* tolerate slight truncation */ } else throw new Exception("Pixel data is truncated.");
        }
        int s = (int) start, lim = pe.offset + pe.length;
        int sw = (ds.bigEndian && bp == 1 && "OW".equals(pe.vr)) ? 1 : 0; // 8-bit samples in a byte-swapped OW value
        if (spp == 1) {
            int[] v = new int[n];
            if (bp == 1) {
                for (int i = 0; i < n && s + i < lim; i++) { int o = pe.offset + ((s - pe.offset + i) ^ sw); if (o >= lim) continue; v[i] = pr == 1 ? b[o] : (b[o] & 255); }
            } else if (bp == 2) {
                for (int i = 0; i < n && s + 2 * i + 1 < lim; i++) v[i] = ds.u16(s + 2 * i);
                if (bs < 16 && bs > 0) {
                    int mask = (1 << bs) - 1, sign = 1 << (bs - 1), hb = ds.getInt(0x00280102, bs - 1), sh = hb >= bs && hb < 16 ? hb - bs + 1 : 0;
                    for (int i = 0; i < n; i++) { int x = (v[i] >>> sh) & mask; if (pr == 1 && (x & sign) != 0) x -= (1 << bs); v[i] = x; }
                } else if (pr == 1) {
                    for (int i = 0; i < n; i++) v[i] = (short) v[i];
                }
            } else {
                for (int i = 0; i < n && s + 4 * i + 3 < lim; i++) v[i] = ds.s32(s + 4 * i);
            }
            return new int[][]{v};
        }
        int[][] c = new int[3][n];
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < 3; k++) {
                int o = planar == 0 ? s + (i * spp + k) * bp : s + (k * n + i) * bp;
                if (sw == 1) o = pe.offset + ((o - pe.offset) ^ 1);
                if (o + bp > lim) continue;
                c[k][i] = bp == 1 ? (b[o] & 255) : (ds.u16(o) >> 8);
            }
        }
        return c;
    }

    static int palFirst(Dicom.DataSet ds) {
        int[] d = ds.getIntArray(0x00281101);
        return d != null && d.length >= 2 ? d[1] : 0;
    }

    static int[] paletteLut(Dicom.DataSet ds, int descTag, int dataTag) {
        int[] d = ds.getIntArray(descTag);
        Dicom.Element e = ds.get(dataTag);
        if (e == null) e = ds.get(dataTag + 0x20);   // Segmented Palette Color LUT Data (0028,122x)
        if (d == null || d.length < 3 || e == null) return null;
        int entries = d[0] == 0 ? 65536 : d[0];
        int bits = d[2];
        int[] lut = new int[entries];
        if (e == ds.get(dataTag + 0x20)) return segmented(ds, e, lut, bits);
        boolean packed8 = e.length == entries;
        for (int i = 0; i < entries; i++) {
            int v;
            if (packed8) v = ds.buf[e.offset + i] & 255;
            else { int o = e.offset + 2 * i; if (o + 1 >= e.offset + e.length) break; v = ds.u16(o); if (bits > 8) v >>= 8; else v &= 255; }
            lut[i] = v;
        }
        return lut;
    }

    /** A palette stored as segments (PS3.3 C.7.9.2): runs of single values, straight lines, and repeats of earlier segments. */
    static int[] segmented(Dicom.DataSet ds, Dicom.Element e, int[] lut, int bits) {
        int words = e.length / 2, at = 0, last = 0;
        int[] w = new int[words];
        for (int i = 0; i < words; i++) w[i] = ds.u16(e.offset + 2 * i);
        int p = 0;
        int end = words, back = -1, left = 0;
        while (at < lut.length) {
            if (back >= 0 && left == 0) { p = back; back = -1; }
            if (p + 1 >= end) break;
            int op = w[p], len = w[p + 1];
            if (op == 0) {
                for (int i = 0; i < len && p + 2 + i < words && at < lut.length; i++) lut[at++] = last = w[p + 2 + i];
                p += 2 + len;
            } else if (op == 1) {
                if (p + 2 >= words) break;
                int to = w[p + 2], from = last;
                for (int i = 1; i <= len && at < lut.length; i++) lut[at++] = (int) Math.round(from + (to - from) * (double) i / len);
                last = to;
                p += 3;
            } else if (op == 2 && back < 0) {
                if (p + 3 >= words) break;
                int off = (w[p + 2] | (w[p + 3] << 16)) / 2;
                back = p + 4; left = len + 1; p = off;
                if (off < 0 || off >= words) break;
            } else break;
            if (left > 0) left--;
        }
        for (int i = 0; i < lut.length; i++) lut[i] = bits > 8 ? lut[i] >> 8 : lut[i] & 255;
        return lut;
    }

    /** Decoded videos, by SOP Instance UID (the last two), so each frame doesn't decode the whole video again. */
    static final java.util.LinkedHashMap<String, int[][]> VIDEOS = new java.util.LinkedHashMap<String, int[][]>(4, 0.75f, true) {
        protected boolean removeEldestEntry(java.util.Map.Entry<String, int[][]> e) { return size() > 2; }
    };

    static int[] videoFrame(Dicom.DataSet ds, Dicom.Element pe, String ts, int w, int h, int frame, int nFrames) throws Exception {
        String key = ds.str(0x00080018) + "|" + ds.buf.length;
        int[][] frames;
        synchronized (VIDEOS) { frames = VIDEOS.get(key); }
        if (frames == null) {
            String fmt = ts.equals("1.2.840.10008.1.2.4.100") || ts.equals("1.2.840.10008.1.2.4.101") ? "mpeg2video"
                    : ts.equals("1.2.840.10008.1.2.4.107") || ts.equals("1.2.840.10008.1.2.4.108") ? "hevc" : "h264";
            if (fmt.equals("mpeg2video")) fmt = "mpegvideo";   // the demuxer's name
            byte[] stream = concat(ds.buf, pe.fragments.subList(1, pe.fragments.size()));
            frames = Platform.get().decodeVideo(stream, fmt, w, h, Math.max(1, nFrames));
            if (frames == null) {
                String help = Platform.get().videoHelp();
                throw new Exception("This is a video (" + Dicom.tsName(ts) + "). " + (help != null ? help : "Insula on a phone can't play MPEG or H.264 DICOM video yet; open it on a computer, or export it from the sending system as images."));
            }
            if (frames.length == 0) throw new Exception("The video couldn't be decoded (no frames).");
            synchronized (VIDEOS) { VIDEOS.put(key, frames); }
        }
        return frames[Math.min(frames.length - 1, Math.max(0, frame))].clone();
    }

    static byte[] frameBytes(Dicom.DataSet ds, Dicom.Element pe, int frame, int nFrames) throws Exception {
        List<int[]> fr = pe.fragments;
        if (fr.size() < 2) throw new Exception("Compressed pixel data is empty.");
        byte[] b = ds.buf;
        List<int[]> data = fr.subList(1, fr.size());
        if (nFrames <= 1) return concat(b, data);
        if (data.size() == nFrames) return copy(b, data.get(frame));
        Dicom.Element ext = ds.get(0x7FE00001);
        if (ext != null && ext.length >= 8 * nFrames) {   // Extended Offset Table: 64-bit offsets, one per frame, each frame in one fragment
            long want = (ds.s32(ext.offset + 8 * frame) & 0xFFFFFFFFL) | ((long) ds.s32(ext.offset + 8 * frame + 4) << 32);
            for (int[] f : data) if (f[0] - data.get(0)[0] == want) return copy(b, f);
        }
        int[] bot = fr.get(0);
        if (bot[1] >= 4 * nFrames) {
            int base = data.get(0)[0] - 8;
            long startOff = ds.s32(bot[0] + 4 * frame) & 0xFFFFFFFFL;
            long endOff = frame + 1 < nFrames ? (ds.s32(bot[0] + 4 * (frame + 1)) & 0xFFFFFFFFL) : Long.MAX_VALUE;
            List<int[]> sel = new ArrayList<>();
            for (int[] f : data) { long rel = f[0] - 8 - base; if (rel >= startOff && rel < endOff) sel.add(f); }
            if (!sel.isEmpty()) return concat(b, sel);
        }
        // Fall back: split where a JPEG image, a JPEG 2000 codestream or a JP2 file starts.
        List<List<int[]>> frames = new ArrayList<>();
        for (int[] f : data) {
            boolean soi = f[1] >= 2 && (b[f[0]] & 255) == 0xFF && ((b[f[0] + 1] & 255) == 0xD8 || (b[f[0] + 1] & 255) == 0x4F);
            if (!soi && f[1] >= 12) soi = b[f[0]] == 0 && b[f[0] + 3] == 12 && b[f[0] + 4] == 'j' && b[f[0] + 5] == 'P';
            if (soi || frames.isEmpty()) frames.add(new ArrayList<int[]>());
            frames.get(frames.size() - 1).add(f);
        }
        if (frame < frames.size()) return concat(b, frames.get(frame));
        throw new Exception("Could not locate frame " + (frame + 1) + ".");
    }

    static byte[] copy(byte[] b, int[] f) { byte[] o = new byte[f[1]]; System.arraycopy(b, f[0], o, 0, f[1]); return o; }
    static byte[] concat(byte[] b, List<int[]> l) {
        if (l.size() == 1) return copy(b, l.get(0));
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        for (int[] f : l) bo.write(b, f[0], f[1]);
        return bo.toByteArray();
    }

    /** DICOM RLE Lossless (PackBits segments). */
    static final class Rle {
        static int le32(byte[] d, int o) { return (d[o] & 255) | ((d[o + 1] & 255) << 8) | ((d[o + 2] & 255) << 16) | ((d[o + 3] & 255) << 24); }
        static int[][] decode(byte[] d, int n, int spp, int ba) throws Exception {
            int bpp = Math.max(1, ba / 8);
            int segs = le32(d, 0);
            if (segs < spp * bpp || segs > 15) throw new Exception("Invalid RLE header.");
            int[][] out = new int[spp][n];
            for (int s = 0; s < spp; s++) {
                for (int bi = 0; bi < bpp; bi++) {
                    int seg = s * bpp + bi;
                    int off = le32(d, 4 + 4 * seg);
                    int end = seg + 1 < segs ? le32(d, 4 + 4 * (seg + 1)) : d.length;
                    byte[] plane = packbits(d, off, Math.min(end, d.length), n);
                    int shift = 8 * (bpp - 1 - bi);
                    int[] o = out[s];
                    for (int i = 0; i < n; i++) o[i] |= (plane[i] & 255) << shift;
                }
            }
            return out;
        }
        static byte[] packbits(byte[] d, int p, int end, int n) {
            byte[] out = new byte[n];
            int o = 0;
            while (p < end && o < n) {
                int c = d[p++];
                if (c >= 0) { int cnt = c + 1; for (int i = 0; i < cnt && p < end && o < n; i++) out[o++] = d[p++]; }
                else if (c != -128) { int cnt = 1 - c; byte v = p < end ? d[p++] : 0; for (int i = 0; i < cnt && o < n; i++) out[o++] = v; }
            }
            return out;
        }
    }

    /** JPEG Lossless (process 14, predictors 1-7) decoder, as used on most CT/MR CDs. */
    static final class JpegLossless {
        final byte[] d;
        int pos, width, height, precision, ncomp, restart, predictor, pt;
        int[] compId = new int[4], compTable = new int[4];
        final int[][] maxcode = new int[4][], valptr = new int[4][], mincode = new int[4][], vals = new int[4][];
        int bitBuf, bitCnt;
        boolean marker;

        JpegLossless(byte[] d) { this.d = d; }
        int u16(int o) { return ((d[o] & 255) << 8) | (d[o + 1] & 255); }

        int[][] decode() throws Exception {
            if (d.length < 4 || (d[0] & 255) != 0xFF || (d[1] & 255) != 0xD8) throw new Exception("Not a JPEG stream.");
            pos = 2;
            while (pos + 4 <= d.length) {
                if ((d[pos] & 255) != 0xFF) { pos++; continue; }
                int m = d[pos + 1] & 255;
                pos += 2;
                if (m == 0xD8 || m == 0x01 || (m >= 0xD0 && m <= 0xD7) || m == 0xFF) { if (m == 0xFF) pos--; continue; }
                int len = u16(pos);
                int seg = pos + 2, next = pos + len;
                switch (m) {
                    case 0xC3: case 0xC7: case 0xCB: case 0xCF:
                        precision = d[seg] & 255; height = u16(seg + 1); width = u16(seg + 3); ncomp = d[seg + 5] & 255;
                        if (ncomp < 1 || ncomp > 4) throw new Exception("Unsupported JPEG component count.");
                        for (int i = 0; i < ncomp; i++) compId[i] = d[seg + 6 + i * 3] & 255;
                        break;
                    case 0xC0: case 0xC1: case 0xC2:
                        throw new Exception("Lossy JPEG inside a lossless transfer syntax.");
                    case 0xC4: {
                        int p = seg;
                        while (p < next) {
                            int tc = (d[p] & 255) >> 4, th = d[p] & 15;
                            p++;
                            int[] bits = new int[17];
                            int total = 0;
                            for (int i = 1; i <= 16; i++) { bits[i] = d[p++] & 255; total += bits[i]; }
                            int[] v = new int[total];
                            for (int i = 0; i < total; i++) v[i] = d[p++] & 255;
                            if (tc == 0 && th < 4) build(th, bits, v);
                        }
                        break;
                    }
                    case 0xDD: restart = u16(seg); break;
                    case 0xDA: {
                        int ns = d[seg] & 255;
                        for (int i = 0; i < ns; i++) {
                            int id = d[seg + 1 + i * 2] & 255, t = (d[seg + 2 + i * 2] & 255) >> 4;
                            for (int k = 0; k < ncomp; k++) if (compId[k] == id) compTable[k] = t;
                        }
                        int p = seg + 1 + ns * 2;
                        predictor = d[p] & 255;
                        pt = d[p + 2] & 15;
                        pos = next;
                        return scan();
                    }
                    default: break;
                }
                pos = next;
            }
            throw new Exception("JPEG scan not found.");
        }

        void build(int t, int[] bits, int[] v) {
            int[] huffcode = new int[v.length];
            int code = 0, k = 0;
            for (int l = 1; l <= 16; l++) { for (int i = 0; i < bits[l]; i++) huffcode[k++] = code++; code <<= 1; }
            int[] mx = new int[18], vp = new int[17], mn = new int[17];
            int j = 0;
            for (int l = 1; l <= 16; l++) {
                if (bits[l] == 0) { mx[l] = -1; continue; }
                vp[l] = j; mn[l] = huffcode[j]; j += bits[l]; mx[l] = huffcode[j - 1];
            }
            mx[17] = Integer.MAX_VALUE;
            maxcode[t] = mx; valptr[t] = vp; mincode[t] = mn; vals[t] = v;
        }

        void fill() {
            int v;
            if (marker || pos >= d.length) v = 0;
            else {
                v = d[pos] & 255;
                if (v == 0xFF) {
                    int nx = pos + 1 < d.length ? d[pos + 1] & 255 : 0;
                    if (nx == 0) pos += 2; else { marker = true; v = 0; }
                } else pos++;
            }
            bitBuf = v; bitCnt = 8;
        }
        int bit() { if (bitCnt == 0) fill(); bitCnt--; return (bitBuf >> bitCnt) & 1; }
        int bits(int n) { int v = 0; for (int i = 0; i < n; i++) v = (v << 1) | bit(); return v; }

        int huff(int t) {
            int[] mx = maxcode[t];
            if (mx == null) return 0;
            int code = bit(), l = 1;
            while (l <= 16 && code > mx[l]) { code = (code << 1) | bit(); l++; }
            if (l > 16) return 0;
            return vals[t][valptr[t][l] + code - mincode[t][l]];
        }

        int diff(int t) {
            int s = huff(t);
            if (s == 0) return 0;
            if (s == 16) return 32768;
            int v = bits(s);
            if (v < (1 << (s - 1))) v -= (1 << s) - 1;
            return v;
        }

        void doRestart() {
            bitCnt = 0; marker = false;
            while (pos + 1 < d.length) {
                if ((d[pos] & 255) == 0xFF && ((d[pos + 1] & 255) & 0xF8) == 0xD0) { pos += 2; return; }
                pos++;
            }
        }

        int[][] scan() {
            int n = width * height;
            int[][] out = new int[ncomp][n];
            int mask = precision >= 32 ? -1 : (1 << precision) - 1;
            int dflt = 1 << (precision - pt - 1);
            int mcu = 0;
            boolean reset = true;
            int resetRow = 0;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    if (restart > 0 && mcu > 0 && mcu % restart == 0) { doRestart(); reset = true; }
                    boolean firstOfInterval = reset;
                    if (reset) { resetRow = y; reset = false; }
                    int idx = y * width + x;
                    for (int c = 0; c < ncomp; c++) {
                        int[] o = out[c];
                        int pred;
                        if (firstOfInterval) pred = dflt;
                        else if (y == resetRow) pred = o[idx - 1];
                        else if (x == 0) pred = o[idx - width];
                        else {
                            int ra = o[idx - 1], rb = o[idx - width], rc = o[idx - width - 1];
                            switch (predictor) {
                                case 1: pred = ra; break;
                                case 2: pred = rb; break;
                                case 3: pred = rc; break;
                                case 4: pred = ra + rb - rc; break;
                                case 5: pred = ra + ((rb - rc) >> 1); break;
                                case 6: pred = rb + ((ra - rc) >> 1); break;
                                case 7: pred = (ra + rb) >> 1; break;
                                default: pred = ra;
                            }
                        }
                        o[idx] = (pred + diff(compTable[c])) & mask;
                    }
                    mcu++;
                }
            }
            if (pt > 0) for (int[] o : out) for (int i = 0; i < n; i++) o[i] <<= pt;
            return out;
        }
    }
}
