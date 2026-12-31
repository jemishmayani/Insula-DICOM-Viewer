// Insula DICOM Viewer
// Copyright (C) 2026 Jemish Mayani
// SPDX-License-Identifier: GPL-3.0-or-later
package com.insula.dicomviewer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Whether the numbers, units, sides and names on screen mean what they say, on made-up files with known answers:
 * lengths on subtracted angiograms and ultrasound traces, HU only where the file has HU, PET and small-number maps on
 * reformats, slabs at the edge of a scan, curved reformat lengths, linked scrolling between tilted stacks, fusion on
 * the right scan, SUV timing, and pixel encodings (High Bit, embedded overlays, packed and unknown elements).
 * Run with -Dwork=<folder>.
 */
public class MeaningTest {
    static int f;
    static void check(String what, boolean ok, String detail) { if (!ok) f++; System.out.println((ok ? "PASS " : "FAIL ") + what + (detail == null || detail.isEmpty() ? "" : "  " + detail)); }
    static boolean near(double a, double b, double tol) { return Math.abs(a - b) <= tol; }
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
    static Library.Series add(int series, List<byte[]> files) throws Exception {
        int[] st = new int[3];
        for (byte[] b : files) Library.importBytes(b, st);
        return Library.series("1.77." + series + ".1");
    }
    static Library.Series add(int series, D... ds) throws Exception { List<byte[]> l = new ArrayList<>(); for (D d : ds) l.add(d.file(EXPL)); return add(series, l); }
    static int[] flat(int n, int v) { int[] p = new int[n]; java.util.Arrays.fill(p, v); return p; }
    static RawImage first(Library.Series s) throws Exception { return Library.load(s.slices().get(0)); }

    public static void main(String[] a) throws Exception {
        File work = new File(System.getProperty("work", System.getProperty("java.io.tmpdir")), "meaning");
        Library.deleteTree(work);
        work.mkdirs();
        Library.init(new File(work, "files"), new File(work, "cache"));
        Runner[] all = {new Runner("lengths", MeaningTest::lengths), new Runner("ultrasound", MeaningTest::ultrasound), new Runner("units", MeaningTest::units),
                new Runner("volumes", MeaningTest::volumes), new Runner("levels", MeaningTest::levels), new Runner("fusion", MeaningTest::fusion),
                new Runner("suv", MeaningTest::suv), new Runner("pixels", MeaningTest::pixels), new Runner("names", MeaningTest::names), new Runner("sharing", MeaningTest::sharing)};
        for (Runner r : all) {
            System.out.println("-- " + r.name);
            try { r.t.run(); } catch (Throwable t) { check(r.name + ": ran to the end", false, t.toString() + " at " + (t.getStackTrace().length > 0 ? t.getStackTrace()[0] : "")); }
        }
        System.out.println(f == 0 ? "ALL PASSED" : f + " FAILED");
        System.exit(f == 0 ? 0 : 1);
    }
    interface T { void run() throws Exception; }
    static final class Runner { final String name; final T t; Runner(String n, T t) { name = n; this.t = t; } }

