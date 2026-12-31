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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes a DICOM file-set for a CD, DVD, or USB stick (PS3.10 / PS3.11 General Purpose CD-R profile): the images
 * copied unchanged as DICOM/Pnnnnnnn/Snnnnnnn/Innnnnnn (upper-case, at most 8 characters per name), and a DICOMDIR
 * describing Patient › Study › Series › Image, so other viewers and PACS import the disc directly.
 */
public final class DicomDir {
    private DicomDir() { }

    public interface Progress { void update(int done, int total); }

    static final class Rec {
        final String type;
        final LinkedHashMap<Integer, Object[]> keys = new LinkedHashMap<>();   // tag -> {vr, value bytes}
        final List<Rec> kids = new ArrayList<>();
        int offset;
        byte[] body;
        Rec(String type) { this.type = type; }
        void put(int tag, String vr, String v) { keys.put(tag, new Object[]{vr, pad(v == null ? "" : v, vr)}); }
    }

    /** Copies files (one study set) into dir and writes dir/DICOMDIR. Returns the number of images written. */
    public static int write(List<File> files, File dir, String fileSetId, Progress prog) throws Exception { return write(files, dir, fileSetId, prog, false); }

    /** As write; with anonymize, every image is de-identified first, as for the anonymized ZIP (one session, so UIDs stay consistent). */
    public static int write(List<File> files, File dir, String fileSetId, Progress prog, boolean anonymize) throws Exception {
        File root = new File(dir, "DICOM");
        root.mkdirs();
        LinkedHashMap<String, Rec> patients = new LinkedHashMap<>(), studies = new LinkedHashMap<>(), series = new LinkedHashMap<>();
        Map<String, String> patDir = new LinkedHashMap<>(), stuDir = new LinkedHashMap<>(), serDir = new LinkedHashMap<>();
        Map<String, Integer> imgCount = new LinkedHashMap<>();
        int n = 0, i = 0;
        Anonymizer.Session anon = anonymize ? new Anonymizer.Session() : null;
        for (File f : files) {
            i++;
            byte[] data = Library.readFile(f);
            Dicom.DataSet ds;
            try {
                if (anon != null) data = anon.apply(data);
                ds = Dicom.parse(data);
            } catch (Exception | StackOverflowError | OutOfMemoryError e) { continue; }
            if (ds.deflated) data = inflated(ds);   // discs hold plain files: other viewers can't be relied on to inflate
            String pid = ds.str(0x00100020), pname = ds.str(0x00100010), stu = ds.str(0x0020000D), ser = ds.str(0x0020000E);
            String sop = ds.str(0x00080018), cls = ds.str(0x00080016);
            if (stu.isEmpty() || ser.isEmpty() || sop.isEmpty()) continue;
            String pkey = pid + "|" + pname;
            Rec p = patients.get(pkey);
            if (p == null) {
                p = new Rec("PATIENT");
                p.put(0x00100010, "PN", pname); p.put(0x00100020, "LO", pid.isEmpty() ? "UNKNOWN" : pid);
                p.put(0x00100030, "DA", ds.str(0x00100030)); p.put(0x00100040, "CS", ds.str(0x00100040));
                patients.put(pkey, p);
                patDir.put(pkey, String.format(Locale.ROOT, "P%07d", patDir.size() + 1));
            }
            Rec s = studies.get(stu);
            if (s == null) {
                s = new Rec("STUDY");
                s.put(0x00080020, "DA", ds.str(0x00080020)); s.put(0x00080030, "TM", ds.str(0x00080030)); s.put(0x00080050, "SH", ds.str(0x00080050));
                s.put(0x00081030, "LO", ds.str(0x00081030)); s.put(0x0020000D, "UI", stu); s.put(0x00200010, "SH", ds.str(0x00200010));
                studies.put(stu, s);
                p.kids.add(s);
                stuDir.put(stu, String.format(Locale.ROOT, "S%07d", stuDir.size() + 1));
            }
            Rec se = series.get(ser);
            if (se == null) {
                se = new Rec("SERIES");
                se.put(0x00080060, "CS", ds.str(0x00080060)); se.put(0x0020000E, "UI", ser);
                String num = ds.str(0x00200011);
                se.put(0x00200011, "IS", num.isEmpty() ? "0" : num);
                series.put(ser, se);
                s.kids.add(se);
                serDir.put(ser, String.format(Locale.ROOT, "R%07d", serDir.size() + 1));
                imgCount.put(ser, 0);
            }
            int k = imgCount.get(ser) + 1;
            imgCount.put(ser, k);
            String[] parts = {"DICOM", patDir.get(pkey), stuDir.get(stu), serDir.get(ser), String.format(Locale.ROOT, "I%07d", k)};
            File out = new File(new File(new File(new File(root, parts[1]), parts[2]), parts[3]), parts[4]);
            out.getParentFile().mkdirs();
            try (FileOutputStream fo = new FileOutputStream(out)) { fo.write(data); }
            Rec im = new Rec(isImage(cls) ? "IMAGE" : recordFor(cls));
            im.keys.put(0x00041500, new Object[]{"CS", pad(parts[0] + "\\" + parts[1] + "\\" + parts[2] + "\\" + parts[3] + "\\" + parts[4], "CS")});
            im.put(0x00041510, "UI", cls); im.put(0x00041511, "UI", sop);
            im.put(0x00041512, "UI", ds.deflated ? Dicom.TS_EXPLICIT_LE : ds.transferSyntax);
            String inum = ds.str(0x00200013);
            im.put(0x00200013, "IS", inum.isEmpty() ? String.valueOf(k) : inum);
            se.kids.add(im);
            n++;
            if (prog != null) prog.update(i, files.size());
        }
        writeDicomdir(new File(dir, "DICOMDIR"), new ArrayList<>(patients.values()), fileSetId);
        return n;
    }

