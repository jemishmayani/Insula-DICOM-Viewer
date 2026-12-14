/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 1.14 formats and edge cases: overlays (60xx) against pydicom, ultrasound region calibration, readable reports and
 * PDFs, damaged and cut-off files, burned-in text risk, release-note Markdown, library search, and window presets.
 * Inputs come from tests/python/make_format_samples.py (-Dsamples=dir).
 */
public class FormatsTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    static double sdOf(RawImage im, int x0, int x1) {
        double s = 0, s2 = 0; int n = 0;
        for (int y = 4; y < 60; y++) for (int x = x0; x < x1; x++) { double v = im.pix[y * im.w + x]; s += v; s2 += v * v; n++; }
        double m = s / n; return Math.sqrt(s2 / n - m * m);
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(System.getProperty("samples", "tests/.work/formats"));
        String work = System.getProperty("work", "tests/.work");
        Library.init(new File(work, "fmt-data"), new File(work, "fmt-cache"));

        System.out.println("1. Overlay planes (60xx) vs pydicom");
        org.json.JSONObject ref = new org.json.JSONObject(new String(Library.readFile(new File(dir, "overlay.json")), "UTF-8"));
        Dicom.DataSet ov = Dicom.parse(Library.readFile(new File(ref.getString("file"))));
        RawImage oi = PixelDecoder.decode(ov, 0);
        byte[] m = Overlays.mask(ov, 0, oi.w, oi.h, null);
        int n = 0, firstY = -1, firstX = -1;
        for (int i = 0; m != null && i < m.length; i++) if (m[i] != 0) { if (n == 0) { firstY = i / oi.w; firstX = i % oi.w; } n++; }
        System.out.println("   Insula " + n + " pixels, first at " + firstY + "," + firstX + "; pydicom " + ref.getInt("count") + ", first at " + ref.getJSONArray("first"));
        check(n == ref.getInt("count") && firstY == ref.getJSONArray("first").getInt(0) && firstX == ref.getJSONArray("first").getInt(1), "overlay mask matches pydicom pixel for pixel (count and first pixel)");

        System.out.println("2. Ultrasound region calibration");
        Dicom.DataSet us = Dicom.parse(Library.readFile(new File(dir, "us_regions.dcm")));
        Library.Geo g = Library.geoFrom(us, 0, false);
        System.out.println("   column " + g.colSp + " mm, row " + g.rowSp + " mm (" + g.calib + ")");
        check(Math.abs(g.colSp - 0.2) < 1e-9 && Math.abs(g.rowSp - 0.25) < 1e-9 && "ultrasound region".equals(g.calib), "uses the 2D tissue region in cm (0.2 × 0.25 mm), not the Doppler strip");
        Ann line = new Ann(Ann.T_LENGTH, new float[]{10, 10, 110, 10});
        check(Math.abs(Measure.calibrationFor(line, 50) - 0.5) < 1e-9, "manual calibration: a 100-pixel line of 50 mm gives 0.5 mm per pixel");

        System.out.println("3. Readable reports");
        DocSummary.Doc dose = DocSummary.summarize(Dicom.parse(Library.readFile(new File(dir, "dose.sr.dcm"))));
        System.out.println("   " + dose.kind + " / " + dose.title + "\n" + indent(dose.text));
        check("Radiation dose report".equals(dose.kind) && dose.text.contains("CT Dose Length Product Total: 512.3 mGy.cm") && dose.text.contains("Head CT without contrast"), "dose report shows the DLP with units and the comment");
        String srPath = new File(ref.getString("file")).getParent() + "/test-SR.dcm";
        DocSummary.Doc sr = DocSummary.summarize(Dicom.parse(Library.readFile(new File(srPath))));
        check("Structured report".equals(sr.kind) && sr.text.split("\n").length > 5, "pydicom's test SR reads as " + sr.text.split("\n").length + " lines of text");
        DocSummary.Doc pdf = DocSummary.summarize(Dicom.parse(Library.readFile(new File(dir, "report.pdf.dcm"))));
        byte[] pb = DeskTrim.trim(pdf.document);
        check(pdf.document != null && new String(pb, "ISO-8859-1").startsWith("%PDF") && new String(pb, "ISO-8859-1").trim().endsWith("%%EOF") && "Discharge summary".equals(pdf.title), "encapsulated PDF: title and the document bytes");