    // ---------------- lengths and angles ----------------
    static void lengths() throws Exception {
        // an angiographic run with only the detector's pixel size
        D[] run = new D[4];
        for (int k = 0; k < 4; k++) {
            int[] px = flat(64 * 64, 1000);
            if (k > 1) for (int y = 20; y < 40; y++) for (int x = 30; x < 34; x++) px[y * 64 + x] = 600;
            run[k] = image("XA", "1.2.840.10008.5.1.4.1.1.12.1", 1, k + 1, 64, 64).s(0x00181164, "DS", "0.2\\0.2").words(px);
        }
        Library.Series xa = add(1, run);
        String plain = Measure.fmtLen(first(xa), 0, 10, 50, 10);
        RawImage sub = new Dsa(new SliceProvider.SeriesProvider(xa)).image(2);
        String s = Measure.fmtLen(sub, 0, 10, 50, 10);
        check("a length on a subtracted angiogram still says it is at the detector", s.equals(plain) && s.contains("at detector"), plain + " | subtracted " + s);
        String path = Measure.pathLength(first(xa), new float[]{0, 10, 25, 10, 50, 10});
        check("a curve's length says so too", path.contains("at detector"), path);

        // pixels twice as tall as wide, and no pixel size: a true 45° line
        D tall = image("DX", "1.2.840.10008.5.1.4.1.1.1.1", 2, 1, 64, 32).s(0x00280034, "IS", "2\\1").words(flat(64 * 32, 1));
        RawImage t = first(add(2, tall));
        double ang = Measure.angleAt(t, 30, 10, 10, 10, 30, 20);
        check("angle on an image with tall pixels (Pixel Aspect Ratio 2:1): 45°", near(ang, 45, 0.01), String.format("%.2f°", ang));
        // the same with a pixel size: distance from a point to a slanted line
        RawImage an = new RawImage(); an.w = an.h = 200; an.colSp = 0.5; an.rowSp = 1; an.pix = new int[40000];
        String d = Measure.ptLineText(an, new float[]{0, 0, 100, 50, 0, 50});   // the line y = x in mm; the point (0, 50) mm is 35.36 mm away
        check("point to line with pixels that aren't square: 35.4 mm", d.startsWith("35.4 mm"), d);
        double z = Measure.angleAt(an, 10, 10, 10, 10, 50, 10);
        check("an angle with an arm of no length isn't shown as NaN", !Double.isNaN(z), String.valueOf(z));

        // an X-ray with Patient Orientation only
        D cr = image("CR", "1.2.840.10008.5.1.4.1.1.1", 3, 1, 16, 16).s(0x00200020, "CS", "L\\F").words(flat(256, 1));
        RawImage x = first(add(3, cr));
        String[] po = (String[]) field(x, "patientOrient");
        String right = po == null ? "" : letters(1, 0, po), left = po == null ? "" : letters(-1, 0, po), top = po == null ? "" : letters(0, -1, po);
        check("a chest X-ray's sides come from Patient Orientation: L on the right, R on the left, H on top", right.equals("L") && left.equals("R") && top.equals("H"), right + left + top);

        // calibration of one stack of a mixed series
        List<byte[]> mix = new ArrayList<>();
        for (int k = 0; k < 6; k++) mix.add(placed(image("CT", CT, 4, k + 1, 32, 32), 0, 0, k * 3, AX, 1, "1.77.4.9").words(flat(1024, 5)).file(EXPL));
        for (int k = 0; k < 6; k++) mix.add(placed(image("CT", CT, 4, k + 11, 32, 32), k * 3, 0, 0, new double[]{0, 1, 0, 0, 0, -1}, 1, "1.77.4.9").words(flat(1024, 5)).file(EXPL));
        Library.Series whole = add(4, mix);
        List<Library.Series> parts = whole.parts();
        Library.setManualCalibration(parts.get(parts.size() - 1).uid, 0.25);
        RawImage c = Library.load(parts.get(parts.size() - 1).slices().get(0)), other = Library.load(parts.get(0).slices().get(0));
        check("calibrating one stack of a mixed series takes effect there, and only there", parts.size() == 2 && near(c.colSp, 0.25, 1e-9) && near(other.colSp, 1, 1e-9), parts.size() + " stacks, " + c.colSp + " / " + other.colSp);
    }

    static Object field(Object o, String name) { try { return o.getClass().getField(name).get(o); } catch (Exception e) { return null; } }
    static String letters(double x, double y, String[] po) { try { return (String) Measure.class.getMethod("letters", double.class, double.class, String[].class).invoke(null, x, y, po); } catch (Exception e) { return "?"; } }

    // ---------------- ultrasound ----------------
    static D region(int x0, int y0, int x1, int y1, int fmt, int ux, int uy, double dx, double dy) {
        return new D().us(0x00186012, fmt).us(0x00186014, 1).ul(0x00186018, x0).ul(0x0018601A, y0).ul(0x0018601C, x1).ul(0x0018601E, y1)
                .us(0x00186024, ux).us(0x00186026, uy).fd(0x0018602C, dx).fd(0x0018602E, dy);
    }
    static void ultrasound() throws Exception {
        // picture above (0.01 cm per pixel), Doppler trace below (0.005 s and 0.5 cm/s per pixel), as on a real scanner's screen
        D us = image("US", "1.2.840.10008.5.1.4.1.1.6.1", 10, 1, 200, 200).seq(0x00186011,
                region(0, 0, 199, 99, 1, 3, 3, 0.01, 0.01), region(0, 110, 199, 199, 3, 4, 7, 0.005, 0.5)).words(flat(40000, 1));
        RawImage r = first(add(10, us));
        String in = Measure.fmtLen(r, 10, 10, 110, 10), dop = Measure.fmtLen(r, 10, 150, 110, 190), across = Measure.fmtLen(r, 10, 90, 10, 150);
        check("ultrasound: a length on the picture is in mm (100 pixels = 10 mm)", in.startsWith("10.0 mm"), in);
        check("a line on the Doppler trace is never given in mm", !dop.contains("mm"), dop);
        check("it reads time and velocity instead: 0.50 s and 20.0 cm/s", dop.contains("0.50 s") && dop.contains("20.0 cm/s"), dop);
        check("nor is a line from the picture into the trace", !across.contains("mm"), across);
        List<String> roi = Measure.roiStats(r, new Ann(Ann.T_RECT, new float[]{10, 120, 60, 160}));
        check("nor an area on the trace", !roi.get(0).contains("mm²") && !roi.get(0).contains("cm²"), roi.get(0));

        D two = image("US", "1.2.840.10008.5.1.4.1.1.6.1", 11, 1, 200, 100).seq(0x00186011,
                region(0, 0, 99, 99, 1, 3, 3, 0.01, 0.01), region(100, 0, 199, 99, 1, 3, 3, 0.02, 0.02)).words(flat(20000, 1));
        r = first(add(11, two));
        String l = Measure.fmtLen(r, 10, 50, 60, 50), rr = Measure.fmtLen(r, 110, 50, 160, 50);
        check("two pictures at different depths: each measures with its own scale (5 and 10 mm)", l.startsWith("5.0 mm") && rr.startsWith("10.0 mm"), l + " / " + rr);
    }

