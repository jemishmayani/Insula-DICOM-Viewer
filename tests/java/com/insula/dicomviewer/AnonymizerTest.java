/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.insula.dicomviewer;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * De-identification (PS3.15 Annex E): builds files full of identifiers in every encoding the app reads (Explicit and
 * Implicit VR, big endian, deflated, nested and unknown sequences, private and overlay groups), exports them, and
 * checks that no identifier is left anywhere in the bytes, that UIDs are replaced consistently across the files of one
 * export, that dates keep their intervals, that pixels are unchanged (except around ultrasound scan regions), and that
 * Insula's own 3D state block and study-set measurements still point at the right images.
 */
public class AnonymizerTest {
    static int fails = 0;
    static final Charset L1 = Charset.forName("ISO-8859-1");

    static void check(String what, boolean ok, String detail) {
        System.out.println((ok ? "   PASS " : "   FAIL ") + what + (detail == null || detail.isEmpty() ? "" : "  (" + detail + ")"));
        if (!ok) fails++;
    }

    // Identifiers put into the test files. None of these may appear anywhere in an exported file.
    static final String[] SECRETS = {"SMITH", "JOHN", "DOE^JANE", "MRN123456", "OTHERID42", "ACC987654", "Elsewhere", "CTSTATION7", "SN-445566",
            "STU77", "GEMS_SECRET", "19700412", "20240102", "20240105", "1.2.3.999.", "REQ-PROC-55", "Baker Street", "OPERATOR^ANN",
            "said the patient", "ovl-comment", "secret-aet", "http://pacs.hospital", "PLACER-1", "TOPSECRET-VRT"};

    static final String STUDY = "1.2.3.999.1", SERIES = "1.2.3.999.1.2", SOP1 = "1.2.3.999.1.2.3", SOP2 = "1.2.3.999.1.2.4", SOP3 = "1.2.3.999.1.2.5",
            SOP4 = "1.2.3.999.1.2.6", FOR = "1.2.3.999.7", CT = "1.2.840.10008.5.1.4.1.1.2", US = "1.2.840.10008.5.1.4.1.1.6.1";

    /** A small encoder for test files in any of the transfer syntaxes. */
    static final class B {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        final boolean ex, big;
        B(boolean ex, boolean big) { this.ex = ex; this.big = big; }
        void u16(int v) { if (big) { o.write(v >> 8); o.write(v); } else { o.write(v); o.write(v >> 8); } }
        void u32(int v) { if (big) { o.write(v >>> 24); o.write(v >>> 16); o.write(v >>> 8); o.write(v); } else { o.write(v); o.write(v >>> 8); o.write(v >>> 16); o.write(v >>> 24); } }
        B el(int tag, String vr, byte[] v) {
            u16(tag >>> 16); u16(tag & 0xFFFF);
            if (ex) {
                o.write(vr.charAt(0)); o.write(vr.charAt(1));
                if (Dicom.Parser.longVR(vr)) { o.write(0); o.write(0); u32(v.length); } else u16(v.length);
            } else u32(v.length);
            o.write(v, 0, v.length);
            return this;
        }
        B s(int tag, String vr, String v) {
            byte[] b = v.getBytes(L1);
            if ((b.length & 1) == 1) { b = Arrays.copyOf(b, b.length + 1); b[b.length - 1] = vr.equals("UI") ? 0 : (byte) ' '; }
            return el(tag, vr, b);
        }
        B us(int tag, int v) { byte[] b = big ? new byte[]{(byte) (v >> 8), (byte) v} : new byte[]{(byte) v, (byte) (v >> 8)}; return el(tag, "US", b); }
        B ul(int tag, int v) { B t = new B(ex, big); t.u32(v); return el(tag, "UL", t.o.toByteArray()); }
        /** A sequence of defined length, each item of defined length. */
        B sq(int tag, B... items) {
            B t = new B(ex, big);
            for (B it : items) { byte[] d = it.o.toByteArray(); t.u16(0xFFFE); t.u16(0xE000); t.u32(d.length); t.o.write(d, 0, d.length); }
            return el(tag, "SQ", t.o.toByteArray());
        }
        byte[] bytes() { return o.toByteArray(); }
    }