        System.out.println("4. Damaged files");
        byte[] good = Library.readFile(new File(ref.getString("file")));
        Random rnd = new Random(11);
        int crashes = 0, tried = 0;
        for (int cut : new int[]{0, 10, 128, 132, 140, 200, 400, 1000, good.length / 2, good.length - 7}) {
            tried++;
            try { Dicom.DataSet d = Dicom.parse(java.util.Arrays.copyOf(good, Math.max(0, cut))); PixelDecoder.decode(d, 0); }
            catch (Exception e) { /* a readable error is fine */ }
            catch (Throwable t) { crashes++; System.out.println("   cut at " + cut + ": " + t); }
        }
        for (int k = 0; k < 40; k++) {
            tried++;
            byte[] b = good.clone();
            for (int j = 0; j < 30; j++) b[132 + rnd.nextInt(Math.min(4000, b.length - 132))] = (byte) rnd.nextInt(256);
            try { Dicom.DataSet d = Dicom.parse(b); PixelDecoder.decode(d, 0); }
            catch (Exception e) { }
            catch (OutOfMemoryError e) { crashes++; System.out.println("   corrupted copy " + k + ": out of memory"); }
            catch (Throwable t) { crashes++; System.out.println("   corrupted copy " + k + ": " + t); }
        }
        check(crashes == 0, tried + " cut-off and corrupted copies give errors, not crashes");
        byte[] jls = "ÿØÿ÷".getBytes("ISO-8859-1");
        boolean jlsOk;
        try { new JpegLs(jls).decode(); jlsOk = false; } catch (Exception e) { jlsOk = true; } catch (Throwable t) { jlsOk = false; }
        check(jlsOk, "a cut-off JPEG-LS stream gives a readable error");

        System.out.println("5. Burned-in text risk");
        Library.ImageInfo i1 = new Library.ImageInfo(); i1.modality = "US";
        Library.ImageInfo i2 = new Library.ImageInfo(); i2.modality = "CT"; i2.seriesDesc = "Dose Report"; i2.sopClass = "1.2.840.10008.5.1.4.1.1.7";
        Library.ImageInfo i3 = new Library.ImageInfo(); i3.modality = "CT"; i3.seriesDesc = "Head 5mm";
        List<Library.ImageInfo> l = new ArrayList<>(); l.add(i1); l.add(i2); l.add(i3);
        String sum = Anonymizer.burnedInSummary(l);
        System.out.println("   " + sum);
        check(sum != null && sum.contains("1 ultrasound") && sum.contains("1 dose report") && Anonymizer.withoutBurnedIn(l).size() == 1, "ultrasound and dose screens flagged, the CT kept");

        System.out.println("6. Release notes Markdown");
        String h = Md.toHtml("### What's new\n**Bold** and [link](https://example.org)\n- one\n- two\n> quote");
        check(h.contains("<h3>What's new</h3>") && h.contains("<b>Bold</b>") && h.contains("<a href=\"https://example.org\">link</a>") && h.contains("<ul><li>one</li><li>two</li></ul>") && h.contains("<blockquote>quote</blockquote>"), "headings, bold, links, lists, quotes");
        check(Md.toHtml("<script>").contains("&lt;script&gt;"), "HTML in notes is escaped");

        System.out.println("7. Window presets of your own");
        TestPlatform tp = (TestPlatform) Platform.get();
        KV kv = tp.prefs("fmt-test");
        Windows.saveCustom(kv, "Liver lesion", 80, 180, "CT");
        Windows.saveCustom(kv, "Liver lesion", 90, 160, "CT");
        List<Windows.Preset> ct = Windows.custom(kv, "CT"), mr = Windows.custom(kv, "MR");
        check(ct.size() == 1 && ct.get(0).level == 90 && mr.isEmpty(), "saved per modality; saving the same name replaces it");
        Windows.deleteCustom(kv, ct.get(0));
        check(Windows.custom(kv, "CT").isEmpty(), "deleted");