    // ---------------- what the values are ----------------
    static void units() throws Exception {
        D iodine = image("CT", CT, 20, 1, 8, 8).s(0x00281052, "DS", "0").s(0x00281053, "DS", "0.1").s(0x00281054, "LO", "MGML").words(flat(64, 25));
        String v = Measure.valueAt(first(add(20, iodine)), 2, 2);
        check("an iodine map (Rescale Type MGML) isn't labelled HU", !v.contains("HU") && v.contains("mg/ml"), v);
        D page = image("CT", SC, 21, 1, 8, 8).us(0x00280100, 8).us(0x00280101, 8).us(0x00280102, 7).put(0x7FE00010, "OB", new byte[64]);
        v = Measure.valueAt(first(add(21, page)), 2, 2);
        check("a screen capture filed under CT isn't labelled HU", !v.contains("HU"), v);
        D ct = image("CT", CT, 22, 1, 8, 8).s(0x00281052, "DS", "-1024").s(0x00281053, "DS", "1").words(flat(64, 1064));
        v = Measure.valueAt(first(add(22, ct)), 2, 2);
        check("an ordinary CT is: 40 HU", v.equals("40 HU"), v);

        // a diffusion map: stored 0..2000, slope 1e-6 (mm²/s)
        int[] px = new int[256]; for (int i = 0; i < 256; i++) px[i] = i * 7;
        D adc = image("MR", MR, 23, 1, 16, 16).s(0x00281052, "DS", "0").s(0x00281053, "DS", "0.000001").words(px);
        RawImage r = first(add(23, adc));
        double[] w = r.defaultWindow();
        int[] out = new int[256];
        r.render(out, w[0], w[1], false);
        int shades = (int) java.util.Arrays.stream(out).distinct().count();
        check("a map of small fractions isn't shown as one flat grey", shades > 200, shades + " greys");
        v = Measure.valueAt(r, 15.5f, 15.5f);
        check("and its values keep their digits (0.001785, not 0.00)", v.startsWith("0.001785"), v);
    }

    // ---------------- reformats ----------------
    static void volumes() throws Exception {
        // PET, 30 slices, each with its own slope, up to 60,000 Bq/ml in a hot spot and 5,000 around it
        List<byte[]> l = new ArrayList<>();
        for (int k = 0; k < 30; k++) {
            double slope = 1 + k * 0.05;
            int[] px = new int[32 * 32];
            for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) px[y * 32 + x] = (int) Math.round((Math.hypot(x - 16, y - 16) < 5 ? 60000 : 5000) / slope / 2);
            l.add(petHeader(placed(image("PT", PT, 30, k + 1, 32, 32), 0, 0, k * 2, AX, 2, "1.77.30.9"), "BQML").s(0x00281052, "DS", "0").s(0x00281053, "DS", String.valueOf(slope * 2)).words(px).file(EXPL));
        }
        Library.Series pet = add(30, l);
        Volume v = Volume.build(pet, null);
        RawImage cor = new PlaneProvider(pet, v, PlaneProvider.CORONAL).image(16);
        double hot = cor.value(16, 15), cool = cor.value(3, 15);
        check("PET on a coronal reformat: 60,000 and 5,000 Bq/ml, not cut off at 32,767", near(hot, 60000, 30) && near(cool, 5000, 30), Math.round(hot) + " / " + Math.round(cool));
        String at = Measure.valueAt(cor, 16.5f, 15.5f), org = Measure.valueAt(Library.load(pet.slices().get(15)), 16.5f, 16.5f);
        check("and it reads in SUV like the original", at.startsWith("SUV") && org.startsWith("SUV") && at.substring(0, 8).equals(org.substring(0, 8)), at + " | original " + org);