    static B item(boolean ex, boolean big) { return new B(ex, big); }

    static byte[] part10(String ts, String cls, String sop, byte[] dataset, boolean deflate) {
        B m = new B(true, false);
        m.el(0x00020001, "OB", new byte[]{0, 1}).s(0x00020002, "UI", cls).s(0x00020003, "UI", sop).s(0x00020010, "UI", ts)
                .s(0x00020012, "UI", "1.2.3.4").s(0x00020016, "AE", "secret-aet");
        byte[] mb = m.bytes();
        B h = new B(true, false);
        h.ul(0x00020000, mb.length);
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(new byte[128], 0, 128);
        f.write('D'); f.write('I'); f.write('C'); f.write('M');
        byte[] hb = h.bytes();
        f.write(hb, 0, hb.length);
        f.write(mb, 0, mb.length);
        if (deflate) {
            Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
            d.setInput(dataset);
            d.finish();
            byte[] buf = new byte[dataset.length + 1024];
            int n = d.deflate(buf);
            d.end();
            f.write(buf, 0, n);
        } else f.write(dataset, 0, dataset.length);
        return f.toByteArray();
    }

    /** A CT image with identifiers everywhere. */
    static byte[] ct(boolean ex, boolean big, String sop, String contentDate, byte[] pixels) {
        B d = new B(ex, big);
        d.s(0x00080005, "CS", "ISO_IR 100").s(0x00080008, "CS", "ORIGINAL\\PRIMARY\\AXIAL").s(0x00080012, "DA", contentDate)
                .s(0x00080016, "UI", CT).s(0x00080018, "UI", sop).s(0x00080020, "DA", "20240102").s(0x00080021, "DA", "20240102")
                .s(0x00080023, "DA", contentDate).s(0x0008002A, "DT", "20240102101530.000000").s(0x00080030, "TM", "101530")
                .s(0x00080050, "SH", "ACC987654").s(0x00080060, "CS", "CT").s(0x00080070, "LO", "Acme").s(0x00080080, "LO", "St Elsewhere Hospital")
                .s(0x00080081, "ST", "1 Baker Street").s(0x00080090, "PN", "DOE^JANE").s(0x00081010, "SH", "CTSTATION7")
                .s(0x00081030, "LO", "CT HEAD WO").s(0x0008103E, "LO", "AXIAL SMITH 2.5mm").s(0x00081070, "PN", "OPERATOR^ANN")
                .sq(0x00081140, item(ex, big).s(0x00081150, "UI", CT).s(0x00081155, "UI", SOP4))
                .s(0x00081190, "UR", "http://pacs.hospital/wado")
                .s(0x00100010, "PN", "SMITH^JOHN").s(0x00100020, "LO", "MRN123456").s(0x00100030, "DA", "19700412").s(0x00100040, "CS", "M")
                .sq(0x00101002, item(ex, big).s(0x00100020, "LO", "OTHERID42")).s(0x00101010, "AS", "054Y").s(0x00101030, "DS", "80")
                .s(0x00104000, "LT", "said the patient").s(0x00181000, "LO", "SN-445566").s(0x00181030, "LO", "Brain routine")
                .s(0x0020000D, "UI", STUDY).s(0x0020000E, "UI", SERIES).s(0x00200010, "SH", "STU77").s(0x00200013, "IS", "1")
                .s(0x00200052, "UI", FOR).s(0x00204000, "LT", "Mr SMITH, MRN123456")
                .us(0x00280002, 1).s(0x00280004, "CS", "MONOCHROME2").us(0x00280010, 4).us(0x00280011, 4)
                .us(0x00280100, 16).us(0x00280101, 12).us(0x00280102, 11).us(0x00280103, 0).s(0x00280301, "CS", "NO")
                .sq(0x00400275, item(ex, big).s(0x00401001, "SH", "REQ-PROC-55").s(0x00402016, "LO", "PLACER-1"))
                .us(0x60000010, 4).us(0x60000011, 4).el(0x60003000, "OW", new byte[]{1, 0}).s(0x60004000, "LT", "ovl-comment")
                .s(0x00090010, "LO", "GEMS_SECRET").s(0x00091001, "LO", "SMITH JOHN");
        return d.bytes();   // not in tag order: sorted() puts it in order and adds the pixel data
    }