    /** A deflated file written out plain: its inflated bytes, with the transfer syntax in the header changed to match. */
    static byte[] inflated(Dicom.DataSet ds) {
        byte[] b = ds.buf.clone();
        Dicom.Element e = ds.get(0x00020010);
        byte[] ts = Dicom.TS_EXPLICIT_LE.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < e.length; i++) b[e.offset + i] = i < ts.length ? ts[i] : 0;
        return b;
    }

    static boolean isImage(String cls) { return recordFor(cls).equals("IMAGE"); }

    static String recordFor(String cls) {
        if (cls.startsWith("1.2.840.10008.5.1.4.1.1.88.")) return "SR DOCUMENT";
        if (cls.equals("1.2.840.10008.5.1.4.1.1.104.1")) return "ENCAP DOC";
        if (cls.startsWith("1.2.840.10008.5.1.4.1.1.11.")) return "PRESENTATION";
        return "IMAGE";
    }

    // ---------------- DICOMDIR encoding (explicit VR little endian) ----------------
    static void writeDicomdir(File out, List<Rec> patients, String fileSetId) throws IOException {
        // Flatten in the order records appear: each record, then its children (depth first).
        List<Rec> order = new ArrayList<>();
        for (Rec p : patients) flatten(p, order);
        // Header up to the sequence: meta group + file-set elements. Record offsets are measured from the file start.
        String fsid = fileSetId == null ? "INSULA" : fileSetId.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_ ]", "_");
        if (fsid.length() > 16) fsid = fsid.substring(0, 16);
        String inst = DicomWriter.newUid();
        ByteArrayOutputStream meta = new ByteArrayOutputStream();
        el(meta, 0x00020001, "OB", new byte[]{0, 1});
        el(meta, 0x00020002, "UI", pad("1.2.840.10008.1.3.10", "UI"));
        el(meta, 0x00020003, "UI", pad(inst, "UI"));
        el(meta, 0x00020010, "UI", pad(Dimse.EXPLICIT, "UI"));
        el(meta, 0x00020012, "UI", pad(Dimse.IMPL_CLASS, "UI"));
        el(meta, 0x00020013, "SH", pad(Dimse.IMPL_VERSION, "SH"));
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        head.write(new byte[128], 0, 128);
        head.write('D'); head.write('I'); head.write('C'); head.write('M');
        int ml = meta.size();
        el(head, 0x00020000, "UL", new byte[]{(byte) ml, (byte) (ml >>> 8), (byte) (ml >>> 16), (byte) (ml >>> 24)});
        head.write(meta.toByteArray(), 0, ml);
        el(head, 0x00041130, "CS", pad(fsid, "CS"));
        // Offsets of the first and last root records and the consistency flag follow; they're fixed size.
        int afterOffsets = head.size() + 12 + 12 + 10;
        // Encode each record with zero offsets to learn its size.
        for (Rec r : order) r.body = record(r, 0, 0);
        int seqHeader = 12;   // (0004,1220) SQ with explicit length
        int pos = afterOffsets + seqHeader;
        for (Rec r : order) { r.offset = pos; pos += 8 + r.body.length; }
        // Now the real offsets.
        int seqLen = 0;
        for (Rec r : order) {
            Rec next = nextSibling(r, patients, order);
            r.body = record(r, next == null ? 0 : next.offset, r.kids.isEmpty() ? 0 : r.kids.get(0).offset);
            seqLen += 8 + r.body.length;
        }
        el(head, 0x00041200, "UL", u32(patients.isEmpty() ? 0 : patients.get(0).offset));
        el(head, 0x00041202, "UL", u32(patients.isEmpty() ? 0 : patients.get(patients.size() - 1).offset));
        el(head, 0x00041212, "US", new byte[]{0, 0});
        if (head.size() != afterOffsets) throw new IOException("DICOMDIR layout error");
        // Sequence header: tag, "SQ", 2 reserved, length.
        head.write(0x04); head.write(0x00); head.write(0x20); head.write(0x12);
        head.write('S'); head.write('Q'); head.write(0); head.write(0);
        head.write(u32(seqLen), 0, 4);
        try (FileOutputStream fo = new FileOutputStream(out)) {
            fo.write(head.toByteArray());
            for (Rec r : order) {
                fo.write(new byte[]{(byte) 0xFE, (byte) 0xFF, 0x00, (byte) 0xE0});
                fo.write(u32(r.body.length));
                fo.write(r.body);
            }
        }
    }

    static void flatten(Rec r, List<Rec> out) { out.add(r); for (Rec k : r.kids) flatten(k, out); }

    static Rec nextSibling(Rec r, List<Rec> roots, List<Rec> order) {
        List<Rec> sibs = roots.contains(r) ? roots : null;
        if (sibs == null) for (Rec o : order) if (o.kids.contains(r)) { sibs = o.kids; break; }
        int i = sibs.indexOf(r);
        return i + 1 < sibs.size() ? sibs.get(i + 1) : null;
    }

    static byte[] record(Rec r, int next, int lower) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        el(b, 0x00041400, "UL", u32(next));
        el(b, 0x00041410, "US", new byte[]{(byte) 0xFF, (byte) 0xFF});
        el(b, 0x00041420, "UL", u32(lower));
        el(b, 0x00041430, "CS", pad(r.type, "CS"));
        if (r.type.equals("PATIENT") || r.type.equals("STUDY") || r.type.equals("SERIES")) el(b, 0x00080005, "CS", pad("ISO_IR 192", "CS"));
        java.util.TreeMap<Integer, Object[]> sorted = new java.util.TreeMap<>(r.keys);
        for (Map.Entry<Integer, Object[]> e : sorted.entrySet()) el(b, e.getKey(), (String) e.getValue()[0], (byte[]) e.getValue()[1]);
        return b.toByteArray();   // ascending tag order: (0004,xxxx), (0008,0005), then the sorted keys
    }

    static byte[] u32(int v) { return new byte[]{(byte) v, (byte) (v >>> 8), (byte) (v >>> 16), (byte) (v >>> 24)}; }

    static byte[] pad(String s, String vr) {
        byte[] v = s.getBytes(vr.equals("PN") || vr.equals("LO") || vr.equals("SH") ? StandardCharsets.UTF_8 : StandardCharsets.US_ASCII);
        if (v.length % 2 == 1) { v = java.util.Arrays.copyOf(v, v.length + 1); v[v.length - 1] = (byte) (vr.equals("UI") ? 0 : ' '); }
        return v;
    }

    static void el(ByteArrayOutputStream b, int tag, String vr, byte[] v) {
        b.write((tag >>> 16) & 255); b.write((tag >>> 24) & 255); b.write(tag & 255); b.write((tag >>> 8) & 255);
        b.write(vr.charAt(0)); b.write(vr.charAt(1));
        if (vr.equals("OB") || vr.equals("SQ") || vr.equals("UN") || vr.equals("UT")) { b.write(0); b.write(0); b.write(v.length & 255); b.write((v.length >>> 8) & 255); b.write((v.length >>> 16) & 255); b.write((v.length >>> 24) & 255); }
        else { b.write(v.length & 255); b.write((v.length >>> 8) & 255); }
        b.write(v, 0, v.length);
    }
}
