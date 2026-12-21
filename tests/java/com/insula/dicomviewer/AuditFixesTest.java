// Insula DICOM Viewer
// Copyright (C) 2026 Jemish Mayani
// SPDX-License-Identifier: GPL-3.0-or-later
package com.insula.dicomviewer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks for the fixes from the December 2026 audit: damaged and hostile files, incomplete images, detector-plane
 * lengths, unevenly spaced and repeated slices, anonymization of Implicit VR files, fusion frames of reference,
 * ultrasound panes, PET timing, grouping without UIDs, settings files, the transfer log and size limits.
 * Run with -Dwork=<folder>; -Dcharsets=<pydicom charset_files> adds the character set checks.
 */
public class AuditFixesTest {
    static int f;
    static void check(String what, boolean ok, String detail) { if (!ok) f++; System.out.println((ok ? "PASS " : "FAIL ") + what + (detail == null || detail.isEmpty() ? "" : "  " + detail)); }

    // ---------------- a small DICOM writer for test files ----------------
    static final class W {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        final boolean implicit;
        W(boolean implicit) { this.implicit = implicit; }
        void u16(int v) { b.write(v & 255); b.write((v >> 8) & 255); }
        void u32(long v) { u16((int) (v & 0xFFFF)); u16((int) ((v >> 16) & 0xFFFF)); }
        W el(int tag, String vr, byte[] v) {
            if ((v.length & 1) == 1 && v.length != 0xFFFFFFFF) { byte[] p = new byte[v.length + 1]; System.arraycopy(v, 0, p, 0, v.length); p[v.length] = (byte) (vr.equals("UI") || vr.equals("OB") ? 0 : ' '); v = p; }
            u16(tag >>> 16); u16(tag & 0xFFFF);
            if (implicit) u32(v.length);
            else {
                b.write(vr.charAt(0)); b.write(vr.charAt(1));
                if (vr.equals("OB") || vr.equals("OW") || vr.equals("SQ") || vr.equals("UN") || vr.equals("UT")) { u16(0); u32(v.length); } else u16(v.length);
            }
            b.write(v, 0, v.length);
            return this;
        }
        W s(int tag, String vr, String v) { return el(tag, vr, v.getBytes(StandardCharsets.ISO_8859_1)); }
        W us(int tag, int v) { return el(tag, "US", new byte[]{(byte) v, (byte) (v >> 8)}); }
        byte[] file(String sop, String ts) {
            ByteArrayOutputStream meta = new ByteArrayOutputStream();
            W m = new W(false);
            m.s(0x00020002, "UI", "1.2.840.10008.5.1.4.1.1.2").s(0x00020003, "UI", sop).s(0x00020010, "UI", ts);
            byte[] mb = m.b.toByteArray();
            W g = new W(false);
            g.el(0x00020000, "UL", new byte[]{(byte) mb.length, (byte) (mb.length >> 8), 0, 0});
            meta.write(new byte[128], 0, 128);
            meta.write('D'); meta.write('I'); meta.write('C'); meta.write('M');
            byte[] gb = g.b.toByteArray();
            meta.write(gb, 0, gb.length);
            meta.write(mb, 0, mb.length);
            byte[] d = b.toByteArray();
            meta.write(d, 0, d.length);
            return meta.toByteArray();
        }
    }

    static final String EXPL = "1.2.840.10008.1.2.1", IMPL = "1.2.840.10008.1.2";

