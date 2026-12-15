/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;

/** PET/CT fusion on files from tests/python/make_fusion.py (-Dsamples=dir). */
public class FusionTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    public static void main(String[] a) throws Exception {
        File dir = new File(System.getProperty("samples"));
        String work = System.getProperty("work", "tests/.work");
        Library.init(new File(work, "fus-files"), new File(work, "fus-cache"));
        for (File f : dir.listFiles()) Library.add(Library.ImageInfo.from(f, Dicom.parse(Library.readFile(f))));
        Library.Study st = null;
        for (Library.Study s : Library.studies) if ("FUS1".equals(s.patientId)) st = s;
        Library.Series ct = null, pt = null;
        for (Library.Series s : st.series) if ("CT".equals(s.modality)) ct = s; else pt = s;
        check(Fusion.candidates(st, ct).size() == 1 && Fusion.candidates(st, ct).get(0) == pt, "the PET series is offered for fusion onto the CT");
        Fusion f = new Fusion(new SliceProvider.SeriesProvider(pt));
        double expectSuv = 40000.0 * 70000 / 370e6;
        System.out.printf("   SUV factor %.6e, default window %s%n", f.suv, f.windowLabel());
        check(Math.abs(f.suv - 70000 / 370e6) < 1e-12 && f.windowLabel().equals("SUV 0.0–5.0"), "SUV known (no decay, ADMIN); default window SUV 0–5");
        SliceProvider cp = new SliceProvider.SeriesProvider(ct);
        int k = -1;
        for (int i = 0; i < cp.count(); i++) if (Math.abs(cp.position(i)[2] - 15) < 0.01) k = i;
        RawImage ci = cp.image(k);
        int[] px = new int[ci.w * ci.h];
        ci.render(px, 40, 400, false);
        int grey = px[0];
        f.setWindow(0, 10);
        f.blend(px, ci.w, ci.h, 1, cp.position(k), cp.orientation(k), ci.rowSp, ci.colSp);
        // Sphere centre (20, -10) is pixel (52, 22) on the CT; a point 20 mm away is (32, 22).
        int hot = px[22 * 64 + 52], far = px[22 * 64 + 20], edge = 0;
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) if (px[y * 64 + x] != grey) edge++;
        System.out.printf("   centre #%06X, far #%06X, grey #%06X; %d coloured pixels (sphere cross-section ≈ %.0f)%n", hot & 0xFFFFFF, far & 0xFFFFFF, grey & 0xFFFFFF, edge, Math.PI * 36);
        check(((hot >> 16) & 255) > ((hot) & 255) + 60, "the sphere is coloured (hot iron, SUV 7.6 in a 0–10 window: yellow) at its centre");
        check(far == grey, "background uptake (SUV 0.38) stays transparent");
        check(edge > 80 && edge < 200, "coloured area matches the 12 mm sphere at this level");
        String v = f.valueAt(20, -10, 15);
        check(v != null && v.equals(String.format(java.util.Locale.ROOT, "SUV %.2f", expectSuv)), "probe over the sphere reads " + v + " (expected SUV " + String.format(java.util.Locale.ROOT, "%.2f", expectSuv) + ")");
        check(f.valueAt(20, -10, 200) == null, "outside the PET's slices: no value");
        // Coronal MPR plane through the sphere: the overlay follows the base plane.
        Volume vol = Volume.build(ct, null);
        PlaneProvider cor = new PlaneProvider(ct, vol, 1);
        int ck = cor.indexFor(new double[]{20, -10, 15});
        RawImage co = cor.image(ck);
        int[] cpx = new int[co.w * co.h];
        co.render(cpx, 40, 400, false);
        int g2 = cpx[0];
        f.blend(cpx, co.w, co.h, 1, cor.position(ck), cor.orientation(ck), co.rowSp, co.colSp);
        int n2 = 0;
        for (int i = 0; i < cpx.length; i++) if (cpx[i] != g2) n2++;
        check(n2 > 40, "fusion on a coronal MPR plane colours the sphere too (" + n2 + " pixels)");
        System.out.println(fails == 0 ? "FUSION OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
