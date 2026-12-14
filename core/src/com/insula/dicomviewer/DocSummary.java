/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.List;

/**
 * Readable summaries of DICOM objects without pixels: structured reports (including radiation dose reports and key
 * object selections), presentation states, encapsulated PDFs, and anything else, so a CD's "no image" objects can be
 * read instead of only inspected as tags.
 */
final class DocSummary {
    private DocSummary() { }

    static final int CONTENT_SEQ = 0x0040A730, CONCEPT_NAME = 0x0040A043, VALUE_TYPE = 0x0040A040, TEXT_VALUE = 0x0040A160,
            MEASURED = 0x0040A300, NUMERIC = 0x0040A30A, UNITS = 0x004008EA, CONCEPT_CODE = 0x0040A168, DATETIME = 0x0040A120,
            DATE = 0x0040A121, TIME = 0x0040A122, PNAME = 0x0040A123, UIDREF = 0x0040A124, CODE_MEANING = 0x00080104,
            CODE_VALUE = 0x00080100, RELATIONSHIP = 0x0040A010, COMPLETION = 0x0040A491, VERIFICATION = 0x0040A493,
            ENCAPSULATED = 0x00420011, MIME = 0x00420012, DOC_TITLE = 0x00420010, SOP_CLASS = 0x00080016;

    static final class Doc {
        String title = "", kind = "", text = "";
        /** The embedded PDF (or other document) bytes, when there is one. */
        byte[] document;
        String mime;
    }

    static Doc summarize(Dicom.DataSet ds) {
        Doc d = new Doc();
        String sop = ds.str(SOP_CLASS), mod = ds.str(0x00080060);
        StringBuilder b = new StringBuilder();
        String desc = first(ds.str(0x0008103E), ds.str(0x00081030));
        line(b, "Date", fmtDate(first(ds.str(0x00080023), ds.str(0x00080021), ds.str(0x00080020))) + " " + fmtTime(first(ds.str(0x00080033), ds.str(0x00080031))));
        line(b, "Made by", join(ds.str(0x00080070), ds.str(0x00081090), ds.str(0x00181020)));
        if (sop.startsWith("1.2.840.10008.5.1.4.1.1.88") || "SR".equals(mod)) {
            d.kind = sop.equals("1.2.840.10008.5.1.4.1.1.88.67") || sop.equals("1.2.840.10008.5.1.4.1.1.88.68") ? "Radiation dose report"
                    : sop.equals("1.2.840.10008.5.1.4.1.1.88.59") ? "Key images selection" : "Structured report";
            d.title = first(codeMeaning(ds, CONCEPT_NAME), desc, d.kind);
            line(b, "Status", join(ds.str(COMPLETION).toLowerCase(java.util.Locale.ROOT), ds.str(VERIFICATION).toLowerCase(java.util.Locale.ROOT)));
            b.append('\n');
            Dicom.Element e = ds.get(CONTENT_SEQ);
            if (e != null && e.items != null) for (Dicom.DataSet it : e.items) item(b, it, 0);
        } else if (sop.startsWith("1.2.840.10008.5.1.4.1.1.11") || "PR".equals(mod)) {
            d.kind = "Presentation state";
            d.title = first(ds.str(0x00700080), desc, d.kind);
            line(b, "Description", ds.str(0x00700081));
            line(b, "Created by", ds.str(0x00700084));
            int series = count(ds, 0x00081115);
            line(b, "Applies to", series > 0 ? series + " series" : "");
            int g = count(ds, 0x00700001);
            line(b, "Annotations", g > 0 ? g + " layer" + (g == 1 ? "" : "s") + " of text or graphics" : "");
            Dicom.DataSet voi = ds.item(0x00283110, 0);
            if (voi != null && voi.has(0x00281050)) line(b, "Window", "level " + voi.str(0x00281050) + ", width " + voi.str(0x00281051));
            b.append("\nInsula shows the images themselves; it doesn't yet apply presentation states.");
        } else if (ds.has(ENCAPSULATED)) {
            d.mime = first(ds.str(MIME), "application/pdf");
            d.kind = d.mime.contains("pdf") ? "PDF document" : "Document (" + d.mime + ")";
            d.title = first(ds.str(DOC_TITLE), desc, d.kind);
            Dicom.Element e = ds.get(ENCAPSULATED);
            if (e != null && e.length > 0 && e.offset + e.length <= ds.buf.length) {
                int n = e.length;
                // the value is padded to an even length; a PDF ends at its last %%EOF
                d.document = java.util.Arrays.copyOfRange(ds.buf, e.offset, e.offset + n);
                line(b, "Size", Library.fmtSize(n));
            }
            b.append("\nSave the document to open it in a PDF reader.");
        } else {
            d.kind = sopName(sop);
            d.title = first(desc, d.kind);
            line(b, "Type", d.kind);
            line(b, "Modality", mod);
            b.append("\nThis object has no image. DICOM tags show everything it contains.");
        }
        d.text = b.toString().trim();
        return d;
    }