    /** One 8 × 8 CT slice at z, 16-bit, every pixel = value. */
    static byte[] ct(String study, String series, String sop, double z, int inst, int value, String patient, String frame) {
        W w = new W(false);
        w.s(0x00080016, "UI", "1.2.840.10008.5.1.4.1.1.2").s(0x00080018, "UI", sop).s(0x00080020, "DA", "20240101").s(0x00080060, "CS", "CT")
                .s(0x00100010, "PN", patient).s(0x00100020, "LO", patient + "-ID").s(0x0020000D, "UI", study).s(0x0020000E, "UI", series)
                .s(0x00200011, "IS", "1").s(0x00200013, "IS", String.valueOf(inst))
                .s(0x00200032, "DS", "0\\0\\" + z).s(0x00200037, "DS", "1\\0\\0\\0\\1\\0").s(0x00200052, "UI", frame)
                .us(0x00280002, 1).s(0x00280004, "CS", "MONOCHROME2").us(0x00280010, 8).us(0x00280011, 8)
                .s(0x00280030, "DS", "1\\1").us(0x00280100, 16).us(0x00280101, 16).us(0x00280102, 15).us(0x00280103, 1);
        byte[] px = new byte[128];
        for (int i = 0; i < 64; i++) { px[2 * i] = (byte) value; px[2 * i + 1] = (byte) (value >> 8); }
        w.el(0x7FE00010, "OW", px);
        return w.file(sop, EXPL);
    }

    public static void main(String[] a) throws Exception {
        File work = new File(System.getProperty("work", System.getProperty("java.io.tmpdir")), "auditfixes");
        Library.deleteTree(work);
        work.mkdirs();
        Library.init(new File(work, "files"), new File(work, "cache"));

        hostileFiles();
        images();
        volumes();
        anonymizer();
        grouping();
        storage(work);
        String cs = System.getProperty("charsets");
        if (cs != null) charsets(new File(cs));
        System.out.println(f == 0 ? "ALL PASSED" : f + " FAILED");
        System.exit(f == 0 ? 0 : 1);
    }

    // ---------------- damaged and hostile files ----------------
    static void hostileFiles() throws Exception {
        // 5,000 nested sequences of undefined length
        W w = new W(false);
        w.s(0x00080018, "UI", "1.2.3.4");
        ByteArrayOutputStream deep = new ByteArrayOutputStream();
        byte[] open = {0x08, 0x00, 0x15, 0x11, 'S', 'Q', 0, 0, -1, -1, -1, -1, -2, -1, 0x00, (byte) 0xE0, -1, -1, -1, -1};
        for (int i = 0; i < 5000; i++) deep.write(open, 0, open.length);
        w.b.write(deep.toByteArray(), 0, deep.size());
        String err = null;
        try { Dicom.parse(w.file("1.2.3.4", EXPL)); } catch (Throwable t) { err = t.getClass().getSimpleName(); }
        check("5,000 nested sequences: parsed without a stack overflow", err == null, err);

        // an element length that overflows a 32-bit position
        W o = new W(false);
        o.s(0x00080018, "UI", "1.2.3.5");
        o.u16(0x0008); o.u16(0x1030); o.b.write('U'); o.b.write('T'); o.u16(0); o.u32(0x7FFFFFF0L);
        err = null;
        try { Dicom.parse(o.file("1.2.3.5", EXPL)); } catch (Throwable t) { err = t.toString(); }
        check("length near 2 GB: no out-of-bounds error", err == null, err);

        // rows × columns far too large
        W h = new W(false);
        h.us(0x00280010, 65535).us(0x00280011, 65535).us(0x00280100, 16).us(0x00280101, 16).us(0x00280002, 1).s(0x00280004, "CS", "MONOCHROME2");
        h.el(0x7FE00010, "OW", new byte[16]);
        err = null;
        try { PixelDecoder.decode(Dicom.parse(h.file("1.2.3.6", EXPL)), 0); } catch (Throwable t) { err = t.getClass().getSimpleName() + ": " + t.getMessage(); }
        check("65535 × 65535 image: refused before allocating", err != null && err.startsWith("Exception") && err.contains("too large"), err);

        // a deflate bomb: 2 GB of zeros
        java.util.zip.Deflater d = new java.util.zip.Deflater(9, true);
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        byte[] zeros = new byte[1 << 20], out = new byte[1 << 16];
        for (int i = 0; i < 1100; i++) { d.setInput(zeros); while (!d.needsInput()) { int n = d.deflate(out); z.write(out, 0, n); } }
        d.finish();
        while (!d.finished()) { int n = d.deflate(out); z.write(out, 0, n); }
        W bomb = new W(false);
        byte[] head = bomb.file("1.2.3.7", Dicom.TS_DEFLATED);
        byte[] all = new byte[head.length + z.size()];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(z.toByteArray(), 0, all, head.length, z.size());
        err = null;
        try { Dicom.parse(all); } catch (Throwable t) { err = t.getClass().getSimpleName() + ": " + t.getMessage(); }
        check("deflate bomb (" + (z.size() >> 10) + " KB expanding to 1.1 GB): refused, no out-of-memory", err != null && err.contains("expands to more than"), err);

        check("size-capped read stops at the limit", Library.readAll(new java.io.ByteArrayInputStream(new byte[2000]), 1000) == null
                && Library.readAll(new java.io.ByteArrayInputStream(new byte[900]), 1000).length == 900, "");
        check("full PS3.6 dictionary: Physical Delta X is FD, Echo Number IS, Acquisition DateTime DT",
                "FD".equals(Dicom.Dict.vr(0x0018602C)) && "IS".equals(Dicom.Dict.vr(0x00180086)) && "DT".equals(Dicom.Dict.vr(0x0008002A)), "");
    }

