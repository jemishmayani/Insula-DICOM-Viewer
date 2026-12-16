/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The grayscale display pipeline (DICOM PS3.3 C.11): Modality LUT, VOI LUT, VOI LUT Function (LINEAR, LINEAR_EXACT,
 * SIGMOID), several windows, Presentation LUT Shape, and per-frame settings in enhanced multi-frame files.
 * With -Dout=DIR and file arguments it also writes each file's modality values and default display (8-bit) for
 * tests/python/check_display_curves.py to compare with pydicom and the standard's formulas.
 */
public class DisplayCurvesTest {
    static int fails = 0;
    static void check(String n, boolean ok, String d) { System.out.println((ok ? "PASS " : "FAIL ") + n + "  " + d); if (!ok) fails++; }

    // ---- building small test files ----
    static byte[] el(int tag, String vr, byte[] v) {
        if (v.length % 2 == 1) v = java.util.Arrays.copyOf(v, v.length + 1);
        return DicomWriter.element(tag, vr, v);
    }
    static byte[] str(int tag, String vr, String s) { return DicomWriter.strEl(tag, vr, s); }
    static byte[] us(int tag, int... vals) {
        byte[] b = new byte[2 * vals.length];
        for (int i = 0; i < vals.length; i++) { b[2 * i] = (byte) vals[i]; b[2 * i + 1] = (byte) (vals[i] >> 8); }
        return DicomWriter.element(tag, "US", b);
    }
    static byte[] words(int[] v) {
        byte[] b = new byte[2 * v.length];
        for (int i = 0; i < v.length; i++) { b[2 * i] = (byte) v[i]; b[2 * i + 1] = (byte) (v[i] >> 8); }
        return b;
    }
    static byte[] cat(byte[]... parts) { ByteArrayOutputStream o = new ByteArrayOutputStream(); for (byte[] p : parts) o.write(p, 0, p.length); return o.toByteArray(); }
    static byte[] item(byte[]... els) {
        byte[] body = cat(els);
        ByteBuffer h = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        h.putShort((short) 0xFFFE); h.putShort((short) 0xE000); h.putInt(body.length);
        return cat(h.array(), body);
    }
    static byte[] seq(int tag, byte[]... items) { return DicomWriter.element(tag, "SQ", cat(items)); }
    static byte[] lutItem(int entries, int first, int bits, byte[] data, String vr, String expl) {
        return item(us(0x00283002, entries, first, bits), expl == null ? new byte[0] : str(0x00283003, "LO", expl), el(0x00283006, vr, data));
    }

    /** A w × 1 image with stored values px, plus the given top-level elements (in tag order). */
    static Dicom.DataSet file(int[] px, boolean signed, String photo, int frames, byte[]... extra) throws Exception {
        DicomWriter w = new DicomWriter();
        w.str(0x00080016, "UI", "1.2.840.10008.5.1.4.1.1.7");
        w.str(0x00080018, "UI", DicomWriter.newUid());
        w.us(0x00280002, 1);
        w.str(0x00280004, "CS", photo);
        if (frames > 1) w.str(0x00280008, "IS", String.valueOf(frames));
        w.us(0x00280010, 1); w.us(0x00280011, px.length / frames);
        w.us(0x00280100, 16); w.us(0x00280101, 16); w.us(0x00280102, 15); w.us(0x00280103, signed ? 1 : 0);
        short[] s = new short[px.length];
        for (int i = 0; i < px.length; i++) s[i] = (short) px[i];
        w.pixels16(s);
        for (byte[] e : extra) {
            int tag = ((e[1] & 255) << 24) | ((e[0] & 255) << 16) | ((e[3] & 255) << 8) | (e[2] & 255);
            w.els.put(tag & 0xFFFFFFFFL, e);
        }
        return Dicom.parse(w.toBytes("1.2.840.10008.5.1.4.1.1.7", DicomWriter.newUid()));
    }

