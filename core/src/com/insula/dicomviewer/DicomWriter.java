/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Writes Explicit VR Little Endian Part 10 files. Enough for derived grayscale images such as saved MPR series. */
final class DicomWriter {
    static final Charset LATIN1 = Charset.forName("ISO-8859-1");
    final TreeMap<Long, byte[]> els = new TreeMap<>();

    static String newUid() {
        UUID u = UUID.randomUUID();
        BigInteger hi = BigInteger.valueOf(u.getMostSignificantBits()).and(new BigInteger("FFFFFFFFFFFFFFFF", 16));
        BigInteger lo = BigInteger.valueOf(u.getLeastSignificantBits()).and(new BigInteger("FFFFFFFFFFFFFFFF", 16));
        return "2.25." + hi.shiftLeft(64).or(lo).toString();
    }

    static boolean longVR(String vr) { return vr.equals("OB") || vr.equals("OW") || vr.equals("SQ") || vr.equals("UT") || vr.equals("UN"); }

    static byte[] element(int tag, String vr, byte[] val) {
        ByteArrayOutputStream b = new ByteArrayOutputStream(val.length + 12);
        int g = tag >>> 16, e = tag & 0xFFFF;
        b.write(g & 255); b.write(g >> 8); b.write(e & 255); b.write(e >> 8);
        b.write(vr.charAt(0)); b.write(vr.charAt(1));
        if (longVR(vr)) { b.write(0); b.write(0); w32(b, val.length); }
        else { b.write(val.length & 255); b.write((val.length >> 8) & 255); }
        b.write(val, 0, val.length);
        return b.toByteArray();
    }

    static void w32(ByteArrayOutputStream b, int v) { b.write(v & 255); b.write((v >> 8) & 255); b.write((v >> 16) & 255); b.write((v >>> 24) & 255); }

    void str(int tag, String vr, String s) {
        if (s == null) s = "";
        // Text is written as UTF-8 and toBytes says so, so a name in any script survives (Latin-1 turned Hindi,
        // Gujarati, Arabic or Chinese names into question marks).
        byte[] v = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (v.length % 2 == 1) { byte[] p = new byte[v.length + 1]; System.arraycopy(v, 0, p, 0, v.length); p[v.length] = (byte) (vr.equals("UI") ? 0 : ' '); v = p; }
        els.put(tag & 0xFFFFFFFFL, element(tag, vr, v));
    }

    void us(int tag, int v) { els.put(tag & 0xFFFFFFFFL, element(tag, "US", new byte[]{(byte) v, (byte) (v >> 8)})); }

