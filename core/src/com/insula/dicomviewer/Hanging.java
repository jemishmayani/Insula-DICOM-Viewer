/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.List;

/**
 * Default layouts when a study opens (simple hanging protocols), each switchable in Settings:
 *  - a prior study of the same patient and modality: side by side with it;
 *  - MR with four or more series: 2 × 2, the first four series;
 *  - CT of the spine or trauma with a thin stack: MPR opens as well.
 */
final class Hanging {
    static final String PRIOR = "hp_prior", GRID = "hp_mr_grid", SPINE_MPR = "hp_spine_mpr";

    static final class Plan {
        Library.Study prior;
        int rows = 1, cols = 1;
        boolean mpr;
        String why = "";
    }

    private Hanging() { }

    static Plan plan(Library.Study s, String type, List<Library.Study> library, KV prefs) {
        Plan p = new Plan();
        if (prefs.getBoolean(PRIOR, true)) {
            for (Library.Study o : Compare.related(s, library)) {
                if ((o.date + o.time).compareTo(s.date + s.time) >= 0) continue;   // only earlier studies
                if (!sharesModality(s, o)) continue;
                p.prior = o; p.rows = 1; p.cols = 2;
                p.why = "Side by side with the prior study of " + Library.fmtDateLong(o.date) + ".";
                break;
            }
        }
        int imageSeries = 0;
        String mod = "";
        for (Library.Series se : s.series) if (!se.slices().isEmpty()) { imageSeries++; if (mod.isEmpty()) mod = se.modality == null ? "" : se.modality; }
        if (p.prior == null && prefs.getBoolean(GRID, true) && "MR".equals(mod) && imageSeries >= 4) {
            p.rows = 2; p.cols = 2;
            p.why = "MR with " + imageSeries + " series: the first four, 2 × 2.";
        }
        if (prefs.getBoolean(SPINE_MPR, true) && "CT".equals(mod) && (StudyType.SPINE.equals(type) || StudyType.C_SPINE.equals(type) || StudyType.TRAUMA.equals(type))) {
            p.mpr = true;
            p.why = (p.why.isEmpty() ? "" : p.why + " ") + "Spine or trauma CT: MPR opens too.";
        }
        return p;
    }

    static boolean sharesModality(Library.Study a, Library.Study b) {
        for (Library.Series x : a.series) for (Library.Series y : b.series)
            if (x.modality != null && x.modality.equals(y.modality) && !x.slices().isEmpty() && !y.slices().isEmpty()) return true;
        return false;
    }
}