    /** Decodes a frame the way Library.load does. */
    static RawImage load(Dicom.DataSet ds, int frame) throws Exception {
        RawImage r = PixelDecoder.decode(ds, frame);
        boolean enh = ds.has(0x52009230) || ds.has(0x52009229);
        Library.Geo g = Library.geoFrom(ds, frame, enh);
        r.slope = g.slope; r.intercept = g.intercept; r.wc = g.wc; r.ww = g.ww;
        r.computeRange();
        GrayLut.readDisplay(ds, frame, r);
        return r;
    }

    static int[] shown(RawImage r) {
        double[] d = r.defaultWindow();
        int[] out = new int[r.w * r.h];
        r.render(out, d[0], d[1], false, 1, r.voiLut(r.defaultVoiLut()));
        int[] g = new int[out.length];
        for (int i = 0; i < out.length; i++) g[i] = out[i] & 255;
        return g;
    }

    static int[] ramp(int from, int n) { int[] p = new int[n]; for (int i = 0; i < n; i++) p[i] = from + i; return p; }

    public static void main(String[] args) throws Exception {
        // 1. VOI LUT Function. Window 100 / 50 over values 0..255.
        int[] px = ramp(0, 256);
        RawImage ex = load(file(px, false, "MONOCHROME2", 1, str(0x00281050, "DS", "100"), str(0x00281051, "DS", "50"), str(0x00281056, "CS", "LINEAR_EXACT")), 0);
        int[] g = shown(ex);
        check("LINEAR_EXACT: c - w/2 and below is black, c + w/2 is white, centre is mid-gray",
                ex.voiFunction == GrayLut.LINEAR_EXACT && g[75] == 0 && g[76] > 0 && g[100] == 127 && g[125] == 255 && g[126] == 255, "75→" + g[75] + " 100→" + g[100] + " 125→" + g[125]);
        RawImage sg = load(file(px, false, "MONOCHROME2", 1, str(0x00281050, "DS", "100"), str(0x00281051, "DS", "50"), str(0x00281056, "CS", "SIGMOID")), 0);
        g = shown(sg);
        int want = (int) Math.round(255 / (1 + Math.exp(-4 * (150 - 100) / 50.0)));
        check("SIGMOID: y = 255 / (1 + exp(-4 (x - c) / w))", sg.voiFunction == GrayLut.SIGMOID && g[100] == 128 && g[150] == want && g[75] == 30 && g[125] == 225, "75→" + g[75] + " 125→" + g[125] + " 100→" + g[100] + " 150→" + g[150] + " (want " + want + ")");
        int[] mine = new int[256];
        sg.render(mine, 200, 20, false, 1, null);
        check("SIGMOID also shapes a window you set yourself", (mine[200] & 255) == 128, "200→" + (mine[200] & 255));
        RawImage lin = load(file(px, false, "MONOCHROME2", 1, str(0x00281050, "DS", "100"), str(0x00281051, "DS", "50")), 0);
        g = shown(lin);
        boolean same = true;
        double lo = 100 - 0.5 - 49 / 2.0, hi = 100 - 0.5 + 49 / 2.0;
        for (int v = 0; v < 256; v++) same &= g[v] == (RawImage.gray(v, 100, 50, lo, hi, false) & 255);
        check("LINEAR (no function given) is unchanged", lin.voiFunction == GrayLut.LINEAR && same, "");

        // 2. Modality LUT with a signed first value (-2048), as in pydicom's mlut_18.dcm
        int[] mdata = new int[4096];
        for (int i = 0; i < 4096; i++) mdata[i] = (i * 7) % 4096;
        RawImage ml = load(file(ramp(-2048, 4096), true, "MONOCHROME2", 1, str(0x00281052, "DS", "-1024"), str(0x00281053, "DS", "1"),
                seq(0x00283000, lutItem(4096, -2048 & 0xFFFF, 16, words(mdata), "US", null))), 0);
        boolean mOk = ml.modLut != null && ml.modLut.first == -2048;
        for (int i = 0; i < 4096 && mOk; i++) mOk = ml.value(i, 0) == mdata[i];
        check("Modality LUT replaces slope and intercept (signed first value)", mOk, "first=" + (ml.modLut == null ? "none" : ml.modLut.first));
        check("modality range comes from the LUT", ml.modMin() == 0 && ml.modMax() == 4095, ml.modMin() + ".." + ml.modMax());

        // 3. VOI LUT: 8-bit entries one per byte, default when the file has no window
        byte[] b8 = new byte[256];
        for (int i = 0; i < 256; i++) b8[i] = (byte) (255 - i);
        RawImage v8 = load(file(px, false, "MONOCHROME2", 1, seq(0x00283010, lutItem(256, 0, 8, b8, "OW", "Reverse"))), 0);
        g = shown(v8);
        check("VOI LUT with 8-bit entries stored one per byte", v8.voiLuts != null && v8.voiLuts[0].bits == 8 && g[0] == 255 && g[255] == 0 && g[10] == 245, "0→" + g[0] + " 10→" + g[10]);
        check("a file with only a VOI LUT shows it by default, named from LUT Explanation", v8.defaultVoiLut() == 0 && v8.voiLutName(0).equals("Reverse"), "");

        // 4. Edges: inputs outside the table, 65536 entries written as 0, bits declared too low
        int[] small = {100, 200, 300};
        RawImage ed = load(file(ramp(0, 20), false, "MONOCHROME2", 1, seq(0x00283010, lutItem(3, 5, 16, words(small), "US", null))), 0);
        GrayLut el = ed.voiLuts[0];
        check("inputs below the first value use the first entry, past the end the last", el.at(0) == 100 && el.at(5) == 100 && el.at(6) == 200 && el.at(7) == 300 && el.at(1000) == 300, "");
        int[] big = new int[65536];
        for (int i = 0; i < big.length; i++) big[i] = i;
        RawImage bg = load(file(ramp(0, 8), false, "MONOCHROME2", 1, seq(0x00283010, lutItem(0, 0, 16, words(big), "OW", null))), 0);
        check("entries 0 in the descriptor means 65536", bg.voiLuts != null && bg.voiLuts[0].data.length == 65536, "");
        int[] d12 = new int[256];
        for (int i = 0; i < 256; i++) d12[i] = i * 16;
        RawImage lowBits = load(file(px, false, "MONOCHROME2", 1, seq(0x00283010, lutItem(256, 0, 8, words(d12), "US", null))), 0);
        check("a LUT whose data use more bits than declared is scaled by its data", lowBits.voiLuts[0].bits == 12 && shown(lowBits)[255] == Math.round(4080 * 255.0 / 4095), "bits=" + lowBits.voiLuts[0].bits);
        RawImage broken = load(file(px, false, "MONOCHROME2", 1, str(0x00281050, "DS", "128"), str(0x00281051, "DS", "256"),
                seq(0x00283010, lutItem(256, 0, 16, new byte[20], "OW", null))), 0);
        check("a damaged LUT is ignored and the window is used", broken.voiLuts == null && broken.defaultVoiLut() == -1, "");

        // 5. Window and VOI LUT together: the window is the default, the LUT a choice; several windows with names
        RawImage both = load(file(px, false, "MONOCHROME2", 1, str(0x00281050, "DS", "100\\50\\10"), str(0x00281051, "DS", "50\\0\\20"),
                str(0x00281055, "LO", "SOFT\\BAD\\HARD"), seq(0x00283010, lutItem(256, 0, 8, b8, "OW", null), lutItem(256, 0, 8, b8, "OW", "Second"))), 0);
        check("window first when the file has both; every LUT kept", both.defaultVoiLut() == -1 && both.voiLuts.length == 2 && both.defaultWindow()[0] == 100, "");
        check("all window pairs kept with their names; a width of 0 is dropped", both.wcs.length == 2 && both.wcs[1] == 10 && both.windowName(1).equals("HARD") && both.voiLutName(0).equals("Curve 1") && both.voiLutName(1).equals("Second"), java.util.Arrays.toString(both.wcs));

        // 6. Presentation LUT Shape
        int[] base = shown(lin);
        int[] inv = shown(load(file(px, false, "MONOCHROME2", 1, str(0x00281050, "DS", "100"), str(0x00281051, "DS", "50"), str(0x20500020, "CS", "INVERSE")), 0));
        int[] m1 = shown(load(file(px, false, "MONOCHROME1", 1, str(0x00281050, "DS", "100"), str(0x00281051, "DS", "50")), 0));
        int[] m1inv = shown(load(file(px, false, "MONOCHROME1", 1, str(0x00281050, "DS", "100"), str(0x00281051, "DS", "50"), str(0x20500020, "CS", "INVERSE")), 0));
        int[] m2id = shown(load(file(px, false, "MONOCHROME2", 1, str(0x00281050, "DS", "100"), str(0x00281051, "DS", "50"), str(0x20500020, "CS", "IDENTITY")), 0));
        boolean invOk = true;
        for (int v = 0; v < 256; v++) invOk &= inv[v] == 255 - base[v] && m1[v] == 255 - base[v] && m1inv[v] == m1[v] && m2id[v] == base[v];
        check("INVERSE inverts; MONOCHROME1 with INVERSE inverts once; IDENTITY changes nothing", invOk, "");

        // 7. Enhanced multi-frame: window and function per frame (Frame VOI LUT Sequence)
        byte[] perFrame = seq(0x52009230,
                item(seq(0x00289132, item(str(0x00281050, "DS", "100"), str(0x00281051, "DS", "50"), str(0x00281056, "CS", "SIGMOID")))),
                item(seq(0x00289132, item(str(0x00281050, "DS", "30"), str(0x00281051, "DS", "10")))));
        Dicom.DataSet en = file(cat2(px, px), false, "MONOCHROME2", 2, perFrame);
        RawImage f0 = load(en, 0), f1 = load(en, 1);
        check("enhanced: each frame gets its own window and function", f0.voiFunction == GrayLut.SIGMOID && f0.wc == 100 && f1.voiFunction == GrayLut.LINEAR && f1.wc == 30, "f0 " + f0.wc + "/" + f0.voiFunction + "  f1 " + f1.wc + "/" + f1.voiFunction);

        // 8. Display filters keep the curves
        RawImage fl = Filters.apply(v8, Filters.SMOOTH);
        check("display filters keep the file's curves", fl.voiLuts == v8.voiLuts && fl.voiFunction == v8.voiFunction && fl.presInverse == v8.presInverse, "");

        // 9. The tag browser names the new tags
        check("dictionary knows the LUT tags", "VOI LUT Function".equals(Dicom.Dict.name(0x00281056)) && "LUT Data".equals(Dicom.Dict.name(0x00283006)) && "Presentation LUT Shape".equals(Dicom.Dict.name(0x20500020)), "");

        // Real files: dump for the Python comparison
        String out = System.getProperty("out");
        if (out != null && args.length > 0) {
            new File(out).mkdirs();
            for (String a : args) {
                File f = new File(a);
                try {
                    Dicom.DataSet ds = Dicom.parse(Library.readFile(f));
                    RawImage r = load(ds, 0);
                    if (r.rgb) continue;
                    ByteBuffer mod = ByteBuffer.allocate(4 * r.w * r.h).order(ByteOrder.LITTLE_ENDIAN);
                    for (int y = 0; y < r.h; y++) for (int x = 0; x < r.w; x++) mod.putFloat((float) r.value(x, y));
                    int[] s = shown(r);
                    byte[] gb = new byte[s.length];
                    for (int i = 0; i < s.length; i++) gb[i] = (byte) s[i];
                    try (FileOutputStream o = new FileOutputStream(new File(out, f.getName() + ".mod"))) { o.write(mod.array()); }
                    try (FileOutputStream o = new FileOutputStream(new File(out, f.getName() + ".gray"))) { o.write(gb); }
                    String mode = r.defaultVoiLut() >= 0 ? "lut" : r.hasFileWindow() ? "window" : "auto";
                    double[] d = r.defaultWindow();
                    System.out.println("DUMP " + f.getAbsolutePath() + " " + r.w + " " + r.h + " " + mode + " " + d[0] + " " + d[1] + " " + r.voiFunction + " " + (r.mono1 || r.presInverse));
                } catch (Throwable t) { System.out.println("SKIP " + a + " " + t); }
            }
        }

        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    static int[] cat2(int[] a, int[] b) { int[] c = java.util.Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, c, a.length, b.length); return c; }
}