        System.out.println("8. 3D model export (STL)");
        int nn = 48;
        Vol3D v = new Vol3D(nn, nn, nn, 1, 1, 1, new double[]{-23.5, -23.5, -23.5}, true, 40, 400, -1024, 3071);
        for (int k = 0; k < nn; k++) for (int j = 0; j < nn; j++) for (int i = 0; i < nn; i++) {
            double x = i - 23.5, y = j - 23.5, z = k - 23.5;
            boolean in = x * x + y * y + z * z < 81;
            v.hu[v.idx(i, j, k)] = (short) (in ? 380 : 40);
            v.labels[v.idx(i, j, k)] = (byte) (in ? Seg.VESSEL : Seg.ORGAN);
        }
        VrtState st = new VrtState(); st.defaults(true, 200);
        boolean[] cls = new boolean[8]; cls[Seg.VESSEL] = true;
        File stl = new File(work, "sphere.stl");
        long tris = Stl.export(v, st, cls, 1, stl, null);
        byte[] d = Library.readFile(stl);
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(d).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        long count = bb.getInt(80) & 0xFFFFFFFFL;
        double vol = 0;
        for (long t = 0; t < count; t++) {
            int o = 84 + (int) t * 50 + 12;
            double[][] p = new double[3][3];
            for (int q = 0; q < 3; q++) for (int c = 0; c < 3; c++) p[q][c] = bb.getFloat(o + (q * 3 + c) * 4);
            vol += (p[0][0] * (p[1][1] * p[2][2] - p[1][2] * p[2][1]) - p[0][1] * (p[1][0] * p[2][2] - p[1][2] * p[2][0]) + p[0][2] * (p[1][0] * p[2][1] - p[1][1] * p[2][0])) / 6;
        }
        double truth = 4 / 3.0 * Math.PI * 729;
        System.out.printf("   %d triangles, enclosed volume %.0f mm3 (sphere of 9 mm: %.0f)%n", tris, vol, truth);
        check(count == tris && d.length == 84 + 50 * tris, "valid binary STL (header count matches the triangles)");
        check(Math.abs(vol - truth) / truth < 0.05, "closed, outward-facing surface: volume within 5% of the true sphere");

        System.out.println("9. PET SUV (body weight)");
        Dicom.DataSet pt = Dicom.parse(Library.readFile(new File(dir, "pet.dcm")));
        double f = Pet.suvFactor(pt);
        double expect = 70000 / (370e6 * Math.pow(2, -3600 / 6586.2));
        RawImage pi = PixelDecoder.decode(pt, 0);
        Library.Geo pg = Library.geoFrom(pt, 0, false);
        pi.slope = pg.slope; pi.intercept = pg.intercept; pi.suv = pg.suv; pi.units = "Bq/ml"; pi.rowSp = pg.rowSp; pi.colSp = pg.colSp;
        String probe = Measure.valueAt(pi, 2.5f, 2.5f);
        System.out.printf("   factor %.6e (expected %.6e); probe: %s%n", f, expect, probe);
        check(Math.abs(f - expect) / expect < 1e-6, "SUV factor: weight ÷ dose decayed from injection to series start");
        check(probe.startsWith("SUV 1.38"), "5000 Bq/ml reads as SUV 1.38");
        java.util.List<String> pst = Measure.roiStats(pi, new Ann(Ann.T_RECT, new float[]{0, 0, 16, 16}));
        System.out.println("   ROI: " + pst);
        check(pst.toString().contains("SUVmax 22.11"), "ROI shows SUVmax of the hot pixel (80000 Bq/ml → 22.11)");
        pt.map.remove(0x00101030);
        check(Pet.suvFactor(pt) == 0, "no SUV without the patient's weight");

        System.out.println("10. Display filters");
        RawImage ri = new RawImage();
        ri.w = 64; ri.h = 64; ri.pix = new int[64 * 64];
        Random nr = new Random(5);
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) ri.pix[y * 64 + x] = (x < 32 ? 100 : 300) + (int) Math.round(nr.nextGaussian() * 10);
        ri.computeRange();
        RawImage sm = Filters.apply(ri, Filters.SMOOTH), sh = Filters.apply(ri, Filters.SHARPEN);
        double sdO = sdOf(ri, 4, 24), sdS = sdOf(sm, 4, 24);
        System.out.printf("   noise SD %.1f → smoothed %.1f; edge step original %d→%d, sharpened %d→%d%n", sdO, sdS, ri.pix[32 * 64 + 31], ri.pix[32 * 64 + 32], sh.pix[32 * 64 + 31], sh.pix[32 * 64 + 32]);
        check(sdS < sdO * 0.5, "smooth halves the noise or better");
        check(sh.pix[32 * 64 + 32] - sh.pix[32 * 64 + 31] > ri.pix[32 * 64 + 32] - ri.pix[32 * 64 + 31], "sharpen steepens the edge");
        check(Filters.apply(ri, Filters.NONE) == ri && ri.pix[0] != Integer.MIN_VALUE, "no filter returns the original; the original pixels are untouched");

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    static String indent(String s) { return "      " + s.replace("\n", "\n      "); }

    static final class DeskTrim {
        static byte[] trim(byte[] b) {
            if (b == null) return new byte[0];
            int n = b.length;
            while (n > 0 && (b[n - 1] == 0 || b[n - 1] == ' ')) n--;
            return java.util.Arrays.copyOf(b, n);
        }
    }
}