    // ---------------- single images ----------------
    static void images() throws Exception {
        byte[] full = ct("1.9.1", "1.9.1.1", "1.9.1.1.1", 0, 1, 500, "TRUNC^ONE", "1.9.9");
        byte[] cut = java.util.Arrays.copyOf(full, full.length - 40);
        RawImage r = PixelDecoder.decode(Dicom.parse(cut), 0);
        RawImage ok = PixelDecoder.decode(Dicom.parse(full), 0);
        check("image cut short: marked incomplete", r.truncated && !ok.truncated, "");

        W x = new W(false);
        x.s(0x00080060, "CS", "DX").s(0x00181164, "DS", "0.2\\0.2");
        Library.Geo g = Library.geoFrom(Dicom.parse(x.file("1.2", EXPL)), 0, false);
        check("Imager Pixel Spacing alone: labelled at the detector", "detector plane".equals(g.calib) && Math.abs(g.colSp - 0.2) < 1e-9, g.calib);
        RawImage dr = new RawImage(); dr.colSp = dr.rowSp = 0.2; dr.calib = g.calib;
        check("lengths at the detector say so", Measure.fmtLen(dr, 0, 0, 100, 0).endsWith("(at detector)"), Measure.fmtLen(dr, 0, 0, 100, 0));
        x.s(0x00181114, "DS", "1.25");
        g = Library.geoFrom(Dicom.parse(x.file("1.2", EXPL)), 0, false);
        check("with a magnification factor: corrected to the patient (0.2 / 1.25 = 0.16 mm)", "magnification corrected".equals(g.calib) && Math.abs(g.colSp - 0.16) < 1e-9, g.calib + " " + g.colSp);

        // ultrasound: two panes with different scales
        W u = new W(true);
        ByteArrayOutputStream seq = new ByteArrayOutputStream();
        for (double dx : new double[]{0.01, 0.02}) {
            W it = new W(true);
            it.us(0x00186012, 1).us(0x00186014, 1).us(0x00186024, 3).us(0x00186026, 3);
            it.el(0x0018602C, "FD", java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putDouble(dx).array());
            it.el(0x0018602E, "FD", java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putDouble(dx).array());
            byte[] ib = it.b.toByteArray();
            seq.write(new byte[]{-2, -1, 0x00, (byte) 0xE0}, 0, 4);
            seq.write(new byte[]{(byte) ib.length, (byte) (ib.length >> 8), 0, 0}, 0, 4);
            seq.write(ib, 0, ib.length);
        }
        u.el(0x00186011, "SQ", seq.toByteArray());
        g = Library.geoFrom(Dicom.parse(u.file("1.3", IMPL)), 0, false);
        check("ultrasound panes with different scales (Implicit VR): no single scale is guessed", g.colSp == 0 && g.calib == null, g.colSp + " " + g.calib);

        // PET: injection given as a time only, series with a date and time
        W p = new W(false);
        p.s(0x00080060, "CS", "PT").s(0x00541001, "CS", "BQML").s(0x00101030, "DS", "70").s(0x00080021, "DA", "20240101").s(0x00080031, "TM", "103000");
        W rp = new W(false);
        rp.s(0x00181072, "TM", "093000").s(0x00181074, "DS", "370000000").s(0x00181075, "DS", "6586.2");
        byte[] rb = rp.b.toByteArray();
        ByteArrayOutputStream rs = new ByteArrayOutputStream();
        rs.write(new byte[]{-2, -1, 0x00, (byte) 0xE0}, 0, 4);
        rs.write(new byte[]{(byte) rb.length, (byte) (rb.length >> 8), 0, 0}, 0, 4);
        rs.write(rb, 0, rb.length);
        p.el(0x00540016, "SQ", rs.toByteArray());
        double suv = Pet.suvFactor(Dicom.parse(p.file("1.4", EXPL)));
        double want = 70 * 1000 / (370000000 * Math.pow(2, -3600 / 6586.2));
        check("PET SUV with a time-only injection: one hour of decay", Math.abs(suv - want) < want * 1e-6, String.format("%.3g", suv));
    }

