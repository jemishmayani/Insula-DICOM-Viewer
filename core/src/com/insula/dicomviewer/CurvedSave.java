/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.List;

/**
 * Saves a curved MPR (the straightened reformat along a drawn path) as a DICOM series in the study: one image per
 * sideways offset, as on screen. The images are derived secondary captures with calibrated pixel spacing (so
 * measurements on them are in mm) but no patient-space position, because a curved plane has none.
 */
final class CurvedSave {
    private CurvedSave() { }

    interface Progress { void update(int done, int total); }

    /** Returns the number of images added. */
    static int save(Library.Series series, Volume vol, List<double[]> path, double[] up, double step, int pages, double slabMm, int slabMode,
                    double wc, double ww, String desc, Progress p) throws Exception {
        if (path.size() < 2) throw new Exception("Draw a curve first.");
        Dicom.DataSet src = Library.parsedFile(series.first().file);
        String seriesUid = DicomWriter.newUid(), cls = "1.2.840.10008.5.1.4.1.1.7";
        int seriesNo = 900;
        for (Library.Series s : series.study.series) seriesNo = Math.max(seriesNo, s.number + 1);
        int[] stats = new int[3];
        for (int i = 0; i < pages; i++) {
            double off = (i - pages / 2) * step;
            RawImage im = vol.curved(path, up, step, off, slabMm, slabMode);
            DicomWriter w = new DicomWriter();
            String sop = DicomWriter.newUid();
            w.str(0x00080005, "CS", src.str(0x00080005));
            w.str(0x00080008, "CS", "DERIVED\\SECONDARY\\CURVED MPR");
            w.str(0x00080016, "UI", cls);
            w.str(0x00080018, "UI", sop);
            for (int tag : new int[]{0x00080020, 0x00080030, 0x00080050, 0x00080080, 0x00081030, 0x00100030, 0x00100040, 0x00101010, 0x00200010})
                if (src.has(tag)) w.str(tag, Dicom.Dict.vr(tag), src.str(tag));
            w.str(0x00080060, "CS", series.modality);
            w.str(0x00080064, "CS", "WSD");
            w.str(0x0008103E, "LO", desc);
            w.str(0x00100010, "PN", src.str(0x00100010));
            w.str(0x00100020, "LO", src.str(0x00100020));
            if (slabMode != Volume.THIN) w.ds(0x00180050, slabMm);
            w.str(0x0020000D, "UI", src.str(0x0020000D));
            w.str(0x0020000E, "UI", seriesUid);
            w.str(0x00200011, "IS", String.valueOf(seriesNo));
            w.str(0x00200013, "IS", String.valueOf(i + 1));
            w.str(0x00204000, "LT", String.format(java.util.Locale.ROOT, "Curved MPR, offset %+.1f mm from the drawn path", off));
            w.us(0x00280002, 1);
            w.str(0x00280004, "CS", "MONOCHROME2");
            w.us(0x00280010, im.h);
            w.us(0x00280011, im.w);
            w.ds(0x00280030, im.rowSp > 0 ? im.rowSp : step, im.colSp > 0 ? im.colSp : step);
            w.us(0x00280100, 16); w.us(0x00280101, 16); w.us(0x00280102, 15); w.us(0x00280103, 1);
            w.ds(0x00281050, wc);
            w.ds(0x00281051, ww);
            w.ds(0x00281052, 0);
            w.ds(0x00281053, 1);
            if (vol.ct) w.str(0x00281054, "LO", "HU");
            short[] px = new short[im.pix.length];
            for (int q = 0; q < px.length; q++) px[q] = (short) Math.max(-32768, Math.min(32767, im.pix[q]));
            w.pixels16(px);
            Library.importBytes(w.toBytes(cls, sop), stats);
            if (p != null) p.update(i + 1, pages);
        }
        return stats[0];
    }
}