    /** One content item, indented by depth: "Name: value" lines, with containers as headings. */
    static void item(StringBuilder b, Dicom.DataSet it, int depth) {
        if (depth > 12) return;
        String type = it.str(VALUE_TYPE), name = codeMeaning(it, CONCEPT_NAME), value = "";
        switch (type) {
            case "TEXT": value = it.str(TEXT_VALUE); break;
            case "NUM": {
                Dicom.DataSet m = it.item(MEASURED, 0);
                if (m != null) {
                    String unit = codeValue(m, UNITS), um = codeMeaning(m, UNITS);
                    if ("1".equals(unit) || "{ratio}".equals(unit)) unit = "";
                    value = (m.str(NUMERIC) + " " + (unit.isEmpty() ? "" : unit.length() <= 8 ? unit : um)).trim();
                }
                break;
            }
            case "CODE": value = codeMeaning(it, CONCEPT_CODE); break;
            case "DATETIME": value = fmtDate(it.str(DATETIME)) + " " + fmtTime(it.str(DATETIME).length() > 8 ? it.str(DATETIME).substring(8) : ""); break;
            case "DATE": value = fmtDate(it.str(DATE)); break;
            case "TIME": value = fmtTime(it.str(TIME)); break;
            case "PNAME": value = it.str(PNAME).replace('^', ' ').trim(); break;
            case "UIDREF": value = it.str(UIDREF); break;
            case "IMAGE": value = "(image reference)"; break;
            default: break;
        }
        StringBuilder ind = new StringBuilder();
        for (int i = 0; i < depth; i++) ind.append("   ");
        boolean container = "CONTAINER".equals(type);
        if (container) { if (!name.isEmpty()) b.append(depth == 0 && b.length() > 0 && !b.toString().endsWith("\n\n") ? "\n" : "").append(ind).append(name.toUpperCase(java.util.Locale.ROOT).equals(name) ? name : depth == 0 ? name.toUpperCase(java.util.Locale.ROOT) : name).append('\n'); }
        else if (!name.isEmpty() || !value.trim().isEmpty()) b.append(ind).append(name.isEmpty() ? "" : name + ": ").append(value.trim()).append('\n');
        Dicom.Element e = it.get(CONTENT_SEQ);
        if (e != null && e.items != null) for (Dicom.DataSet c : e.items) item(b, c, depth + (container || !name.isEmpty() ? 1 : 0));
    }

    static String codeMeaning(Dicom.DataSet ds, int seq) { Dicom.DataSet c = ds.item(seq, 0); return c == null ? "" : c.str(CODE_MEANING); }
    static String codeValue(Dicom.DataSet ds, int seq) { Dicom.DataSet c = ds.item(seq, 0); return c == null ? "" : c.str(CODE_VALUE); }
    static int count(Dicom.DataSet ds, int seq) { Dicom.Element e = ds.get(seq); return e == null || e.items == null ? 0 : e.items.size(); }

    static void line(StringBuilder b, String k, String v) { if (v != null && !v.trim().isEmpty()) b.append(k).append(": ").append(v.trim()).append('\n'); }

    static String first(String... s) { for (String x : s) if (x != null && !x.trim().isEmpty()) return x.trim(); return ""; }

    static String join(String... s) {
        List<String> l = new ArrayList<>();
        for (String x : s) if (x != null && !x.trim().isEmpty()) l.add(x.trim());
        StringBuilder b = new StringBuilder();
        for (String x : l) b.append(b.length() == 0 ? "" : ", ").append(x);
        return b.toString();
    }

    static String fmtDate(String d) {
        if (d == null || d.length() < 8) return d == null ? "" : d;
        return d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8);
    }

    static String fmtTime(String t) {
        if (t == null || t.length() < 4) return "";
        return t.substring(0, 2) + ":" + t.substring(2, 4);
    }

    static String sopName(String sop) {
        if (sop.startsWith("1.2.840.10008.5.1.4.1.1.481")) return "Radiotherapy object";
        if (sop.equals("1.2.840.10008.5.1.4.1.1.66.4")) return "Segmentation";
        if (sop.equals("1.2.840.10008.5.1.4.1.1.66")) return "Raw data";
        if (sop.startsWith("1.2.840.10008.5.1.4.1.1.9")) return "Waveform (ECG or other)";
        if (sop.equals("1.2.840.10008.5.1.4.1.1.66.1")) return "Spatial registration";
        return sop.isEmpty() ? "DICOM object" : "DICOM object (" + sop + ")";
    }

    /** The series of a study with no pixels (reports, documents, presentation states). */
    static List<Library.Series> nonImage(Library.Study s) {
        List<Library.Series> out = new ArrayList<>();
        for (Library.Series se : s.series) if (se.slices().isEmpty() && !se.images.isEmpty()) out.add(se);
        return out;
    }

    /** Summaries of every object in these series, in order. */
    static List<Doc> read(List<Library.Series> series) {
        List<Doc> out = new ArrayList<>();
        for (Library.Series se : series)
            for (Library.ImageInfo i : se.images) {
                try { out.add(summarize(Dicom.parse(Library.readFile(i.file)))); }
                catch (Exception e) { Doc d = new Doc(); d.title = se.label(); d.kind = "Unreadable"; d.text = "This file couldn't be read: " + e.getMessage(); out.add(d); }
            }
        return out;
    }
}