    public static void main(String[] a) throws Exception {
        System.out.println("De-identified export (PS3.15 Annex E)");
        File work = new File(System.getProperty("work", "tests/.work"), "anon");
        work.mkdirs();
        byte[] px = new byte[32];
        for (int i = 0; i < px.length; i++) px[i] = (byte) (i * 7);

        List<byte[]> in = new ArrayList<>();
        in.add(part10(Dicom.TS_EXPLICIT_LE, CT, SOP1, sorted(ct(true, false, SOP1, "20240102", px), true, false, px), false));
        in.add(part10(Dicom.TS_IMPLICIT, CT, SOP2, implicitExtras(SOP2, px), false));
        in.add(part10(Dicom.TS_EXPLICIT_BE, CT, SOP3, sorted(ct(true, true, SOP3, "20240105", px), true, true, px), false));
        in.add(part10(Dicom.TS_DEFLATED, CT, SOP4, sorted(ct(true, false, SOP4, "20240105", px), true, false, px), true));

        Anonymizer.Session s = new Anonymizer.Session();
        List<byte[]> out = new ArrayList<>();
        for (byte[] f : in) out.add(s.apply(f));
        String[] names = {"Explicit VR LE", "Implicit VR LE (unknown sequences and tags)", "Explicit VR big endian", "Deflated"};

        String study = null, series = null, frame = null;
        for (int i = 0; i < out.size(); i++) {
            byte[] o = out.get(i);
            List<String> left = leftovers(o);
            check(names[i] + ": no identifier left anywhere in the file", left.isEmpty(), left.toString());
            Dicom.DataSet d = Dicom.parse(o);
            check(names[i] + ": reads back as DICOM", d.looksValid() && d.getString(0x00080016).equals(CT), d.transferSyntax);
            check(names[i] + ": dummy patient name and ID", d.str(0x00100010).equals("ANONYMOUS") && d.str(0x00100020).equals("ANON"), d.str(0x00100010) + " " + d.str(0x00100020));
            check(names[i] + ": de-identification recorded", d.str(0x00120062).equals("YES") && d.item(0x00120064, 0) != null
                    && d.item(0x00120064, 0).str(0x00080100).equals("113100") && d.str(0x00280303).equals("MODIFIED"), d.str(0x00120063));
            check(names[i] + ": file meta matches the new SOP Instance UID", d.str(0x00020003).equals(d.str(0x00080018)) && d.str(0x00080018).startsWith("2.25."), d.str(0x00020003));
            if (i == 0) { study = d.str(0x0020000D); series = d.str(0x0020000E); frame = d.str(0x00200052); }
            else check(names[i] + ": same new study, series, and frame of reference UIDs as the other files",
                    d.str(0x0020000D).equals(study) && d.str(0x0020000E).equals(series) && d.str(0x00200052).equals(frame), d.str(0x0020000D));
            byte[] pix = pixels(d);
            check(names[i] + ": pixel data unchanged", Arrays.equals(pix, i == 2 ? swap16(px) : px), pix == null ? "missing" : pix.length + " bytes");
        }
        Dicom.DataSet d1 = Dicom.parse(out.get(0)), d2 = Dicom.parse(out.get(1)), d3 = Dicom.parse(out.get(2)), d4 = Dicom.parse(out.get(3));
        check("transfer syntaxes kept (deflated re-encoded as Explicit VR LE)", d1.transferSyntax.equals(Dicom.TS_EXPLICIT_LE) && d2.transferSyntax.equals(Dicom.TS_IMPLICIT)
                && d3.transferSyntax.equals(Dicom.TS_EXPLICIT_BE) && d4.transferSyntax.equals(Dicom.TS_EXPLICIT_LE), d4.transferSyntax);
        check("a reference to another image follows that image's new UID", d1.item(0x00081140, 0).str(0x00081155).equals(d4.str(0x00080018))
                && d1.item(0x00081140, 0).str(0x00081150).equals(CT), d1.item(0x00081140, 0).str(0x00081155));
        check("a reference inside an unknown sequence (Implicit VR) is remapped too", hasUidOf(out.get(1), s.uid(SOP1)), "");
        int gap = days(d4.str(0x00080023)) - days(d1.str(0x00080023));
        check("dates shifted, and the 3-day interval between images kept", gap == 3 && !d1.str(0x00080020).isEmpty(), d1.str(0x00080020) + " .. " + d4.str(0x00080023));
        check("times kept and date-times shifted with their time of day", d1.str(0x00080030).equals("101530") && d1.str(0x0008002A).endsWith("101530.000000"), d1.str(0x0008002A));
        check("birth date emptied, age, sex and weight kept", d1.str(0x00100030).isEmpty() && d1.has(0x00100030) && d1.str(0x00101010).equals("054Y")
                && d1.str(0x00100040).equals("M") && d1.str(0x00101030).equals("80"), "");
        check("clean study description and protocol kept, series description with the name removed",
                d1.str(0x00081030).equals("CT HEAD WO") && d1.str(0x00181030).equals("Brain routine") && !d1.has(0x0008103E), d1.str(0x0008103E));
        check("accession number and study ID emptied, private, overlay and comment elements gone", d1.has(0x00080050) && d1.str(0x00080050).isEmpty()
                && d1.str(0x00200010).isEmpty() && !d1.has(0x00090010) && !d1.has(0x60003000) && !d1.has(0x00204000) && !d1.has(0x00400275), "");
        check("Burned In Annotation kept for the burned-in warning", d1.str(0x00280301).equals("NO"), "");

        // A second export gets different UIDs and a different date offset
        Anonymizer.Session s2 = new Anonymizer.Session();
        Dicom.DataSet e1 = Dicom.parse(s2.apply(in.get(0)));
        check("a new export gets new UIDs (exports can't be linked by UID)", !e1.str(0x0020000D).equals(study), "");

        // Second patient in the same export gets their own pseudonym
        byte[] other = part10(Dicom.TS_EXPLICIT_LE, CT, "1.2.3.999.9.9", sorted(ct(true, false, "1.2.3.999.9.9", "20240102", px), true, false, px), false);
        other = replace(other, "SMITH^JOHN", "SMYTH^JOAN");
        other = replace(other, "MRN123456", "MRN654321");
        Dicom.DataSet op = Dicom.parse(s.apply(other));
        check("another patient in the same export gets another pseudonym", op.str(0x00100010).equals("ANONYMOUS^2") && op.str(0x00100020).equals("ANON2"), op.str(0x00100010));

        // Strict options: the Basic Profile with no options
        Anonymizer.Options strict = new Anonymizer.Options();
        strict.shiftDates = false; strict.keepPatientCharacteristics = false; strict.keepDescriptions = false;
        Anonymizer.Session st = new Anonymizer.Session(strict);
        Dicom.DataSet sd = Dicom.parse(st.apply(in.get(0)));
        check("without options: dates and times emptied", sd.str(0x00080020).isEmpty() && sd.str(0x00080030).isEmpty() && sd.str(0x0008002A).isEmpty() && sd.str(0x00280303).equals("REMOVED"), "");
        check("without options: age and weight removed, sex emptied, descriptions removed", !sd.has(0x00101010) && !sd.has(0x00101030) && sd.str(0x00100040).isEmpty()
                && !sd.has(0x00081030) && !sd.has(0x00181030), "");
        check("without options: only the Basic Profile code is recorded", sd.get(0x00120064).items.size() == 1, "");

        // Ultrasound: the area outside the scan region is blacked out
        int W = 20, H = 16;
        byte[] usPx = new byte[W * H * 3];
        Arrays.fill(usPx, (byte) 200);
        byte[] usIn = part10(Dicom.TS_EXPLICIT_LE, US, "1.2.3.999.5.1", ultrasound(W, H, usPx), false);
        Anonymizer.Session su = new Anonymizer.Session();
        Dicom.DataSet ud = Dicom.parse(su.apply(usIn));
        byte[] up = pixels(ud);
        boolean inside = true, outside = true;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) for (int c = 0; c < 3; c++) {
            int v = up[(y * W + x) * 3 + c] & 255;
            boolean inReg = x >= 4 && x <= 15 && y >= 3 && y <= 12;
            if (inReg && v != 200) inside = false;
            if (!inReg && v != 0) outside = false;
        }
        check("ultrasound: text area outside the scan region blacked out", outside && su.ultrasoundCleaned == 1, "");
        check("ultrasound: the scan region itself unchanged", inside, "");
        check("ultrasound: recorded in the de-identification method", ud.str(0x00120063).contains("Ultrasound"), ud.str(0x00120063));