    void ds(int tag, double... vals) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < vals.length; i++) {
            if (i > 0) sb.append('\\');
            sb.append(decimal(vals[i]));
        }
        str(tag, "DS", sb.toString());
    }

    /** A Decimal String: as many digits as fit in the 16 characters the standard allows, small numbers included. */
    static String decimal(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v) || Math.abs(v) < 1e-14) return "0";
        for (int digits = 12; digits >= 4; digits--) {
            java.math.BigDecimal b = new java.math.BigDecimal(v).round(new java.math.MathContext(digits)).stripTrailingZeros();
            String t = b.toPlainString();
            if (t.length() > 16) t = b.toString().replace("E+", "E");
            if (t.length() <= 16) return t;
        }
        return String.format(java.util.Locale.ROOT, "%.3e", v);
    }

    /**
     * The pixels of an image made from a volume, with what their numbers mean: rescale, units, and the window wc, ww.
     * PET with a known SUV is stored in SUV, so the saved images still show it.
     */
    void values(RawImage im, Volume vol, double wc, double ww) {
        double k = im.suv > 0 ? im.suv : 1;
        us(0x00280002, 1);
        str(0x00280004, "CS", im.mono1 ? "MONOCHROME1" : "MONOCHROME2");
        us(0x00280010, im.h);
        us(0x00280011, im.w);
        us(0x00280100, 16); us(0x00280101, 16); us(0x00280102, 15); us(0x00280103, 1);
        ds(0x00281050, wc * k);
        ds(0x00281051, ww * k);
        ds(0x00281052, im.intercept * k);
        ds(0x00281053, im.slope * k);
        if (vol.ct) str(0x00281054, "LO", "HU");
        else str(0x00281054, "LO", "US");   // unspecified
        if (im.suv > 0) { str(0x00541001, "CS", "GML"); str(0x00541006, "CS", "BW"); }
        else if (im.units.equals("Bq/ml")) str(0x00541001, "CS", "BQML");
        else if (im.units.equals("counts")) str(0x00541001, "CS", "CNTS");
        short[] px = new short[im.pix.length];
        for (int q = 0; q < px.length; q++) px[q] = (short) Math.max(-32768, Math.min(32767, im.pix[q]));
        pixels16(px);
    }

    /** Any element with raw bytes (padded to even length), for example private OB data. */
    void bytes(int tag, String vr, byte[] v) {
        byte[] b = v.length % 2 == 0 ? v : java.util.Arrays.copyOf(v, v.length + 1);
        els.put(tag & 0xFFFFFFFFL, element(tag, vr, b));
    }

    /** 8-bit RGB pixels (interleaved), from ARGB ints, with the matching image pixel attributes. */
    void pixelsRGB(int[] argb, int w, int h) {
        byte[] b = new byte[argb.length * 3];
        for (int i = 0; i < argb.length; i++) { int p = argb[i]; b[3 * i] = (byte) (p >> 16); b[3 * i + 1] = (byte) (p >> 8); b[3 * i + 2] = (byte) p; }
        us(0x00280002, 3);
        str(0x00280004, "CS", "RGB");
        us(0x00280006, 0);
        us(0x00280010, h);
        us(0x00280011, w);
        us(0x00280100, 8); us(0x00280101, 8); us(0x00280102, 7); us(0x00280103, 0);
        els.put(Dicom.PIXEL_DATA & 0xFFFFFFFFL, element(Dicom.PIXEL_DATA, "OB", b.length % 2 == 0 ? b : java.util.Arrays.copyOf(b, b.length + 1)));
    }

    void pixels16(short[] px) {
        byte[] b = new byte[px.length * 2];
        for (int i = 0; i < px.length; i++) { b[2 * i] = (byte) px[i]; b[2 * i + 1] = (byte) (px[i] >> 8); }
        els.put(Dicom.PIXEL_DATA & 0xFFFFFFFFL, element(Dicom.PIXEL_DATA, "OW", b));
    }

    byte[] toBytes(String sopClass, String sopUid) {
        str(0x00080005, "CS", "ISO_IR 192");
        ByteArrayOutputStream meta = new ByteArrayOutputStream();
        writeTo(meta, element(0x00020001, "OB", new byte[]{0, 1}));
        writeTo(meta, strEl(0x00020002, "UI", sopClass));
        writeTo(meta, strEl(0x00020003, "UI", sopUid));
        writeTo(meta, strEl(0x00020010, "UI", Dicom.TS_EXPLICIT_LE));
        writeTo(meta, strEl(0x00020012, "UI", "2.25.182406418203495711231137284109815413937"));
        writeTo(meta, strEl(0x00020013, "SH", "INSULA_1_5"));
        byte[] m = meta.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[128], 0, 128);
        out.write('D'); out.write('I'); out.write('C'); out.write('M');
        ByteArrayOutputStream gl = new ByteArrayOutputStream();
        w32(gl, m.length);
        writeTo(out, element(0x00020000, "UL", gl.toByteArray()));
        writeTo(out, m);
        for (Map.Entry<Long, byte[]> e : els.entrySet()) writeTo(out, e.getValue());
        return out.toByteArray();
    }

    static byte[] strEl(int tag, String vr, String s) {
        byte[] v = s.getBytes(LATIN1);
        if (v.length % 2 == 1) { byte[] p = new byte[v.length + 1]; System.arraycopy(v, 0, p, 0, v.length); p[v.length] = (byte) (vr.equals("UI") ? 0 : ' '); v = p; }
        return element(tag, vr, v);
    }

    static void writeTo(ByteArrayOutputStream o, byte[] b) { o.write(b, 0, b.length); }
}
