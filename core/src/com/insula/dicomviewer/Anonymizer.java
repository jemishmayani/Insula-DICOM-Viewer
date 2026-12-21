/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * De-identifies DICOM files following the DICOM PS3.15 Annex E Basic Application Level Confidentiality Profile.
 *
 * <p>Each export uses one {@link Session}, so every UID is replaced by a new random UID consistently across the
 * files of that export (series stay together, and references between images, presentation states, and saved 3D
 * states still resolve) and every date moves by the same random number of days. Files are re-encoded, so attributes
 * can be removed or change length; pixel data is copied unchanged, except that the area outside the scan regions of
 * uncompressed ultrasound images is blacked out (where scanners draw the patient's details).
 *
 * <p>Default options, all part of the standard: Retain Longitudinal Temporal Information with Modified Dates
 * (dates shifted, so intervals between studies are kept) and Retain Patient Characteristics (sex, age, size, weight).
 * Study and series descriptions and protocol names are kept only when they contain no name, ID, accession number,
 * date, or long number. All private tags are removed, except Insula's own 3D state block (view settings only).
 */
public final class Anonymizer {

    /** What to keep. The defaults are the ones the app uses. */
    public static final class Options {
        /** Shift every date by one random offset per export (true), or remove dates and times (false). */
        public boolean shiftDates = true;
        /** Keep patient sex, age, size, and weight (needed for SUV and for teaching). */
        public boolean keepPatientCharacteristics = true;
        /** Keep study and series descriptions and protocol names when they contain no identifiers. */
        public boolean keepDescriptions = true;
        /** Black out the area outside the scan regions of uncompressed ultrasound images. */
        public boolean cleanUltrasound = true;
    }

    /** One export: UIDs, patient pseudonyms, and the date offset stay the same for every file passed to {@link #apply}. */
    public static final class Session {
        public final Options options;
        final Map<String, String> uids = new HashMap<>();
        final Map<String, Integer> patients = new HashMap<>();
        final Set<String> seeded = new HashSet<>();
        final SecureRandom rnd = new SecureRandom();
        /** Days added to every date: between 1 and 10 years back. */
        final int dayShift;
        /** Files written, files that declare burned-in annotation, ultrasound images whose surroundings were blacked out. */
        public int files, burnedIn, ultrasoundCleaned;

        public Session() { this(new Options()); }
        public Session(Options o) { options = o; dayShift = -(365 + rnd.nextInt(3286)); }

        /** The replacement for a UID (the same for every call in this export). Well-known DICOM UIDs are kept. */
        public synchronized String uid(String original) {
            if (original == null) return null;
            String u = Dicom.trim(original);
            if (u.isEmpty() || u.startsWith("1.2.840.10008.")) return u;
            String r = uids.get(u);
            if (r == null) { r = "2.25." + new BigInteger(127, rnd).toString(); uids.put(u, r); }
            return r;
        }

        /** Insula derives its 3D states and captures series UIDs from the study UID; keep that link after remapping. */
        synchronized void seedStudy(String study) {
            if (study == null || !seeded.add(study)) return;
            String ns = uid(study);
            for (String k : new String[]{"|insula-vrt-states", "|insula-vrt-captures"}) {
                String o = VrtStore.derivedUid(study + k);
                if (!uids.containsKey(o)) uids.put(o, VrtStore.derivedUid(ns + k));
            }
        }

        synchronized int patient(String key) {
            Integer n = patients.get(key);
            if (n == null) { n = patients.size() + 1; patients.put(key, n); }
            return n;
        }

        /** A time stamp (ms) moved like the dates, or 0 when dates are removed. */
        public long shiftMillis(long t) { return options.shiftDates ? t + dayShift * 86400000L : 0; }

        /** A DA value (YYYYMMDD) moved like the dates, or "" when dates are removed or the value isn't a date. */
        public String shiftDate(String da) { return options.shiftDates ? shiftDA(da, dayShift) : ""; }

        /** The file de-identified, as a new DICOM Part 10 file. Throws if it isn't a DICOM file. */
        public byte[] apply(byte[] data) throws Exception { return deidentify(data, this); }
    }

    // ---------------- the profile ----------------
    // Attributes of PS3.15 Table E.1-1 that need more than the rules by value representation below. Each entry is the
    // tag, the action, and the VR (used for Implicit VR files, which don't say). Actions: X remove, Z empty, D dummy
    // value, U new UID, p keep with patient characteristics else remove, q keep with patient characteristics else
    // empty, C keep a description when it holds no identifiers (option) else remove.
    // Rules by VR for every other public attribute, at any depth: PN emptied; UI replaced (except SOP class, transfer
    // syntax, coding scheme, and other well-known DICOM UIDs); DA and DT shifted or emptied (TM emptied when dates are
    // removed); LT, ST, UT, UR, AE removed; sequences processed item by item. Private tags, curves (50xx), overlays
    // (60xx), results (4008), digital signatures, and group lengths are removed.
    static final String TABLE =
        // patient
        "00100010DPN;00100020DLO;00100021XLO;00100022XCS;00100024XSQ;00100026XSQ;00100027XSQ;00100030ZDA;00100032XTM;" +
        "00100033XLO;00100034XLO;00100035XCS;00100040qCS;00100050XSQ;00100101XSQ;00100102XSQ;00101000XLO;00101001XPN;" +
        "00101002XSQ;00101005XPN;00101010pAS;00101020pDS;00101021XSQ;00101022pDS;00101023pDS;00101024pDS;00101030pDS;" +
        "00101040XLO;00101050XLO;00101060XPN;00101080XLO;00101081XLO;00101090XLO;00101100XSQ;00102000XLO;00102110XLO;" +
        "00102150XLO;00102152XLO;00102154XSH;00102155XLT;00102160XSH;00102180XSH;001021A0XCS;001021B0XLT;001021C0XUS;" +
        "001021D0XDA;001021F0XLO;00102203XCS;00102297XPN;00102298XCS;00102299XLO;00104000XLT;" +
        // visit and admission
        "00380004XSQ;00380008XCS;00380010XLO;00380011XLO;00380014XSQ;00380050XLO;00380060XLO;00380061XLO;00380062XLO;" +
        "00380064XSQ;00380300XLO;00380400XLO;00380500XLO;00384000XLT;" +
        // study, series, equipment
        "00080050ZSH;00080051XSQ;00080080XLO;00080081XST;00080082XSQ;00080090ZPN;00080092XST;00080094XSH;00080096XSQ;" +
        "0008009CXPN;0008009DXSQ;00080201XSH;00081010XSH;00081030CLO;00081032XSQ;0008103ECLO;00081040XLO;00081041XSQ;" +
        "00081048XPN;00081049XSQ;00081050XPN;00081052XSQ;00081060XPN;00081062XSQ;00081070XPN;00081072XSQ;00081080XLO;" +
        "00081084XSQ;00081110XSQ;00081111XSQ;00081120XSQ;00082111XST;00084000XLT;00181000XLO;00181002UUI;00181004XLO;" +
        "00181005XLO;00181007XLO;00181008XLO;00181009XUT;0018100AXSQ;0018700AXSH;00181020XLO;00181030CLO;00181400XLO;" +
        "00184000XLT;00189185XST;00189424XLT;0018A003XST;00200010ZSH;00203401XCS;00203404XLO;00203406XST;00204000XLT;" +
        "00209158XLT;00284000XLT;" +
        // requests and procedure steps
        "00321030XLO;00321031XSQ;00321032XPN;00321033XLO;00321034XSQ;00321060XLO;00321064XSQ;00321066XUT;00321067XSQ;" +
        "00321070XLO;00324000XLT;00400001XAE;00400006XPN;00400007XLO;00400009XSH;0040000BXSQ;00400010XSH;00400011XSH;" +
        "00400012XLO;00400100XSQ;00400241XAE;00400242XSH;00400243XSH;00400253XSH;00400254XLO;00400255XLO;00400270XSQ;" +
        "00400275XSQ;00400280XST;00400310XST;00400555XSQ;00401001XSH;00401002XLO;00401004XLO;00401005XLO;00401010XPN;" +
        "00401011XSQ;00401101XSQ;00401102XST;00401103XLO;00401104XLT;00401400XLT;00402001XLO;00402008XPN;00402009XSH;" +
        "00402010XSH;00402016ZLO;00402017ZLO;00402400XLT;00403001XLO;" +
        // structured reports, observers, content creators
        "0040A027XLO;0040A073XSQ;0040A075XPN;0040A078XSQ;0040A07AXSQ;0040A07CXSQ;0040A088XSQ;0040A123XPN;0040A730XSQ;" +
        "00700084ZPN;00700086XSQ;" +
        // icons, topics, signatures, annotation text, RT labels
        "00880200XSQ;00880904XLO;00880906XST;00880910XLO;00880912XLO;04000100XUI;04000402XSQ;04000403XSQ;04000404XOB;" +
        "04000550XSQ;04000561XSQ;40000010XLT;40004000XLT;20300020XLO;22000002XUT;22000005XLT;30060002DSH;30060004XLO;" +
        "30060006XST;300600A6ZPN;300A0002DSH;300A0003XLO;300A0004XST;300A000EXST;300E0008XPN";

    static final HashMap<Integer, String> RULES = new HashMap<>();
    static {
        for (String l : TABLE.split(";")) RULES.put((int) Long.parseLong(l.substring(0, 8), 16), l.substring(8));
    }

    /** UI attributes whose values name a class or an encoding, not an instance: never replaced. */
    static final Set<Integer> CLASS_UIDS = new HashSet<>();
    static {
        for (int t : new int[]{0x00080016, 0x0008001A, 0x0008001B, 0x00080062, 0x0008010C, 0x0008010D, 0x00080118, 0x00081150,
                0x00041510, 0x00041512, 0x04000010})
            CLASS_UIDS.add(t);
    }

    /** Attributes written at the top level of every de-identified file (existing values are replaced). */
    static final int PATIENT_IDENTITY_REMOVED = 0x00120062, DEID_METHOD = 0x00120063, DEID_CODES = 0x00120064, TEMPORAL_MODIFIED = 0x00280303;

    static final Charset UTF8 = Charset.forName("UTF-8");
    static final Pattern DATE_LIKE = Pattern.compile("\\d{6,}|\\b\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}\\b");

    // ---------------- burned-in text ----------------

    /**
     * Why an image may carry patient details in its pixels, which anonymization can't reliably remove, or null.
     * Ultrasound, screen captures (including scanner dose screens), documents, and photographs usually have the name
     * or ID drawn into the picture, whether or not the file says so.
     */
    public static String burnedInRisk(Library.ImageInfo i) {
        if (i.burnedIn) return "marked as having burned-in text";
        String mod = i.modality == null ? "" : i.modality.toUpperCase(Locale.ROOT);
        String desc = (i.seriesDesc == null ? "" : i.seriesDesc).toLowerCase(Locale.ROOT);
        String sop = i.sopClass == null ? "" : i.sopClass;
        if (desc.contains("dose") || desc.contains("patient protocol") || desc.contains("exam summary")) return "dose report or protocol screen";
        if (mod.equals("US") || mod.equals("IVUS")) return "ultrasound";
        if (sop.startsWith("1.2.840.10008.5.1.4.1.1.104")) return "document (PDF, report or model) copied as it is";
        if (sop.startsWith("1.2.840.10008.5.1.4.1.1.7") || mod.equals("SC") || mod.equals("OT")) return "screen capture";
        if (mod.equals("XC") || mod.equals("ES") || mod.equals("GM") || mod.equals("DOC")) return "photograph or document";
        return null;
    }

    /** A short summary such as "12 ultrasound, 3 screen capture", or null when nothing is at risk. */
    public static String burnedInSummary(List<Library.ImageInfo> l) {
        java.util.LinkedHashMap<String, Integer> n = new java.util.LinkedHashMap<>();
        for (Library.ImageInfo i : l) {
            String r = burnedInRisk(i);
            if (r == null) continue;
            Integer c = n.get(r);
            n.put(r, c == null ? 1 : c + 1);
        }
        if (n.isEmpty()) return null;
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Integer> e : n.entrySet()) b.append(b.length() == 0 ? "" : ", ").append(e.getValue()).append(" ").append(e.getKey());
        return b.toString();
    }

    public static List<Library.ImageInfo> withoutBurnedIn(List<Library.ImageInfo> l) {
        List<Library.ImageInfo> out = new ArrayList<>();
        for (Library.ImageInfo i : l) if (burnedInRisk(i) == null) out.add(i);
        return out;
    }

    public static String burnedInQuestion(int risky, int total, String summary) {
        return risky + " of " + total + " images may show patient details drawn into the picture (" + summary + "). "
                + "Anonymization removes the details stored in the files and blacks out the area around the scan on uncompressed "
                + "ultrasound images, but it can't find text elsewhere in the pixels."
                + (summary != null && summary.contains("document") ? " Documents are copied as they are, with any names or dates written inside them." : "");
    }

    // ---------------- ZIP export ----------------

    /** @return number of files written; warn[0] set true if any image declares burned-in annotation. */
    public static int writeZip(List<File> files, File out, boolean[] warn, Library.Progress p) throws Exception { return writeZip(files, out, warn, p, null); }

    /** As writeZip, encrypted with AES-256 when password is given (WinZip AE-2; opens in Windows, 7-Zip, macOS). */
    public static int writeZip(List<File> files, File out, boolean[] warn, Library.Progress p, char[] password) throws Exception {
        return writeZip(files, out, warn, p, password, new Session());
    }

    /** As writeZip, with the given session (its options, and UIDs shared with other files of the same export). */
    public static int writeZip(List<File> files, File out, boolean[] warn, Library.Progress p, char[] password, Session s) throws Exception {
        boolean aes = password != null && password.length > 0;
        AesZip az = aes ? new AesZip(new java.io.BufferedOutputStream(new FileOutputStream(out)), password) : null;
        ZipOutputStream z = aes ? null : new ZipOutputStream(new FileOutputStream(out));
        int n = 0, i = 0;
        try {
            for (File f : files) {
                i++;
                byte[] data;
                try { data = s.apply(Library.readFile(f)); } catch (Exception | StackOverflowError | OutOfMemoryError e) { continue; }
                String name = String.format(Locale.ROOT, "IMG%05d.dcm", ++n);
                if (aes) az.put(name, data);
                else { z.putNextEntry(new ZipEntry(name)); z.write(data); z.closeEntry(); }
                if (p != null) p.update(i, files.size(), aes ? "Anonymizing and encrypting" : "Anonymizing");
            }
        } finally { if (aes) az.close(); else z.close(); }
        if (s.burnedIn > 0) warn[0] = true;
        return n;
    }

    // ---------------- de-identification ----------------

    /** An element of the output: a literal value, bytes copied from the source, a sequence, or encapsulated pixel data. */
    static final class Node {
        final int tag;
        String vr;
        byte[] val;
        int off = -1, len;
        List<List<Node>> items;
        boolean encapsulated;
        Node(int tag, String vr) { this.tag = tag; this.vr = vr; }
    }

    static final class Ctx {
        final Session s;
        final List<String> identifiers = new ArrayList<>();
        String patientName = "ANONYMOUS", patientId = "ANON";
        Ctx(Session s) { this.s = s; }
    }

    static byte[] deidentify(byte[] data, Session s) throws Exception {
        Dicom.DataSet ds = Dicom.parse(data);
        if (!ds.looksValid()) throw new Exception("Not a DICOM image file.");
        Ctx c = new Ctx(s);
        String origName = ds.str(0x00100010), origId = ds.str(0x00100020);
        int pn = s.patient(origId + "|" + origName);
        if (pn > 1) { c.patientName = "ANONYMOUS^" + pn; c.patientId = "ANON" + pn; }
        for (String w : origName.split("[\\^=\\s,]+")) if (w.length() >= 3) c.identifiers.add(w.toLowerCase(Locale.ROOT));
        for (int t : new int[]{0x00100020, 0x00101000, 0x00080050, 0x00080080, 0x00200010})
            for (String w : ds.str(t).split("\\\\")) if (w.trim().length() >= 3) c.identifiers.add(w.trim().toLowerCase(Locale.ROOT));
        s.seedStudy(ds.getString(0x0020000D));

        List<Node> body = dataset(ds, c, 0);
        boolean us = s.options.cleanUltrasound && cleanUltrasound(ds, body);
        if (us) s.ultrasoundCleaned++;

        // The de-identification record (PS3.15 E.1.1; SOP Common module)
        body.add(str(PATIENT_IDENTITY_REMOVED, "CS", "YES"));
        StringBuilder mb = new StringBuilder("DICOM PS3.15 E.1 Basic Profile (Insula)");
        mb.append('\\').append(s.options.shiftDates ? "Dates shifted, intervals kept" : "Dates and times removed");
        if (s.options.keepPatientCharacteristics) mb.append("\\Patient sex, age, size, weight kept");
        if (s.options.keepDescriptions) mb.append("\\Descriptions kept if free of identifiers");
        if (us) mb.append("\\Ultrasound area outside scan regions blacked out");
        body.add(str(DEID_METHOD, "LO", mb.toString()));
        Node codes = new Node(DEID_CODES, "SQ");
        codes.items = new ArrayList<>();
        codes.items.add(code("113100", "Basic Application Confidentiality Profile"));
        if (s.options.shiftDates) codes.items.add(code("113107", "Retain Longitudinal Temporal Information Modified Dates Option"));
        if (s.options.keepPatientCharacteristics) codes.items.add(code("113108", "Retain Patient Characteristics Option"));
        body.add(codes);
        body.add(str(TEMPORAL_MODIFIED, "CS", s.options.shiftDates ? "MODIFIED" : "REMOVED"));
        sort(body);

        if ("YES".equalsIgnoreCase(ds.getString(0x00280301))) s.burnedIn++;
        String cls = ds.getString(0x00080016);
        if (cls == null) cls = ds.getString(0x00020002);
        String sop = ds.getString(0x00080018);
        if (sop == null) sop = ds.getString(0x00020003);
        boolean explicit = ds.deflated || ds.explicit, big = !ds.deflated && ds.bigEndian;
        String ts = ds.deflated ? Dicom.TS_EXPLICIT_LE : ds.transferSyntax;
        byte[] out = encode(body, ds.buf, cls == null ? "" : cls, sop == null ? "" : s.uid(sop), ts, explicit, big);
        s.files++;
        return out;
    }

    static List<Node> code(String value, String meaning) {
        List<Node> it = new ArrayList<>();
        it.add(str(0x00080100, "SH", value));
        it.add(str(0x00080102, "SH", "DCM"));
        it.add(str(0x00080104, "LO", meaning));
        return it;
    }

    static List<Node> dataset(Dicom.DataSet ds, Ctx c, int depth) {
        List<Node> out = new ArrayList<>();
        Options o = c.s.options;
        for (Dicom.Element e : ds.map.values()) {
            int tag = e.tag, g = tag >>> 16, el = tag & 0xFFFF;
            if (g == 0x0002 || g == 0xFFFE || g == 0xFFFA || el == 0) continue;
            if ((g & 1) == 1) { privateElement(ds, e, c, out); continue; }
            if ((g & 0xFF00) == 0x5000 || (g & 0xFF00) == 0x6000 || g == 0x4008) continue;
            if (depth == 0 && (tag == PATIENT_IDENTITY_REMOVED || tag == DEID_METHOD || tag == DEID_CODES || tag == TEMPORAL_MODIFIED)) continue;
            String rule = RULES.get(tag);
            String vr = vrOf(e, rule);
            char a = rule == null ? 0 : rule.charAt(0);
            if (a == 'p') a = o.keepPatientCharacteristics ? 'K' : 'X';
            else if (a == 'q') a = o.keepPatientCharacteristics ? 'K' : 'Z';
            else if (a == 'C') a = o.keepDescriptions ? 'C' : 'X';
            switch (a) {
                case 'X': break;
                case 'Z': { Node n = new Node(tag, vr); if (vr.equals("SQ")) n.items = new ArrayList<>(); else n.val = new byte[0]; out.add(n); break; }
                case 'D': out.add(str(tag, vr, tag == 0x00100010 ? c.patientName : tag == 0x00100020 ? c.patientId : "ANONYMIZED")); break;
                case 'U': out.add(str(tag, "UI", remapList(ds.str(tag), c.s))); break;
                case 'C': { String v = ds.str(tag); if (v.isEmpty() || clean(v, c)) out.add(copy(e, vr)); break; }
                case 'K': out.add(copy(e, vr)); break;
                default: generic(ds, e, vr, c, depth, out);
            }
        }
        return out;
    }

    /** Rules by value representation, for attributes not in the table. */
    static void generic(Dicom.DataSet ds, Dicom.Element e, String vr, Ctx c, int depth, List<Node> out) {
        int tag = e.tag;
        if (e.fragments != null) { Node n = copy(e, vr); n.encapsulated = true; out.add(n); return; }
        List<Dicom.DataSet> items = items(ds, e);
        if (items != null) {
            Node n = new Node(tag, "SQ");
            n.items = new ArrayList<>();
            for (Dicom.DataSet it : items) n.items.add(dataset(it, c, depth + 1));
            out.add(n);
            return;
        }
        if (vr.equals("UN")) {
            // Not in the file (Implicit VR) or any dictionary here: recognise UIDs and dates by their values.
            String v = e.length > 0 && e.length <= 1024 && ds.printable(e) ? Dicom.trim(new String(ds.buf, e.offset, e.length, Dicom.LATIN1)) : "";
            if (uidList(v)) vr = "UI";
            else if (v.matches("(18|19|20|21)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])")) vr = "DA";
            // anything else not even the full PS3.6 dictionary knows can't be judged safe (a date with a time, a
            // name, free text), so it is left out rather than copied
            else return;
        }
        switch (vr) {
            case "PN": { Node n = new Node(tag, vr); n.val = new byte[0]; out.add(n); return; }
            case "UI":
                if (CLASS_UIDS.contains(tag)) { out.add(copy(e, vr)); return; }
                out.add(str(tag, vr, remapList(e.length <= 0 ? "" : new String(ds.buf, e.offset, e.length, Dicom.LATIN1), c.s)));
                return;
            case "DA": case "DT": case "TM": {
                if (c.s.options.shiftDates && vr.equals("TM")) { out.add(copy(e, vr)); return; }
                String v = e.length <= 0 ? "" : Dicom.trim(new String(ds.buf, e.offset, e.length, Dicom.LATIN1));
                String r = !c.s.options.shiftDates ? "" : vr.equals("DA") ? shiftDAList(v, c.s.dayShift) : shiftDTList(v, c.s.dayShift);
                out.add(str(tag, vr, r));
                return;
            }
            case "LT": case "ST": case "UT": case "UR": case "AE": return;
            default: out.add(copy(e, vr));
        }
    }

    /** Insula's own 3D state block is kept (view settings and tissue map); its UID reference and time stamp are de-identified. */
    static void privateElement(Dicom.DataSet ds, Dicom.Element e, Ctx c, List<Node> out) {
        if (!insulaBlock(ds, e.tag)) return;
        int el = e.tag & 0xFFFF, sub = el & 0xFF;
        boolean creator = el <= 0xFF;
        String vr = e.vr != null && !e.vr.equals("UN") ? e.vr : creator || sub == (VrtStore.T_REF & 0xFF) ? "LO" : "OB";
        if (!creator && sub == (VrtStore.T_REF & 0xFF)) { out.add(str(e.tag, vr, remapList(ds.str(e.tag), c.s))); return; }
        if (!creator && sub == (VrtStore.T_JSON & 0xFF)) {
            if (e.length <= 0) return;
            try {
                JSONObject o = new JSONObject(new String(ds.buf, e.offset, e.length, UTF8).trim());
                if (o.has("series")) o.put("series", c.s.uid(o.optString("series")));
                if (o.has("created")) o.put("created", c.s.shiftMillis(o.optLong("created")));
                out.add(bytes(e.tag, vr, pad(o.toString().getBytes(UTF8), (byte) ' ')));
            } catch (Exception ex) { /* unreadable settings: leave them out */ }
            return;
        }
        out.add(copy(e, vr));
    }

    /** True for the private creator element "INSULA_VRT" and the elements in its block. */
    static boolean insulaBlock(Dicom.DataSet ds, int tag) {
        int g = tag >>> 16, el = tag & 0xFFFF;
        if (el < 0x0010) return false;
        int creatorTag = el <= 0x00FF ? tag : (g << 16) | (el >> 8);
        Dicom.Element c = ds.get(creatorTag);
        if (c == null || c.length <= 0) return false;
        String v = new String(ds.buf, c.offset, c.length, Dicom.LATIN1).trim();
        return VrtStore.CREATOR.equals(v);
    }

    /** The element's VR: from the file (Explicit VR), else from the profile table or the dictionary. */
    static String vrOf(Dicom.Element e, String rule) {
        String vr = e.vr;
        boolean ok = vr != null && vr.length() == 2 && Dicom.Parser.isVR((byte) vr.charAt(0), (byte) vr.charAt(1));
        if (ok && !vr.equals("UN")) return vr;
        if (rule != null) return rule.substring(1);
        String d = Dicom.Dict.vr(e.tag);
        return d == null ? "UN" : d;
    }

    /** Items of a sequence, including one stored as UN (Implicit VR files, or an unknown VR in Explicit VR files). */
    static List<Dicom.DataSet> items(Dicom.DataSet ds, Dicom.Element e) {
        if (e.items != null) return e.items;
        if (e.fragments != null || e.length < 8 || !"UN".equals(e.vr)) return null;
        byte[] b = ds.buf;
        int o = e.offset;
        // Item tag (FFFE,E000) in little endian, as UN content is always encoded (PS3.5 6.2.2)
        if ((b[o] & 255) != 0xFE || (b[o + 1] & 255) != 0xFF || b[o + 2] != 0 || (b[o + 3] & 255) != 0xE0) return null;
        Dicom.Element seq = new Dicom.Element();
        seq.items = new ArrayList<>();
        try { new Dicom.Parser(b, false, false).parseItems(seq, ds, o, o + e.length, 1); } catch (Exception ex) { return null; }
        return seq.items.isEmpty() ? null : seq.items;
    }

    /** True when a description holds none of the patient's identifiers, no date, and no long number. */
    static boolean clean(String v, Ctx c) {
        String l = v.toLowerCase(Locale.ROOT);
        for (String id : c.identifiers) if (l.contains(id)) return false;
        return !DATE_LIKE.matcher(v).find();
    }

    static boolean uidList(String v) {
        if (v.length() < 8) return false;
        for (String p : v.split("\\\\")) {
            p = p.trim();
            if (p.length() < 8 || p.indexOf('.') < 0 || p.indexOf('.') == p.lastIndexOf('.')) return false;
            for (int i = 0; i < p.length(); i++) { char ch = p.charAt(i); if (ch != '.' && (ch < '0' || ch > '9')) return false; }
        }
        return true;
    }

    static String remapList(String v, Session s) {
        v = Dicom.trim(v);
        if (v.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        for (String p : v.split("\\\\")) b.append(b.length() == 0 ? "" : "\\").append(s.uid(p.trim()));
        return b.toString();
    }

    // ---------------- dates ----------------

    static String shiftDAList(String v, int days) {
        if (v.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        boolean first = true;
        for (String p : v.split("\\\\", -1)) {
            if (!first) b.append('\\');
            first = false;
            int dash = p.indexOf('-');
            b.append(dash >= 0 ? shiftDA(p.substring(0, dash), days) + "-" + shiftDA(p.substring(dash + 1), days) : shiftDA(p, days));
        }
        String r = b.toString();
        return r.replace("\\", "").replace("-", "").isEmpty() ? "" : r;
    }

    /** YYYYMMDD (or the old YYYY.MM.DD) moved by days; "" if it isn't a date. */
    static String shiftDA(String v, int days) {
        v = v == null ? "" : v.trim().replace(".", "");
        if (!v.matches("\\d{8}")) return "";
        int y = Integer.parseInt(v.substring(0, 4)), m = Integer.parseInt(v.substring(4, 6)), d = Integer.parseInt(v.substring(6, 8));
        if (m < 1 || m > 12 || d < 1 || d > 31) return "";
        GregorianCalendar cal = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.ROOT);
        cal.clear();
        cal.set(y, m - 1, d);
        cal.add(GregorianCalendar.DAY_OF_MONTH, days);
        return String.format(Locale.ROOT, "%04d%02d%02d", cal.get(GregorianCalendar.YEAR), cal.get(GregorianCalendar.MONTH) + 1, cal.get(GregorianCalendar.DAY_OF_MONTH));
    }

    static String shiftDTList(String v, int days) {
        if (v.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        boolean first = true;
        for (String p : v.split("\\\\", -1)) { if (!first) b.append('\\'); first = false; b.append(shiftDT(p.trim(), days)); }
        String r = b.toString();
        return r.replace("\\", "").isEmpty() ? "" : r;
    }

    /** A DT value with its date part moved; the time of day and UTC offset are kept. Partial dates keep their precision. */
    static String shiftDT(String v, int days) {
        if (v.length() >= 8 && v.substring(0, 8).matches("\\d{8}")) {
            String d = shiftDA(v.substring(0, 8), days);
            return d.isEmpty() ? "" : d + v.substring(8);
        }
        if (v.matches("\\d{6}")) { String d = shiftDA(v + "15", days); return d.isEmpty() ? "" : d.substring(0, 6); }
        if (v.matches("\\d{4}")) { String d = shiftDA(v + "0701", days); return d.isEmpty() ? "" : d.substring(0, 4); }
        return "";
    }

    // ---------------- ultrasound pixels ----------------

    /**
     * Blacks out everything outside the Sequence of Ultrasound Regions in uncompressed ultrasound images, where scanners
     * draw the patient's name, ID, date, and institution. Returns true if pixels were changed.
     */
    static boolean cleanUltrasound(Dicom.DataSet ds, List<Node> body) {
        Dicom.Element px = ds.get(Dicom.PIXEL_DATA);
        Dicom.Element re = ds.get(0x00186011);
        if (px == null || px.fragments != null || px.length <= 0 || re == null) return false;
        List<Dicom.DataSet> regions = items(ds, re);
        if (regions == null || regions.isEmpty()) return false;
        int rows = ds.getInt(0x00280010, 0), cols = ds.getInt(0x00280011, 0), spp = ds.getInt(0x00280002, 1);
        int bits = ds.getInt(0x00280100, 8), stored = ds.getInt(0x00280101, bits), frames = Math.max(1, ds.getInt(0x00280008, 1));
        int planar = ds.getInt(0x00280006, 0), sign = ds.getInt(0x00280103, 0);
        String pi = ds.str(0x00280004).toUpperCase(Locale.ROOT);
        if (rows <= 0 || cols <= 0 || (bits != 8 && bits != 16) || sign != 0) return false;
        boolean mono = pi.equals("MONOCHROME2") || pi.equals("MONOCHROME1");
        boolean rgb = pi.equals("RGB"), ybr = pi.equals("YBR_FULL");
        if (!((mono && spp == 1) || ((rgb || (ybr && bits == 8)) && spp == 3))) return false;
        int bpp = bits / 8;
        long frameBytes = (long) rows * cols * spp * bpp;
        if (frameBytes * frames > px.length) return false;
        boolean[] keep = new boolean[rows * cols];
        int kept = 0;
        for (Dicom.DataSet r : regions) {
            int x0 = Math.max(0, r.getInt(0x00186018, -1)), y0 = Math.max(0, r.getInt(0x0018601A, -1));
            int x1 = Math.min(cols - 1, r.getInt(0x0018601C, -1)), y1 = Math.min(rows - 1, r.getInt(0x0018601E, -1));
            if (x1 < x0 || y1 < y0) continue;
            for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) if (!keep[y * cols + x]) { keep[y * cols + x] = true; kept++; }
        }
        if (kept == 0 || kept == rows * cols) return false;
        byte[] p = java.util.Arrays.copyOfRange(ds.buf, px.offset, px.offset + px.length);
        int maxv = (1 << Math.min(16, stored)) - 1;
        byte[] black = new byte[spp * bpp];
        if (pi.equals("MONOCHROME1")) {
            if (bpp == 1) black[0] = (byte) maxv;
            else if (ds.bigEndian) { black[0] = (byte) (maxv >> 8); black[1] = (byte) maxv; }
            else { black[0] = (byte) maxv; black[1] = (byte) (maxv >> 8); }
        } else if (ybr) { black[1] = (byte) 128; black[2] = (byte) 128; }
        int plane = rows * cols * bpp;
        for (int f = 0; f < frames; f++) {
            int base = (int) (f * frameBytes);
            for (int i = 0; i < rows * cols; i++) {
                if (keep[i]) continue;
                for (int s = 0; s < spp; s++)
                    for (int k = 0; k < bpp; k++)
                        p[planar == 1 && spp > 1 ? base + s * plane + i * bpp + k : base + (i * spp + s) * bpp + k] = black[s * bpp + k];
            }
        }
        for (Node n : body) if (n.tag == Dicom.PIXEL_DATA) { n.val = p; n.off = -1; return true; }
        return false;
    }

    // ---------------- encoding ----------------

    static Node str(int tag, String vr, String v) {
        return bytes(tag, vr, pad(v.getBytes(Dicom.LATIN1), vr.equals("UI") ? (byte) 0 : (byte) ' '));
    }

    static Node bytes(int tag, String vr, byte[] v) { Node n = new Node(tag, vr); n.val = v; return n; }

    static Node copy(Dicom.Element e, String vr) {
        Node n = new Node(e.tag, vr);
        n.off = e.offset;
        n.len = Math.max(0, e.length);
        return n;
    }

    static byte[] pad(byte[] v, byte p) {
        if ((v.length & 1) == 0) return v;
        byte[] r = java.util.Arrays.copyOf(v, v.length + 1);
        r[v.length] = p;
        return r;
    }

    static void sort(List<Node> l) {
        Collections.sort(l, new Comparator<Node>() {
            public int compare(Node a, Node b) { return Long.compare(a.tag & 0xFFFFFFFFL, b.tag & 0xFFFFFFFFL); }
        });
    }

    static final class Enc {
        final ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 16);
        final byte[] src;
        final boolean explicit, big;
        Enc(byte[] src, boolean explicit, boolean big) { this.src = src; this.explicit = explicit; this.big = big; }

        void u16(int v) { if (big) { o.write(v >> 8); o.write(v); } else { o.write(v); o.write(v >> 8); } }
        void u32(int v) { if (big) { o.write(v >>> 24); o.write(v >>> 16); o.write(v >>> 8); o.write(v); } else { o.write(v); o.write(v >>> 8); o.write(v >>> 16); o.write(v >>> 24); } }
        void tag(int t) { u16(t >>> 16); u16(t & 0xFFFF); }

        void header(int tag, String vr, int len) {
            tag(tag);
            if (!explicit || (tag >>> 16) == 0xFFFE) { u32(len); return; }
            if (vr == null || vr.length() != 2 || !Dicom.Parser.isVR((byte) vr.charAt(0), (byte) vr.charAt(1))) vr = "UN";
            boolean lng = Dicom.Parser.longVR(vr);
            if (!lng && (len < 0 || len > 0xFFFF)) { vr = "UN"; lng = true; }
            o.write(vr.charAt(0)); o.write(vr.charAt(1));
            if (lng) { o.write(0); o.write(0); u32(len); } else u16(len);
        }

        void all(List<Node> l) { for (Node n : l) node(n); }

        void node(Node n) {
            if (n.items != null) {
                header(n.tag, "SQ", -1);
                for (List<Node> it : n.items) { tag(0xFFFEE000); u32(-1); all(it); tag(0xFFFEE00D); u32(0); }
                tag(0xFFFEE0DD); u32(0);
                return;
            }
            if (n.encapsulated) {
                header(n.tag, "OB", -1);
                o.write(src, n.off, n.len);
                int e = n.off + n.len;
                boolean ended = n.len >= 8 && (src[e - 8] & 255) == 0xFE && (src[e - 7] & 255) == 0xFF && (src[e - 6] & 255) == 0xDD && (src[e - 5] & 255) == 0xE0;
                if (!ended) { tag(0xFFFEE0DD); u32(0); }
                return;
            }
            if (n.val != null) { header(n.tag, n.vr, n.val.length); o.write(n.val, 0, n.val.length); return; }
            header(n.tag, n.vr, n.len);
            o.write(src, n.off, n.len);
        }
    }

    /** A Part 10 file: preamble, a new File Meta group (always Explicit VR Little Endian), then the data set. */
    static byte[] encode(List<Node> body, byte[] src, String cls, String sop, String ts, boolean explicit, boolean big) {
        Enc meta = new Enc(src, true, false);
        meta.node(bytes(0x00020001, "OB", new byte[]{0, 1}));
        meta.node(str(0x00020002, "UI", cls));
        meta.node(str(0x00020003, "UI", sop));
        meta.node(str(0x00020010, "UI", ts));
        meta.node(str(0x00020012, "UI", Dimse.IMPL_CLASS));
        meta.node(str(0x00020013, "SH", Dimse.IMPL_VERSION));
        byte[] m = meta.o.toByteArray();
        Enc out = new Enc(src, explicit, big);
        out.o.write(new byte[128], 0, 128);
        out.o.write('D'); out.o.write('I'); out.o.write('C'); out.o.write('M');
        Enc gl = new Enc(src, true, false);
        gl.node(bytes(0x00020000, "UL", new byte[]{(byte) m.length, (byte) (m.length >>> 8), (byte) (m.length >>> 16), (byte) (m.length >>> 24)}));
        byte[] g = gl.o.toByteArray();
        out.o.write(g, 0, g.length);
        out.o.write(m, 0, m.length);
        out.all(body);
        return out.o.toByteArray();
    }

    private Anonymizer() { }
}