        // the diffusion map as a stack
        l.clear();
        for (int k = 0; k < 24; k++) {
            int[] px = new int[256]; for (int i = 0; i < 256; i++) px[i] = 700 + i % 16;
            l.add(placed(image("MR", MR, 31, k + 1, 16, 16), 0, 0, k * 2, AX, 2, "1.77.31.9").s(0x00281052, "DS", "0").s(0x00281053, "DS", "0.000001").words(px).file(EXPL));
        }
        Library.Series adc = add(31, l);
        RawImage sag = new PlaneProvider(adc, Volume.build(adc, null), PlaneProvider.CORONAL).image(8);
        check("a diffusion map keeps its values on reformats (0.000705)", near(sag.value(5, 10), 0.000705, 1e-9), String.valueOf(sag.value(5, 10)));

        // CT of water with a bright rod across the first slices
        l.clear();
        for (int k = 0; k < 40; k++) l.add(placed(image("CT", CT, 32, k + 1, 32, 32), 0, 0, k, AX, 1, "1.77.32.9").s(0x00281052, "DS", "-1000").s(0x00281053, "DS", "1").words(flat(1024, k < 20 ? 1040 : 1100)).file(EXPL));
        Library.Series ct = add(32, l);
        Volume c = Volume.build(ct, null);
        Volume.Plane pl = c.planeThrough(new double[]{15, 15, 1}, new double[]{1, 0, 0}, new double[]{0, 1, 0}, 256);
        double avg = c.reslice(pl, 20, Volume.AVG).value(16, 16), min = c.reslice(pl, 20, Volume.MINIP).value(16, 16);
        c.bg = -1000;   // air around the scan, as in a real one
        avg = c.reslice(pl, 20, Volume.AVG).value(16, 16); min = c.reslice(pl, 20, Volume.MINIP).value(16, 16);
        check("a 20 mm average or minimum slab at the end of the scan: 40 HU, not mixed with the outside", near(avg, 40, 0.6) && near(min, 40, 0.6), avg + " / " + min);
        pl = c.planeThrough(new double[]{15, 15, 0}, new double[]{0.6, 0.8, 0}, new double[]{-0.8, 0.6, 0}, 256);
        double e = c.reslice(pl, 0, Volume.THIN).value(pl.w / 2, pl.h / 2);
        check("a plane exactly on the first slice isn't blank", near(e, 40, 0.6), String.valueOf(e));

        // a thin vessel in a thick maximum slab
        short[] d = new short[40 * 40 * 400];
        java.util.Arrays.fill(d, (short) 40);
        for (int z : new int[]{101, 153, 207, 251}) for (int x = 0; x < 40; x++) d[(z * 40 + 20) * 40 + x] = 400;
        Volume thin = new Volume(d, 40, 40, 400, new double[]{0, 0, 0}, new double[]{0.4, 0, 0}, new double[]{0, 0.4, 0}, new double[]{0, 0, 0.4});
        int found = 0;
        for (int z : new int[]{101, 153, 207, 251}) {
            Volume.Plane q = thin.planeThrough(new double[]{8, 8, z * 0.4 + 3.1}, new double[]{1, 0, 0}, new double[]{0, 1, 0}, 256);
            if (thin.reslice(q, 80, Volume.MIP).value(20, 20) > 200) found++;
        }
        check("a one-voxel vessel is seen in an 80 mm maximum slab wherever it lies", found == 4, found + " of 4");

        // curved reformat: a quarter circle of 40 mm radius drawn with 90 points
        List<double[]> arc = new ArrayList<>();
        for (int i = 0; i <= 90; i++) arc.add(new double[]{5 + 40 * Math.cos(Math.toRadians(i)), 5 + 40 * Math.sin(Math.toRadians(i)), 0});
        RawImage curved = c.curved(arc, new double[]{0, 0, 1}, 0.5, 0, 0, Volume.THIN);
        double len = (curved.w - 1) * curved.colSp, want = 40 * Math.PI / 2;
        check("along a curved reformat, distances are true (62.8 mm)", near(len, want, 0.6), String.format("%.1f mm", len));