        // Insula's 3D state block: kept, with its series reference and time stamp de-identified
        long created = 1700000000000L;
        byte[] vrt = part10(Dicom.TS_EXPLICIT_LE, VrtStore.RAW_DATA, "1.2.3.999.6.1", vrtState(created), false);
        Anonymizer.Session sv = new Anonymizer.Session();
        byte[] vo = sv.apply(vrt);
        Dicom.DataSet vd = Dicom.parse(vo);
        JSONObject js = new JSONObject(new String(VrtStore.element(vd, VrtStore.T_JSON), "UTF-8").trim());
        check("3D state: settings and name kept", js.optString("name").equals("Skull hidden") && VrtStore.CREATOR.equals(vd.str(VrtStore.T_CREATOR).trim()), js.toString());
        check("3D state: series reference follows the new series UID", js.optString("series").equals(sv.uid(SERIES)) && vd.str(VrtStore.T_REF).trim().equals(sv.uid(SERIES)), vd.str(VrtStore.T_REF));
        check("3D state: time stamp moved like the dates", js.optLong("created") == sv.shiftMillis(created) && js.optLong("created") != created, "");
        check("3D state: states series UID still derived from the new study UID", vd.str(0x0020000E).equals(VrtStore.derivedUid(sv.uid(STUDY) + "|insula-vrt-states")), vd.str(0x0020000E));
        check("3D state: other private data in the same file removed", !new String(vo, L1).contains("TOPSECRET-VRT"), "");

