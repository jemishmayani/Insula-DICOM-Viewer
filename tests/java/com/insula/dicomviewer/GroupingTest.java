/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.List;

/** Splitting mixed series into stacks (Grouping), on files from tests/python/make_mixed_series.py (-Dsamples=dir). */
public class GroupingTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    public static void main(String[] a) throws Exception {
        File dir = new File(System.getProperty("samples", "tests/.work/mixed"));
        String work = System.getProperty("work", "tests/.work");
        Library.init(new File(work, "grp-data"), new File(work, "grp-cache"));
        File[] fs = dir.listFiles();
        java.util.Arrays.sort(fs);
        for (File f : fs) Library.add(Library.ImageInfo.from(f, Dicom.parse(Library.readFile(f))));
        Library.Study st = null;
        for (Library.Study s : Library.studies) if ("MIX1".equals(s.patientId)) st = s;
        check(st != null && st.series.size() == 7, "7 series imported");
        java.util.Map<Integer, List<Library.Series>> byNum = new java.util.TreeMap<>();
        for (Library.Series se : st.series) byNum.put(se.number, se.parts());
        for (java.util.Map.Entry<Integer, List<Library.Series>> e : byNum.entrySet()) {
            StringBuilder b = new StringBuilder();
            for (Library.Series p : e.getValue()) b.append("[").append(p.desc).append(": ").append(p.slices().size()).append("] ");
            System.out.println("   series " + e.getKey() + " -> " + b);
        }
        List<Library.Series> p1 = byNum.get(1);
        check(p1.size() == 2 && p1.get(0).slices().size() == 20 && p1.get(1).slices().size() == 3 && p1.get(1).desc.contains("Localizer"), "CT: 20 axial slices first, the 3-plane localizer apart");
        List<Library.Series> p2 = byNum.get(2);
        check(p2.size() == 2 && p2.get(0).slices().size() == 12 && p2.get(1).slices().size() == 12 && p2.get(0).desc.contains("Echo"), "MR dual echo: one stack of 12 per echo");
        List<Library.Series> p3 = byNum.get(3);
        check(p3.size() == 2 && p3.get(0).slices().size() == 10 && (p3.get(0).desc.contains("b=0") || p3.get(0).desc.contains("b=1000")), "DWI: one stack per b-value");
        List<Library.Series> p4 = byNum.get(4);
        check(p4.size() == 3 && p4.get(0).slices().size() == 5 && p4.get(1).slices().size() == 5, "spine: three angled disc stacks of 5");
        check(byNum.get(5).size() == 1 && byNum.get(5).get(0).slices().size() == 40, "dynamic series (same positions over time) stays together");
        check(byNum.get(6).size() == 1 && byNum.get(6).get(0) == st.series.get(5), "a plain series is not split (same object)");
        Library.Series part = p2.get(1);
        check(Library.series(part.uid) == part, "parts can be looked up by their UID (" + part.uid.substring(part.uid.indexOf('#')) + ")");
        check(Library.displaySeries(st).size() == 2 + 2 + 2 + 3 + 1 + 1 + 1, "the viewer lists 12 stacks");
        // A part can be reformatted when it is a clean stack.
        Volume v = Volume.build(p1.get(0), null);
        check(v != null, "the axial part of the CT builds an MPR volume (the localizer no longer blocks it)");
        System.out.println("Time–intensity curve");
        Library.Series perf = byNum.get(7).get(0);
        SliceProvider sp = new SliceProvider.SeriesProvider(perf);
        int cur = -1;
        for (int i = 0; i < sp.count(); i++) { double[] q = sp.position(i); if (q != null && Math.abs(q[2] - 10) < 0.01) { cur = i; break; } }
        Tic.Curve c = Tic.compute(sp, cur, new Ann(Ann.T_ELLIPSE, new float[]{4, 4, 28, 28}), null);
        System.out.println("   " + java.util.Arrays.toString(c.t) + " -> " + java.util.Arrays.toString(c.v));
        System.out.println("   " + c.summary());
        check(c.t.length == 6 && "Time (s)".equals(c.timeLabel) && Math.abs(c.t[5] - 20) < 1e-9, "6 time points at the middle slice only, 0 to 20 s from the acquisition times");
        check(Math.abs(c.v[0] - 101) < 1e-6 && Math.abs(c.v[5] - 351) < 1e-6 && Math.abs(c.peak - 351) < 1e-6 && Math.abs(c.timeToPeak - 20) < 1e-9, "means rise 101 → 351 HU; peak at 20 s");
        check(Math.abs(c.auc - (101 + 351) / 2.0 * 20) < 1e-6, "area under the curve by trapezoids (" + c.auc + ")");
        System.out.println(fails == 0 ? "GROUPING OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
