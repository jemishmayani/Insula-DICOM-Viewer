// Insula DICOM Viewer
// Copyright (C) 2026 Jemish Mayani
// SPDX-License-Identifier: GPL-3.0-or-later
package com.insula.dicomviewer;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/** Made-up DICOM files with known contents, for the tests on a computer (MeaningTest) and on a virtual phone (DeviceCheck). No lambdas: it also runs on Android 7. */
class Phantoms {
    static final String EXPL = "1.2.840.10008.1.2.1", IMPL = "1.2.840.10008.1.2", RLE = "1.2.840.10008.1.2.5";
    static final String CT = "1.2.840.10008.5.1.4.1.1.2", MR = "1.2.840.10008.5.1.4.1.1.4", PT = "1.2.840.10008.5.1.4.1.1.128", SC = "1.2.840.10008.5.1.4.1.1.7";

    // ---------------- made-up files ----------------
    /** A data set under construction; elements may be added in any order. */
    static final class D {
        final TreeMap<Long, Object[]> m = new TreeMap<>();
        boolean implicit;
        D put(int tag, String vr, byte[] v) {
            if (v.length % 2 == 1) { v = java.util.Arrays.copyOf(v, v.length + 1); v[v.length - 1] = (byte) (vr.equals("UI") || vr.equals("OB") ? 0 : ' '); }
            m.put(tag & 0xFFFFFFFFL, new Object[]{vr, v});
            return this;
        }
        D s(int tag, String vr, String v) { return put(tag, vr, v.getBytes(StandardCharsets.UTF_8)); }
        D us(int tag, int... v) { ByteBuffer b = le(2 * v.length); for (int x : v) b.putShort((short) x); return put(tag, "US", b.array()); }
        D ss(int tag, int... v) { us(tag, v); m.get(tag & 0xFFFFFFFFL)[0] = "SS"; return this; }
        D ul(int tag, int v) { return put(tag, "UL", le(4).putInt(v).array()); }
        D fd(int tag, double v) { return put(tag, "FD", le(8).putDouble(v).array()); }
        D seq(int tag, D... items) { return put(tag, "SQ", items(implicit, items)); }
        D words(int[] px) { ByteBuffer b = le(2 * px.length); for (int x : px) b.putShort((short) x); return put(0x7FE00010, "OW", b.array()); }
        /** Compressed pixel data: an empty offset table, then one fragment per entry. */
        D fragments(byte[]... fr) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            item(o, new byte[0]);
            for (byte[] x : fr) item(o, x.length % 2 == 0 ? x : java.util.Arrays.copyOf(x, x.length + 1));
            byte[] end = le(8).putShort((short) 0xFFFE).putShort((short) 0xE0DD).putInt(0).array();
            o.write(end, 0, 8);
            m.put(0x7FE00010L, new Object[]{"OB", o.toByteArray(), true});
            return this;
        }
        byte[] body() {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            for (Map.Entry<Long, Object[]> e : m.entrySet()) {
                String vr = (String) e.getValue()[0];
                byte[] v = (byte[]) e.getValue()[1];
                int len = e.getValue().length > 2 ? -1 : v.length;
                ByteBuffer h = le(12);
                h.putShort((short) (e.getKey() >> 16)).putShort((short) (long) e.getKey());
                if (implicit) h.putInt(len);
                else {
                    h.put((byte) vr.charAt(0)).put((byte) vr.charAt(1));
                    if (vr.equals("OB") || vr.equals("OW") || vr.equals("SQ") || vr.equals("UN") || vr.equals("UT")) h.putShort((short) 0).putInt(len); else h.putShort((short) len);
                }
                o.write(h.array(), 0, h.position());
                o.write(v, 0, v.length);
            }
            return o.toByteArray();
        }
        byte[] file(String ts) {
            implicit = ts.equals(IMPL);
            D meta = new D();
            meta.s(0x00020002, "UI", str(0x00080016)).s(0x00020003, "UI", str(0x00080018)).s(0x00020010, "UI", ts);
            byte[] mb = meta.body(), gl = new D().ul(0x00020000, mb.length).body(), b = body();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(new byte[128], 0, 128);
            o.write('D'); o.write('I'); o.write('C'); o.write('M');
            o.write(gl, 0, gl.length); o.write(mb, 0, mb.length); o.write(b, 0, b.length);
            return o.toByteArray();
        }
        String str(int tag) { Object[] v = m.get(tag & 0xFFFFFFFFL); return v == null ? "1.2.3" : new String((byte[]) v[1], StandardCharsets.UTF_8).trim().replace("\0", ""); }
    }
    static ByteBuffer le(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }
    static void item(ByteArrayOutputStream o, byte[] v) {
        o.write(le(8).putShort((short) 0xFFFE).putShort((short) 0xE000).putInt(v.length).array(), 0, 8);
        o.write(v, 0, v.length);
    }
    static byte[] items(boolean implicit, D... items) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (D i : items) { i.implicit = implicit; item(o, i.body()); }
        return o.toByteArray();
    }

    static int seriesCount;
    /** The common part of a w × h image, 16 bits unless changed. */
    static D image(String modality, String cls, int series, int inst, int w, int h) {
        String su = "1.77." + series;
        return new D().s(0x00080016, "UI", cls).s(0x00080018, "UI", su + ".1." + inst).s(0x00080020, "DA", "20240101").s(0x00080060, "CS", modality)
                .s(0x00100010, "PN", "PHANTOM^MADE UP").s(0x00100020, "LO", "PH" + series).s(0x0020000D, "UI", su).s(0x0020000E, "UI", su + ".1")
                .s(0x00200011, "IS", "1").s(0x00200013, "IS", String.valueOf(inst)).us(0x00280002, 1).s(0x00280004, "CS", "MONOCHROME2")
                .us(0x00280010, h).us(0x00280011, w).us(0x00280100, 16).us(0x00280101, 16).us(0x00280102, 15).us(0x00280103, 0);
    }
    static D placed(D d, double x, double y, double z, double[] o, double sp, String frame) {
        return d.s(0x00200032, "DS", x + "\\" + y + "\\" + z).s(0x00200037, "DS", o[0] + "\\" + o[1] + "\\" + o[2] + "\\" + o[3] + "\\" + o[4] + "\\" + o[5])
                .s(0x00280030, "DS", sp + "\\" + sp).s(0x00200052, "UI", frame);
    }
    static final double[] AX = {1, 0, 0, 0, 1, 0};
    static int[] flat(int n, int v) { int[] p = new int[n]; java.util.Arrays.fill(p, v); return p; }

    static D region(int x0, int y0, int x1, int y1, int fmt, int ux, int uy, double dx, double dy) {
        return new D().us(0x00186012, fmt).us(0x00186014, 1).ul(0x00186018, x0).ul(0x0018601A, y0).ul(0x0018601C, x1).ul(0x0018601E, y1)
                .us(0x00186024, ux).us(0x00186026, uy).fd(0x0018602C, dx).fd(0x0018602E, dy);
    }
    static D petHeader(D d, String units) {
        return d.s(0x00541001, "CS", units).s(0x00101030, "DS", "70").s(0x00080021, "DA", "20240101").s(0x00080031, "TM", "103000").s(0x00541102, "CS", "START")
                .s(0x00280051, "CS", "NORM\\DTIM\\ATTN\\SCAT\\DECY")
                .seq(0x00540016, new D().s(0x00181072, "TM", "093000").s(0x00181074, "DS", "370000000").s(0x00181075, "DS", "6586.2"));
    }
}