        // Study-set manifest keys follow the new SOP UIDs
        check("study-set measurement keys follow the new SOP UIDs", Backup.remapKey(SOP1 + "#0", s).equals(s.uid(SOP1) + "#0") && s.uid(SOP1).equals(d1.str(0x00080018)), "");

        // The ZIP export end to end
        List<File> files = new ArrayList<>();
        for (int i = 0; i < in.size(); i++) { File f = new File(work, "in" + i + ".dcm"); FileOutputStream fo = new FileOutputStream(f); fo.write(in.get(i)); fo.close(); files.add(f); }
        File junk = new File(work, "notdicom.txt");
        FileOutputStream jo = new FileOutputStream(junk); jo.write("SMITH JOHN".getBytes(L1)); jo.close();
        files.add(junk);
        File zip = new File(work, "anon.zip");
        boolean[] warn = {false};
        int n = Anonymizer.writeZip(files, zip, warn, null);
        ZipInputStream zi = new ZipInputStream(new java.io.FileInputStream(zip));
        int entries = 0, clean = 0;
        java.util.Set<String> studies = new java.util.HashSet<>();
        for (ZipEntry ze; (ze = zi.getNextEntry()) != null; ) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int k; (k = zi.read(buf)) > 0; ) bo.write(buf, 0, k);
            entries++;
            if (leftovers(bo.toByteArray()).isEmpty()) clean++;
            studies.add(Dicom.parse(bo.toByteArray()).str(0x0020000D));
        }
        zi.close();
        check("ZIP export: every DICOM file written and clean, the non-DICOM file skipped", n == 4 && entries == 4 && clean == 4, n + " written, " + clean + " clean");
        check("ZIP export: all files share one new study UID", studies.size() == 1 && !studies.contains(STUDY), studies.toString());

        // A file that declares burned-in text still raises the warning
        byte[] burned = replaceBurned(in.get(0));
        Anonymizer.Session sb = new Anonymizer.Session();
        sb.apply(burned);
        check("Burned In Annotation = YES is counted for the warning", sb.burnedIn == 1, "");

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    /** Re-encodes a data set with its elements in tag order (the CT builder adds the private group last). */
    static byte[] sorted(byte[] ds, boolean ex, boolean big, byte[] px) throws Exception {
        String ts = !ex ? Dicom.TS_IMPLICIT : big ? Dicom.TS_EXPLICIT_BE : Dicom.TS_EXPLICIT_LE;
        byte[] f = part10(ts, CT, "1", ds, false);
        Dicom.DataSet d = Dicom.parse(f);
        List<Dicom.Element> els = new ArrayList<>(d.map.values());
        java.util.Collections.sort(els, new java.util.Comparator<Dicom.Element>() {
            public int compare(Dicom.Element x, Dicom.Element y) { return Long.compare(x.tag & 0xFFFFFFFFL, y.tag & 0xFFFFFFFFL); }
        });
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (Dicom.Element e : els) {
            if ((e.tag >>> 16) == 2) continue;
            o.write(f, e.headerOffset, e.offset + e.length - e.headerOffset);
        }
        B p = new B(ex, big);
        p.el(Dicom.PIXEL_DATA, "OW", big ? swap16(px) : px);
        byte[] pb = p.bytes();
        o.write(pb, 0, pb.length);
        return o.toByteArray();
    }

    /** An Implicit VR file whose sequences and some attributes the app's dictionary doesn't know. */
    static byte[] implicitExtras(String sop, byte[] px) throws Exception {
        B d = new B(false, false);
        d.s(0x00080016, "UI", CT).s(0x00080018, "UI", sop).s(0x00080020, "DA", "20240102").s(0x00080050, "SH", "ACC987654")
                .s(0x00080060, "CS", "CT").s(0x00080090, "PN", "DOE^JANE")
                .sq(0x00089121, item(false, false).s(0x00081150, "UI", CT).s(0x00081155, "UI", SOP1))   // Referenced Raw Data Sequence: not in the dictionary
                .s(0x00100010, "PN", "SMITH^JOHN").s(0x00100020, "LO", "MRN123456")
                .sq(0x00101002, item(false, false).s(0x00100020, "LO", "OTHERID42"))
                .s(0x00101040, "LO", "1 Baker Street").s(0x00181012, "DA", "20240105")          // Date of Secondary Capture: not in the dictionary
                .s(0x0020000D, "UI", STUDY).s(0x0020000E, "UI", SERIES).s(0x00200052, "UI", FOR)
                .s(0x00200200, "UI", "1.2.3.999.8.8")                                                // Synchronization Frame of Reference UID: not in the dictionary
                .us(0x00280002, 1).s(0x00280004, "CS", "MONOCHROME2").us(0x00280010, 4).us(0x00280011, 4)
                .us(0x00280100, 16).us(0x00280101, 12).us(0x00280102, 11).us(0x00280103, 0)
                .sq(0x00400555, item(false, false).s(0x0040A160, "UT", "said the patient"))
                .el(Dicom.PIXEL_DATA, "OW", px);
        return d.bytes();
    }

    static byte[] ultrasound(int w, int h, byte[] px) {
        B d = new B(true, false);
        d.s(0x00080016, "UI", US).s(0x00080018, "UI", "1.2.3.999.5.1").s(0x00080060, "CS", "US")
                .sq(0x00186011, item(true, false).ul(0x00186018, 4).ul(0x0018601A, 3).ul(0x0018601C, 15).ul(0x0018601E, 12))
                .s(0x0020000D, "UI", STUDY).s(0x0020000E, "UI", "1.2.3.999.5")
                .us(0x00280002, 3).s(0x00280004, "CS", "RGB").us(0x00280006, 0).us(0x00280010, h).us(0x00280011, w)
                .us(0x00280100, 8).us(0x00280101, 8).us(0x00280102, 7).us(0x00280103, 0)
                .el(Dicom.PIXEL_DATA, "OB", px);
        return d.bytes();
    }

    static byte[] vrtState(long created) throws Exception {
        JSONObject j = new JSONObject();
        j.put("name", "Skull hidden"); j.put("series", SERIES); j.put("created", created);
        B d = new B(true, false);
        d.s(0x00080016, "UI", VrtStore.RAW_DATA).s(0x00080018, "UI", "1.2.3.999.6.1")
                .s(0x00100010, "PN", "SMITH^JOHN")
                .s(0x0020000D, "UI", STUDY).s(0x0020000E, "UI", VrtStore.derivedUid(STUDY + "|insula-vrt-states"))
                .s(0x00710010, "LO", VrtStore.CREATOR).s(0x00710011, "LO", "OTHER_VENDOR")
                .el(VrtStore.T_JSON, "OB", pad(j.toString().getBytes("UTF-8")))
                .s(VrtStore.T_REF, "LO", SERIES)
                .s(0x00711101, "LO", "TOPSECRET-VRT");
        return d.bytes();
    }

    static byte[] pad(byte[] b) { return (b.length & 1) == 0 ? b : Arrays.copyOf(b, b.length + 1); }

    static List<String> leftovers(byte[] f) {
        String s = new String(f, L1);
        List<String> l = new ArrayList<>();
        for (String x : SECRETS) if (s.contains(x)) l.add(x);
        return l;
    }

    static boolean hasUidOf(byte[] f, String uid) { return new String(f, L1).contains(uid); }

    static byte[] pixels(Dicom.DataSet d) {
        Dicom.Element e = d.get(Dicom.PIXEL_DATA);
        return e == null ? null : Arrays.copyOfRange(d.buf, e.offset, e.offset + e.length);
    }

    static byte[] swap16(byte[] p) {
        byte[] r = new byte[p.length];
        for (int i = 0; i + 1 < p.length; i += 2) { r[i] = p[i + 1]; r[i + 1] = p[i]; }
        return r;
    }

    static int days(String da) {
        java.util.GregorianCalendar c = new java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(Integer.parseInt(da.substring(0, 4)), Integer.parseInt(da.substring(4, 6)) - 1, Integer.parseInt(da.substring(6, 8)));
        return (int) (c.getTimeInMillis() / 86400000L);
    }

    /** Same-length text replacement in a file's bytes (for test variants). */
    static byte[] replace(byte[] f, String a, String b) { return new String(f, L1).replace(a, b).getBytes(L1); }

    /** The CT file with Burned In Annotation set to YES (re-encoded: same structure, value length changes from 2 to 4). */
    static byte[] replaceBurned(byte[] f) {
        for (int i = 0; i + 10 < f.length; i++)
            if ((f[i] & 255) == 0x28 && f[i + 1] == 0 && f[i + 2] == 0x01 && f[i + 3] == 0x03 && f[i + 4] == 'C' && f[i + 5] == 'S' && f[i + 6] == 2) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                o.write(f, 0, i + 6);
                o.write(4); o.write(0);
                o.write('Y'); o.write('E'); o.write('S'); o.write(' ');
                o.write(f, i + 10, f.length - i - 10);
                return o.toByteArray();
            }
        return f;
    }
}