        // saved reformats keep all of that
        int n = CurvedSave.save(pet, v, java.util.Arrays.asList(new double[]{4, 32, 20}, new double[]{60, 32, 20}), new double[]{0, 0, 1}, 1, 1, 0, Volume.THIN, 10000, 20000, "Curved", null);
        Library.Series saved = null;
        for (Library.Series s : pet.study.series) if (s.desc.equals("Curved")) saved = s;
        RawImage back = saved == null ? null : first(saved);
        String sv = back == null ? "" : Measure.valueAt(back, 28.5f, back.h / 2f);
        check("a saved PET reformat still reads the same SUV", n == 1 && sv.startsWith(org.substring(0, 8)), sv + " | original " + org);
    }

    // ---------------- levels ----------------
    static void levels() throws Exception {
        // a straight axial stack, and one tilted 25° about the left-right axis; both 200 × 200 mm, centred on x = y = 0
        double a = Math.toRadians(25);
        double[] tilt = {1, 0, 0, 0, Math.cos(a), Math.sin(a)};
        List<byte[]> l = new ArrayList<>(), m = new ArrayList<>();
        for (int k = 0; k < 41; k++) l.add(placed(image("MR", MR, 40, k + 1, 50, 50), -98, -98, k * 3 - 60, AX, 4, "1.77.40.9").words(flat(2500, 1)).file(EXPL));
        double[] n = Library.cross(tilt);
        for (int k = 0; k < 21; k++) {
            double t = k * 4 - 40;
            m.add(placed(image("MR", MR, 41, k + 1, 50, 50), -98 + n[0] * t, -98 * tilt[4] + n[1] * t, -98 * tilt[5] + n[2] * t, tilt, 4, "1.77.40.9").words(flat(2500, 1)).file(EXPL));
        }
        SliceProvider ax = new SliceProvider.SeriesProvider(add(40, l)), tl = new SliceProvider.SeriesProvider(add(41, m));
        int from = 0; for (int i = 0; i < tl.count(); i++) if (Math.abs(mid(tl, i)[2]) < 2.01) from = i;   // the tilted slice through the middle, z = 0
        double[] nn = {0, 0, 1};
        int to = Compare.nearest(ax, nn, Library.dot(middle(tl, from), nn));
        double z = ax.position(to)[2];
        check("linked scrolling from a tilted stack lands on the same level (z = 0)", Math.abs(z) <= 2, String.format("lands at z = %.0f mm", z));

        Library.Study p = new Library.Study(info("SHARED1", "PATEL^A", "19500101")), q = new Library.Study(info("SHARED1", "SHAH^B", "19800202")), r = new Library.Study(info("SHARED1", "PATEL^A", "19500101"));
        check("two people with the same ID at different hospitals aren't compared as one patient", !Compare.samePatient(p, q) && Compare.samePatient(p, r), "");
    }
    static Library.ImageInfo info(String id, String name, String birth) throws Exception {
        D d = image("CT", CT, 900 + ++seriesCount, 1, 8, 8).s(0x00100020, "LO", id).s(0x00100010, "PN", name).s(0x00100030, "DA", birth).words(flat(64, 0));
        return Library.ImageInfo.from(null, Dicom.parse(d.file(EXPL)));
    }
    static double[] mid(SliceProvider p, int i) {
        double[] c = p.position(i), o = p.orientation(i);
        return new double[]{c[0] + 98 * (o[0] + o[3]), c[1] + 98 * (o[1] + o[4]), c[2] + 98 * (o[2] + o[5])};
    }
    /** The point the viewers use for a slice's level (the corner in versions before 1.25). */
    static double[] middle(SliceProvider p, int i) { try { return (double[]) Compare.class.getDeclaredMethod("middle", SliceProvider.class, int.class).invoke(null, p, i); } catch (Exception e) { return p.position(i); } }

    // ---------------- fusion ----------------
    static void fusion() throws Exception {
        List<byte[]> l = new ArrayList<>();
        for (int k = 0; k < 20; k++) {
            int[] px = new int[256]; for (int i = 0; i < 256; i++) px[i] = i % 16 * 100;
            l.add(petHeader(placed(image("PT", PT, 50, k + 1, 16, 16), 0, 0, k * 4, AX, 4, "1.77.50.9"), "BQML").s(0x00281052, "DS", "0").s(0x00281053, "DS", "1").words(px).file(EXPL));
        }
        SliceProvider pet = new SliceProvider.SeriesProvider(add(50, l));
        Fusion fu = new Fusion(pet);
        boolean fits;
        try { fits = (Boolean) Fusion.class.getMethod("fits", SliceProvider.class).invoke(fu, new SliceProvider.SeriesProvider(Library.series("1.77.32.1"))); } catch (NoSuchMethodException e) { fits = true; }
        check("a PET overlay is dropped when another scan is opened under it", !fits, "");
    }

    // ---------------- SUV ----------------
    static D petHeader(D d, String units) {
        return d.s(0x00541001, "CS", units).s(0x00101030, "DS", "70").s(0x00080021, "DA", "20240101").s(0x00080031, "TM", "103000").s(0x00541102, "CS", "START")
                .s(0x00280051, "CS", "NORM\\DTIM\\ATTN\\SCAT\\DECY")
                .seq(0x00540016, new D().s(0x00181072, "TM", "093000").s(0x00181074, "DS", "370000000").s(0x00181075, "DS", "6586.2"));
    }
    static void suv() throws Exception {
        double want = 70 * 1000 / (370000000 * Math.pow(2, -3600 / 6586.2));
        D d = petHeader(image("PT", PT, 60, 1, 4, 4), "BQML").s(0x00080022, "DA", "20240101").s(0x00080032, "TM", "103000");
        double s = Pet.suvFactor(Dicom.parse(d.file(EXPL)));
        check("PET SUV, scanned an hour after injection", near(s, want, want * 1e-6), String.format("%.4g", s));
        // the same scan reconstructed again three hours later: the series time moved, the scan didn't
        d.s(0x00080031, "TM", "133000").s(0x00080032, "TM", "103200").s(0x00541300, "DS", "150000").s(0x00181242, "DS", "60000");
        s = Pet.suvFactor(Dicom.parse(d.file(EXPL)));
        check("reconstructed again later: the same SUV, not three times as much", s == 0 || near(s, want, want * 0.002), String.format("%.4g, right %.4g", s, want));
        d.m.remove(0x00541300L);
        s = Pet.suvFactor(Dicom.parse(d.file(EXPL)));
        check("when the scan's start can't be told, no SUV rather than a wrong one", s == 0, String.valueOf(s));
        D nac = petHeader(image("PT", PT, 61, 1, 4, 4), "BQML").s(0x00280051, "CS", "NORM\\DTIM\\DECY");
        check("images without attenuation correction get no SUV", Pet.suvFactor(Dicom.parse(nac.file(EXPL))) == 0, "");
        D gml = image("PT", PT, 62, 1, 4, 4).s(0x00541001, "CS", "GML").s(0x00281053, "DS", "0.01").s(0x00281052, "DS", "0").words(flat(16, 250));
        String v = Measure.valueAt(first(add(62, gml)), 1, 1);
        check("a file already in SUV (g/ml) reads as SUV 2.50", v.startsWith("SUV 2.50"), v);
        D ph = image("PT", PT, 63, 1, 4, 4).s(0x00541001, "CS", "CNTS").s(0x70530010, "LO", "Philips PET Private Group").s(0x70531000, "DS", "0.005").words(flat(16, 400));
        add(63, ph);
        v = Measure.valueAt(first(Library.series("1.77.63.1")), 1, 1);
        check("a Philips file in counts uses the scanner's own SUV factor: SUV 2.00", v.startsWith("SUV 2.00"), v);
    }

    // ---------------- pixel encodings ----------------
    static byte[] rle(int[] px) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[][] seg = new byte[2][];
        for (int s = 0; s < 2; s++) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            for (int i = 0; i < px.length; i += 128) { int n = Math.min(128, px.length - i); b.write(n - 1); for (int k = 0; k < n; k++) b.write(s == 0 ? px[i + k] >> 8 : px[i + k]); }
            if (b.size() % 2 == 1) b.write(-128);
            seg[s] = b.toByteArray();
        }
        ByteBuffer h = le(64); h.putInt(2).putInt(64).putInt(64 + seg[0].length);
        o.write(h.array(), 0, 64); o.write(seg[0], 0, seg[0].length); o.write(seg[1], 0, seg[1].length);
        return o.toByteArray();
    }
    static void pixels() throws Exception {
        // 12 bits stored in the top of 16 (High Bit 15)
        D hi = image("CR", "1.2.840.10008.5.1.4.1.1.1", 70, 1, 8, 8).us(0x00280101, 12).us(0x00280102, 15).words(flat(64, 1234 << 4));
        RawImage r = PixelDecoder.decode(Dicom.parse(hi.file(EXPL)), 0);
        check("values stored in the high bits (High Bit 15) are read right: 1234", r.pix[9] == 1234, String.valueOf(r.pix[9]));

        // an old overlay in bit 12, over a value of 500
        int[] px = flat(64, 500); for (int i = 0; i < 8; i++) px[i * 9] |= 1 << 12;
        for (int c = 0; c < 2; c++) {
            D ov = image("CT", CT, 71 + c, 1, 8, 8).us(0x00280101, 12).us(0x00280102, 11).us(0x60000010, 8).us(0x60000011, 8).ss(0x60000050, 1, 1).us(0x60000100, 16).us(0x60000102, 12);
            byte[] b = c == 0 ? ov.words(px).file(EXPL) : ov.fragments(rle(px)).file(RLE);
            r = first(add(71 + c, Collections.singletonList(b)));
            check((c == 0 ? "uncompressed" : "RLE") + ": an overlay hidden in spare bits is drawn and doesn't change the values", r.pix[0] == 500 && r.pix[1] == 500 && r.overlay != null && r.overlay[9] == 1 && r.overlay[1] == 0, r.pix[0] + ", overlay " + (r.overlay != null));
        }
        // an overlay that starts outside the image
        byte[] bits = new byte[8]; java.util.Arrays.fill(bits, (byte) 255);
        D neg = image("CT", CT, 73, 1, 8, 8).us(0x60000010, 8).us(0x60000011, 8).ss(0x60000050, -1, -1).us(0x60000100, 1).us(0x60000102, 0).put(0x60003000, "OW", bits).words(flat(64, 0));
        r = first(add(73, neg));
        check("an overlay starting above and left of the image is still drawn", r.overlay != null && r.overlay[0] == 1 && r.overlay[63] == 0, "");

        // 12-bit values packed two to three bytes
        int[] v = {1, 4095, 2048, 77}; byte[] pk = new byte[6];
        for (int i = 0; i < 2; i++) { pk[3 * i] = (byte) v[2 * i]; pk[3 * i + 1] = (byte) (v[2 * i] >> 8 | (v[2 * i + 1] & 15) << 4); pk[3 * i + 2] = (byte) (v[2 * i + 1] >> 4); }
        D pack = image("CT", CT, 74, 1, 2, 2).us(0x00280100, 12).us(0x00280101, 12).us(0x00280102, 11).put(0x7FE00010, "OW", pk);
        String got;
        try { got = java.util.Arrays.toString(PixelDecoder.decode(Dicom.parse(pack.file(EXPL)), 0).pix); } catch (Exception e) { got = e.toString(); }
        check("old files with packed 12-bit pixels", got.equals("[1, 4095, 2048, 77]"), got);

        // elements a system passed on as "unknown"
        D un = image("CT", CT, 75, 1, 8, 8);
        un.put(0x00186011, "UN", items(true, region(0, 0, 99, 99, 1, 3, 3, 0.01, 0.01)));
        Library.Geo g = Library.geoFrom(Dicom.parse(un.file(EXPL)), 0, false);
        check("a sequence passed on as \"unknown\" is still read (ultrasound scale 0.1 mm)", near(g.colSp, 0.1, 1e-9), String.valueOf(g.colSp));

        // a palette in segments: 0..255 as one straight line
        D pal = image("US", "1.2.840.10008.5.1.4.1.1.6.1", 76, 1, 16, 16).s(0x00280004, "CS", "PALETTE COLOR").us(0x00280100, 8).us(0x00280101, 8).us(0x00280102, 7);
        for (int k = 0; k < 3; k++) pal.us(0x00281101 + k, 256, 0, 16).put(0x00281221 + k, "OW", le(10).putShort((short) 0).putShort((short) 1).putShort((short) 0).putShort((short) 1).putShort((short) 255).array().length == 10
                ? le(12).putShort((short) 0).putShort((short) 1).putShort((short) 0).putShort((short) 1).putShort((short) 255).putShort((short) 0xFF00).array() : null);
        byte[] ramp = new byte[256]; for (int i = 0; i < 256; i++) ramp[i] = (byte) i;
        r = PixelDecoder.decode(Dicom.parse(pal.put(0x7FE00010, "OB", ramp).file(EXPL)), 0);
        check("a colour palette stored in segments", r.rgb && near(r.pix[128] & 255, 128, 1) && (r.pix[255] & 255) == 255, r.rgb ? String.valueOf(r.pix[128] & 255) : "shown as grey");
    }

    // ---------------- links and discs ----------------
    static void sharing() throws Exception {
        // a deflated file on a disc
        D d = image("CT", CT, 90, 1, 8, 8).words(flat(64, 9));
        byte[] whole = d.file("1.2.840.10008.1.2.1.99"), body = d.body();
        java.util.zip.Deflater z = new java.util.zip.Deflater(9, true);
        z.setInput(body); z.finish();
        byte[] zb = new byte[body.length + 100]; int zn = z.deflate(zb);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(whole, 0, whole.length - body.length); o.write(zb, 0, zn);
        Library.Series s = add(90, Collections.singletonList(o.toByteArray()));
        File disc = new File(Library.dir.getParentFile(), "disc");
        int n = DicomDir.write(java.util.Arrays.asList(s.first().file), disc, "TEST", null);
        File im = new File(disc, "DICOM/P0000001/S0000001/R0000001/I0000001");
        String ts = im.exists() ? Dicom.parse(Library.readFile(im)).transferSyntax : "(not written)";
        int v = im.exists() ? PixelDecoder.decode(Dicom.parse(Library.readFile(im)), 0).pix[5] : -1;
        check("a deflated image is put on the disc as a plain file, not left out", n == 1 && v == 9 && ts.equals(EXPL), n + " written, " + ts);

        // a link that redirects, first to another address and then to the file
        final byte[] file = d.file(EXPL);
        com.sun.net.httpserver.HttpServer hs = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        hs.createContext("/", x -> {
            String p = x.getRequestURI().getPath();
            if (p.equals("/file")) { x.sendResponseHeaders(200, file.length); x.getResponseBody().write(file); }
            else { x.getResponseHeaders().add("Location", p.equals("/a") ? "/b" : p.equals("/b") ? "/file" : p); x.sendResponseHeaders(302, -1); }
            x.close();
        });
        hs.start();
        String base = "http://127.0.0.1:" + hs.getAddress().getPort(), err = "";
        int got = 0;
        try { got = Library.readAll(open(base + "/a").getInputStream()).length; } catch (Exception e) { err = e.toString(); }
        check("a link that redirects is followed to the file", got == file.length, got + " bytes " + err);
        err = "";
        try { open(base + "/loop"); } catch (Exception e) { err = String.valueOf(e.getMessage()); }
        check("a link that redirects for ever stops with a reason", err.contains("keeps redirecting"), err);
        hs.stop(0);
    }
    static java.net.HttpURLConnection open(String u) throws Exception {
        try { return (java.net.HttpURLConnection) Class.forName("com.insula.dicomviewer.Links").getDeclaredMethod("open", String.class).invoke(null, u); }
        catch (ClassNotFoundException e) { return (java.net.HttpURLConnection) new java.net.URL(u).openConnection(); }
        catch (java.lang.reflect.InvocationTargetException e) { throw (Exception) e.getCause(); }
    }

    // ---------------- names and notes ----------------
    static void names() throws Exception {
        String hindi = "\u092a\u091f\u0947\u0932^\u0906\u0936\u093e";
        List<byte[]> l = new ArrayList<>();
        for (int k = 0; k < 24; k++) l.add(placed(image("CT", CT, 80, k + 1, 16, 16), 0, 0, k * 2, AX, 2, "1.77.80.9").s(0x00080005, "CS", "ISO_IR 192").s(0x00100010, "PN", hindi).words(flat(256, 0)).file(EXPL));
        Library.Series s = add(80, l);
        CurvedSave.save(s, Volume.build(s, null), java.util.Arrays.asList(new double[]{4, 8, 20}, new double[]{24, 8, 20}), new double[]{0, 0, 1}, 1, 1, 0, Volume.THIN, 40, 400, "Curved", null);
        String name = "";
        for (Library.Series x : s.study.series) if (x.desc.equals("Curved")) name = x.first().patientName;
        check("a saved reformat keeps a patient's name in Hindi", name.equals(Library.pn(hindi)), name);

        // a file with no SOP Instance UID, found again after a restart
        D no = image("CT", CT, 81, 1, 8, 8).words(flat(64, 3));
        no.m.remove(0x00080018L);
        no.s(0x00080016, "UI", CT);
        Library.Series n = add(81, no);
        String before = n.first().sopUid;
        Library.scan(null);
        Library.studies.clear(); Library.studyMap.clear(); Library.seriesMap.clear(); Library.bySop.clear();
        Library.scan(null);
        String after = Library.series("1.77.81.1") == null ? "(gone)" : Library.series("1.77.81.1").first().sopUid;
        check("an image without an identifier keeps the same one after a restart, so its notes stay with it", !before.isEmpty() && before.equals(after), "before '" + before + "', after '" + after + "'");
        String ds = null;
        DicomWriter w = new DicomWriter();
        w.str(0x00080018, "UI", "1.2.3"); w.ds(0x00281053, 0.00000123456);
        double back = Dicom.parse(w.toBytes(CT, "1.2.3")).getDouble(0x00281053, 0);
        check("a tiny rescale slope survives saving", near(back, 0.00000123456, 1e-12), String.valueOf(back));
    }
}