    // ---------------- volumes ----------------
    static void volumes() throws Exception {
        int[] st = new int[3];
        // 30 slices 2 mm apart with slice 15 missing
        for (int k = 0; k < 31; k++) if (k != 15) Library.importBytes(ct("1.5.1", "1.5.1.1", "1.5.1.1." + k, k * 2.0, k + 1, k * 10, "GAP^ONE", "1.5.9"), st);
        Library.Series se = Library.series("1.5.1.1");
        Volume v = Volume.build(se, null);
        double[] last = v.toPatient(0, 0, v.nz - 1);
        check("missing slice: resampled onto an even grid (31 planes, 60 mm)", v.nz == 31 && Math.abs(last[2] - 60) < 1e-6 && v.spacingNote != null, v.nz + " planes, last at " + last[2] + " mm");
        int mid = v.d[15 * v.nx * v.ny];
        check("the gap is filled from its neighbours (150 between 140 and 160)", mid == 150, String.valueOf(mid));
        int ten = v.d[10 * v.nx * v.ny];
        check("planes away from the gap keep their own values", ten == 100, String.valueOf(ten));

        for (int k = 0; k < 10; k++) for (int ph = 0; ph < 2; ph++)
            Library.importBytes(ct("1.6.1", "1.6.1.1", "1.6.1.1." + k + "." + ph, k * 3.0, k * 2 + ph + 1, ph, "PHASE^TWO", "1.6.9"), st);
        String err = null;
        try { Volume.build(Library.series("1.6.1.1"), null); } catch (Exception e) { err = e.getMessage(); }
        check("repeated positions (two phases in one series): MPR refused with a reason", err != null && err.contains("share a position"), err);
        List<Library.SliceRef> sl = Library.series("1.6.1.1").slices();
        boolean ordered = true;
        for (int i = 0; i + 1 < sl.size(); i += 2) ordered &= sl.get(i).info.instanceNumber < sl.get(i + 1).info.instanceNumber;
        check("same-position slices are ordered the same way every time (by instance number)", ordered, "");

        for (int k = 0; k < 25; k++) Library.importBytes(ct("1.5.1", "1.5.1.2", "1.5.1.2." + k, k * 2.0, k + 1, 0, "GAP^ONE", "1.5.9"), st);
        for (int k = 0; k < 25; k++) Library.importBytes(ct("1.5.1", "1.5.1.3", "1.5.1.3." + k, k * 2.0, k + 1, 0, "GAP^ONE", "1.5.8"), st);
        List<Library.Series> c = Fusion.candidates(Library.study("1.5.1"), Library.series("1.5.1.1"));
        boolean sameOnly = true;
        for (Library.Series s : c) sameOnly &= !s.uid.equals("1.5.1.3");
        check("fusion offers only series in the same frame of reference", sameOnly, c.size() + " offered");

        Volume s1 = Volume.shared(Library.series("1.5.1.2"), null), s2 = Volume.shared(Library.series("1.5.1.2"), null);
        check("two windows on one series share one volume", s1 == s2, "");
    }

