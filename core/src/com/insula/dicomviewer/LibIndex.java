/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * A start-up index of the library: for each file (by name, size, and modification time) a trimmed copy of its header,
 * without private tags (but for Philips PET scale factors), large binary values, or pixels. Loading the library then reads one compressed file instead
 * of opening every image, and a file that changed or isn't in the index is simply read again. The index is a cache:
 * deleting it only costs one slower start.
 */
final class LibIndex {
    private LibIndex() { }

    static final int MAGIC = 0x494E5832;   // "INX2": also keeps the PET scale factors Philips stores in private tags

    static final class Entry { long len, mtime; byte[] head; }

    static Map<String, Entry> load(File f) {
        Map<String, Entry> m = new HashMap<>();
        if (f == null || !f.isFile()) return m;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(new FileInputStream(f)), 1 << 16))) {
            if (in.readInt() != MAGIC) return m;
            int n = in.readInt();
            for (int i = 0; i < n; i++) {
                String name = in.readUTF();
                Entry e = new Entry();
                e.len = in.readLong(); e.mtime = in.readLong();
                int hl = in.readInt();
                if (hl < 0 || hl > (8 << 20)) return new HashMap<>();
                e.head = new byte[hl];
                in.readFully(e.head);
                m.put(name, e);
            }
        } catch (Exception e) { return new HashMap<>(); }
        return m;
    }

    static void save(File f, Map<String, Entry> m) {
        File tmp = new File(f.getPath() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(new FileOutputStream(tmp)), 1 << 16))) {
            out.writeInt(MAGIC);
            List<Map.Entry<String, Entry>> l = new ArrayList<>(m.entrySet());
            out.writeInt(l.size());
            for (Map.Entry<String, Entry> x : l) {
                out.writeUTF(x.getKey());
                out.writeLong(x.getValue().len); out.writeLong(x.getValue().mtime);
                out.writeInt(x.getValue().head.length);
                out.write(x.getValue().head);
            }
        } catch (Exception e) { tmp.delete(); return; }
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) tmp.delete(); }
    }

    /**
     * The parts of a parsed file the library needs: preamble and file meta group, then every standard (even-group)
     * top-level element except large binary values, then the pixel data element's header (so the file still reads as
     * having pixels). Null for deflated files, whose bytes on disk aren't the parsed buffer.
     */
    static byte[] trim(Dicom.DataSet ds) {
        if (ds.deflated) return null;
        List<Dicom.Element> els = new ArrayList<>(ds.map.values());
        java.util.Collections.sort(els, new java.util.Comparator<Dicom.Element>() {
            public int compare(Dicom.Element a, Dicom.Element b) { return Integer.compare(a.headerOffset, b.headerOffset); }
        });
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(4096);
        if (els.isEmpty()) return null;
        o.write(ds.buf, 0, els.get(0).headerOffset);
        for (Dicom.Element e : els) {
            int group = e.tag >>> 16;
            int end = Math.min(ds.buf.length, e.offset + Math.max(0, e.length));
            if (e.tag == Dicom.PIXEL_DATA) { o.write(ds.buf, e.headerOffset, e.offset - e.headerOffset); break; }
            if (group != 2 && (group & 1) == 1 && !(group == 0x7053 && e.length <= 1024)) continue;   // private, except Philips PET scale factors
            boolean bulk = (e.vr.equals("OB") || e.vr.equals("OW") || e.vr.equals("OF") || e.vr.equals("OD") || e.vr.equals("UN")) && e.length > 1024;
            if (bulk || e.tag == 0x00880200) continue;                        // icons and other large binaries
            if (end < e.headerOffset) continue;
            o.write(ds.buf, e.headerOffset, end - e.headerOffset);
        }
        return o.toByteArray();
    }
}
