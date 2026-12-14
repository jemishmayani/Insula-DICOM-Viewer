/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Blanks identifying attributes in place (same lengths, so any transfer syntax except deflated works without re-encoding).
 * Also scrubs nested sequences and all private tags, except Insula's own 3D state block (view settings only). UIDs and study dates are kept so series still load together.
 */
public final class Anonymizer {
    static final Map<Integer, String> PHI = new HashMap<>();
    static {
        PHI.put(0x00100010, "ANONYMOUS");  // Patient's Name
        PHI.put(0x00100020, "ANON");       // Patient ID
        PHI.put(0x00100021, "");
        PHI.put(0x00100030, "");           // Birth Date
        PHI.put(0x00100032, "");
        PHI.put(0x00101000, "");
        PHI.put(0x00101001, "");
        PHI.put(0x00101040, "");
        PHI.put(0x00101060, "");
        PHI.put(0x00102154, "");
        PHI.put(0x00102160, "");
        PHI.put(0x001021B0, "");
        PHI.put(0x00104000, "");
        PHI.put(0x00080050, "");           // Accession
        PHI.put(0x00080080, "");           // Institution
        PHI.put(0x00080081, "");
        PHI.put(0x00080090, "");           // Referring physician
        PHI.put(0x00081010, "");
        PHI.put(0x00081040, "");
        PHI.put(0x00081048, "");
        PHI.put(0x00081050, "");
        PHI.put(0x00081060, "");
        PHI.put(0x00081070, "");
        PHI.put(0x00181000, "");           // Device serial
        PHI.put(0x00200010, "");           // Study ID
        PHI.put(0x00321032, "");
        PHI.put(0x00400009, "");
        PHI.put(0x00400253, "");
        PHI.put(0x00204000, "");           // Image comments
    }

    /**
     * Why an image may carry patient details in its pixels, which anonymization can't remove, or null. Ultrasound, screen
     * captures (including scanner dose screens), documents, and photographs usually have the name or ID drawn into the
     * picture, whether or not the file says so.
     */
    public static String burnedInRisk(Library.ImageInfo i) {
        if (i.burnedIn) return "marked as having burned-in text";
        String mod = i.modality == null ? "" : i.modality.toUpperCase(java.util.Locale.ROOT);
        String desc = (i.seriesDesc == null ? "" : i.seriesDesc).toLowerCase(java.util.Locale.ROOT);
        String sop = i.sopClass == null ? "" : i.sopClass;
        if (desc.contains("dose") || desc.contains("patient protocol") || desc.contains("exam summary")) return "dose report or protocol screen";
        if (mod.equals("US") || mod.equals("IVUS")) return "ultrasound";
        if (sop.startsWith("1.2.840.10008.5.1.4.1.1.104")) return "document (PDF)";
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
        for (java.util.Map.Entry<String, Integer> e : n.entrySet()) b.append(b.length() == 0 ? "" : ", ").append(e.getValue()).append(" ").append(e.getKey());
        return b.toString();
    }

    public static List<Library.ImageInfo> withoutBurnedIn(List<Library.ImageInfo> l) {
        List<Library.ImageInfo> out = new java.util.ArrayList<>();
        for (Library.ImageInfo i : l) if (burnedInRisk(i) == null) out.add(i);
        return out;
    }

    public static String burnedInQuestion(int risky, int total, String summary) {
        return risky + " of " + total + " images may show patient details drawn into the picture (" + summary + "). "
                + "Anonymization blanks the DICOM attributes but can't remove text from the pixels.";
    }

    /** @return number of files written; warn[0] set true if any image declares burned-in annotation. */
    public static int writeZip(List<File> files, File out, boolean[] warn, Library.Progress p) throws Exception { return writeZip(files, out, warn, p, null); }

    /** As writeZip, encrypted with AES-256 when password is given (WinZip AE-2; opens in Windows, 7-Zip, macOS). */
    public static int writeZip(List<File> files, File out, boolean[] warn, Library.Progress p, char[] password) throws Exception {
        if (password != null && password.length > 0) {
            AesZip z = new AesZip(new java.io.BufferedOutputStream(new FileOutputStream(out)), password);
            int n = 0, i = 0;
            try {
                for (File f : files) {
                    i++;
                    byte[] data = Library.readFile(f);
                    Dicom.DataSet ds;
                    try { ds = Dicom.parse(data); } catch (Exception e) { continue; }
                    if (ds.deflated) continue;
                    scrub(ds);
                    if ("YES".equalsIgnoreCase(ds.getString(0x00280301))) warn[0] = true;
                    z.put(String.format("IMG%05d.dcm", ++n), data);
                    if (p != null) p.update(i, files.size(), "Anonymizing and encrypting");
                }
            } finally { z.close(); }
            return n;
        }
        ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out));
        int n = 0, i = 0;
        try {
            for (File f : files) {
                i++;
                byte[] data = Library.readFile(f);
                Dicom.DataSet ds;
                try { ds = Dicom.parse(data); } catch (Exception e) { continue; }
                if (ds.deflated) continue;
                scrub(ds);
                if ("YES".equalsIgnoreCase(ds.getString(0x00280301))) warn[0] = true;
                z.putNextEntry(new ZipEntry(String.format("IMG%05d.dcm", ++n)));
                z.write(data);
                z.closeEntry();
                if (p != null) p.update(i, files.size(), "Anonymizing");
            }
        } finally { z.close(); }
        return n;
    }

    static void scrub(Dicom.DataSet ds) {
        for (Dicom.Element e : ds.map.values()) {
            if (e.items != null) { for (Dicom.DataSet it : e.items) scrub(it); continue; }
            if (e.fragments != null || e.length <= 0) continue;
            int g = e.tag >>> 16;
            if (g == 0x0002) continue;
            if ((g & 1) == 1) {
                // Insula's own 3D state block holds only view settings and a tissue map (no patient data); keep it.
                if (insulaBlock(ds, e.tag)) continue;
                fill(ds.buf, e, "", (byte) 0);
                continue;
            }
            String r = PHI.get(e.tag);
            if (r != null) fill(ds.buf, e, r, (byte) ' ');
        }
    }

    /** True for the private creator element "INSULA_VRT" and the elements in its block. */
    static boolean insulaBlock(Dicom.DataSet ds, int tag) {
        int g = tag >>> 16, el = tag & 0xFFFF;
        int creatorTag = el <= 0x00FF ? tag : (g << 16) | (el >> 8);
        Dicom.Element c = ds.get(creatorTag);
        if (c == null || c.length <= 0) return false;
        String v = new String(ds.buf, c.offset, c.length, Dicom.LATIN1).trim();
        return VrtStore.CREATOR.equals(v);
    }

    static void fill(byte[] b, Dicom.Element e, String val, byte pad) {
        byte[] v = val.getBytes(Dicom.LATIN1);
        for (int k = 0; k < e.length; k++) b[e.offset + k] = k < v.length ? v[k] : pad;
    }
}