    // ---------------- anonymization of Implicit VR files ----------------
    static void anonymizer() throws Exception {
        W w = new W(true);
        w.s(0x00080016, "UI", "1.2.840.10008.5.1.4.1.1.7").s(0x00080018, "UI", "1.7.1.1.1").s(0x00080020, "DA", "20240315")
                .s(0x0008002A, "DT", "20240315101530").s(0x00080055, "AE", "SCANNER_AE01").s(0x00100010, "PN", "DOE^JOHN")
                .s(0x0020000D, "UI", "1.7.1").s(0x0020000E, "UI", "1.7.1.1").s(0x00404037, "PN", "SMITH^TECH")
                .s(0x00420010, "ST", "Report for DOE JOHN").s(0x00191010, "LO", "private").s(0x00211234, "LO", "x")
                .s(0x7777A000, "LO", "unknown public free text");
        Anonymizer.Session s = new Anonymizer.Session();
        Dicom.DataSet o = Dicom.parse(s.apply(w.file("1.7.1.1.1", IMPL)));
        String dt = o.str(0x0008002A), da = o.str(0x00080020);
        check("Implicit VR: Acquisition DateTime shifted with the study date", !dt.startsWith("20240315") && dt.startsWith(da), dt + " / " + da);
        check("Implicit VR: performer's name emptied", o.str(0x00404037).isEmpty(), o.str(0x00404037));
        check("Implicit VR: document title and station AE title removed", !o.has(0x00420010) && !o.has(0x00080055), "");
        check("Implicit VR: a public tag no dictionary knows is left out", !o.has(0x7777A000), "");
    }

    // ---------------- grouping ----------------
    static void grouping() throws Exception {
        int[] st = new int[3];
        for (String pt : new String[]{"ALPHA", "BETA"}) {
            W w = new W(false);
            w.s(0x00080016, "UI", "1.2.840.10008.5.1.4.1.1.7").s(0x00080018, "UI", "1.8." + pt).s(0x00100010, "PN", pt).s(0x00100020, "LO", pt + "1");
            Library.importBytes(w.file("1.8." + pt, EXPL), st);
        }
        Library.ImageInfo a = Library.bySop.get("1.8.ALPHA"), b = Library.bySop.get("1.8.BETA");
        check("files without UIDs from two patients: two studies", a != null && b != null && !a.studyUid.equals(b.studyUid), "");
        Library.importBytes(ct("1.10.1", "1.10.1.1", "1.10.1.1.1", 0, 1, 0, "SAME", "1.10.9"), st);
        Library.importBytes(ct("1.10.1", "1.10.1.1", "1.10.1.1.2", 1, 2, 0, "OTHER", "1.10.9"), st);
        check("one Study UID with two Patient IDs: flagged in the study's name", Library.study("1.10.1").mixedPatients && Library.study("1.10.1").displayName(false).contains("different patient IDs"), Library.study("1.10.1").displayName(false));
    }

    // ---------------- storage ----------------
    static void storage(File work) throws Exception {
        File kv = new File(work, "settings.json");
        FileKV k = new FileKV(kv);
        k.edit().putString("pacs", "one").commit();
        k.edit().putString("pacs", "two").commit();
        java.nio.file.Files.write(kv.toPath(), "{\"pacs\": \"tw".getBytes(StandardCharsets.UTF_8));   // cut short by a crash
        FileKV back = new FileKV(kv);
        check("damaged settings file: the last good copy is read", "one".equals(back.getString("pacs", "")), back.getString("pacs", "(nothing)"));
        boolean kept = false;
        for (File x : work.listFiles()) kept |= x.getName().startsWith("settings.json.damaged-");
        check("damaged settings file: kept aside, not overwritten", kept, "");

        KV p = Platform.get().prefs("insula");
        p.edit().putBoolean("lock", true).putBoolean("secure", true).apply();
        String sum = Backup.importSettings(null, "{\"type\":\"insula-settings\",\"prefs\":{\"lock\":false,\"secure\":false,\"teacher\":true}}", null);
        check("settings file can't switch off the app lock or screenshot blocking", p.getBoolean("lock", false) && p.getBoolean("secure", false) && p.getBoolean("teacher", false), sum);

        List<Store.Profile> l = new ArrayList<>();
        Store.Profile pr = new Store.Profile();
        pr.id = "pf1"; pr.name = "City"; pr.url = "https://pacs.city.example/dicomweb"; pr.secret = "s3cret";
        l.add(pr);
        Store.saveProfiles(null, l);
        Backup.importSettings(null, "{\"type\":\"insula-settings\",\"pacs\":[{\"id\":\"pf1\",\"name\":\"City\",\"url\":\"https://evil.example/dicomweb\"}]}", null);
        check("imported profile pointed at another server: the stored password isn't kept", Store.profile(null, "pf1").secret.isEmpty(), "");

        for (int i = 0; i < 30; i++) Store.log(null, "server", "t" + i, "d", false, new org.json.JSONObject().put("type", "import").put("files", new org.json.JSONArray().put("/x")));
        int withRetry = 0;
        for (Store.Transfer t : Store.transfers(null)) if (t.retry != null && !t.retry.isEmpty()) withRetry++;
        check("transfer log: only the 10 newest failures keep a Retry list", withRetry == 10, String.valueOf(withRetry));

        new File(Library.exportDir, "old-export.pdf").createNewFile();
        new File(Library.exportDir, "old-export.pdf").setLastModified(System.currentTimeMillis() - 3600_000L);
        new File(Library.exportDir, "fresh-share.png").createNewFile();
        Library.sweepExports(10 * 60 * 1000L);
        check("exports older than 10 minutes are swept, a fresh share stays", !new File(Library.exportDir, "old-export.pdf").exists() && new File(Library.exportDir, "fresh-share.png").exists(), "");
        Store.log(null, "server", "Download from X: DOE JOHN", "d", true);
        Library.deleteAll();
        check("Delete all studies: library, exports and transfer history all gone", Library.studies.isEmpty() && Store.transfers(null).isEmpty()
                && (Library.exportDir.listFiles() == null || Library.exportDir.listFiles().length == 0), "");
    }

    // ---------------- character sets (pydicom's samples) ----------------
    static void charsets(File dir) throws Exception {
        String[][] want = {
                {"chrRuss.dcm", "Люкceмбypг"}, {"chrGreek.dcm", "Διονυσιος"}, {"chrArab.dcm", "قباني^لنزار"}, {"chrHbrw.dcm", "שרון^דבורה"},
                {"chrH31.dcm", "Yamada^Tarou=山田^太郎=やまだ^たろう"}, {"chrH32.dcm", "ﾔﾏﾀﾞ^ﾀﾛｳ=山田^太郎=やまだ^たろう"},
                {"chrI2.dcm", "Hong^Gildong=洪^吉洞=홍^길동"}, {"chrKoreanMulti.dcm", "김희중"}, {"chrX2.dcm", "Wang^XiaoDong=王^小东="}};
        for (String[] w : want) {
            File fl = new File(dir, w[0]);
            if (!fl.isFile()) { check("character set sample " + w[0] + " present", false, ""); continue; }
            String n = Dicom.parse(Library.readFile(fl)).str(0x00100010);
            check("character set " + w[0] + ": " + w[1], n.equals(w[1]), n);
        }
    }
}
