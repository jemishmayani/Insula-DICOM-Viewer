/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * Triangulation: the point under the pointer in one series, found in another series of the same patient space.
 * Image coordinates follow the viewers' convention: pixel (i, j) covers [i, i+1) × [j, j+1), so its centre is i + 0.5.
 */
public final class Triangulate {
    /** Pixel spacing {column, row} of slice i (mm), from the file, or the fallback. */
    public static double[] spacing(SliceProvider p, int i, double colSp, double rowSp) {
        Library.SliceRef r = p.ref(i);
        if (r != null) {
            Library.Geo g = r.geo();
            if (g != null && g.colSp > 0 && g.rowSp > 0) return new double[]{g.colSp, g.rowSp};
        }
        return colSp > 0 && rowSp > 0 ? new double[]{colSp, rowSp} : null;
    }

    /** Patient coordinates (mm) of the image point (ix, iy) on slice i, or null without position data. */
    public static double[] toPatient(SliceProvider p, int i, double[] sp, double ix, double iy) {
        double[] pos = p.position(i), o = p.orientation(i);
        if (pos == null || o == null || sp == null) return null;
        double u = (ix - 0.5) * sp[0], v = (iy - 0.5) * sp[1];
        return new double[]{pos[0] + u * o[0] + v * o[3], pos[1] + u * o[1] + v * o[4], pos[2] + u * o[2] + v * o[5]};
    }

    /**
     * The slice of p nearest to the patient point P, and P's position on it: {slice, ix, iy, distance from the slice in
     * mm}. Null if the series has no position data.
     */
    public static double[] locate(SliceProvider p, double[] P, double colSp, double rowSp) {
        if (p == null || P == null || p.count() == 0) return null;
        double[] o0 = p.orientation(0);
        if (o0 == null || p.position(0) == null) return null;
        double[] n = Volume.norm(Library.cross(o0));
        int best = Compare.nearest(p, n, Library.dot(P, n));
        if (best < 0) return null;
        double[] pos = p.position(best), o = p.orientation(best);
        double[] sp = spacing(p, best, colSp, rowSp);
        if (pos == null || o == null || sp == null) return null;
        double dx = P[0] - pos[0], dy = P[1] - pos[1], dz = P[2] - pos[2];
        double ix = (dx * o[0] + dy * o[1] + dz * o[2]) / sp[0] + 0.5;
        double iy = (dx * o[3] + dy * o[4] + dz * o[5]) / sp[1] + 0.5;
        double[] nn = Volume.norm(Library.cross(o));
        double dist = Math.abs(dx * nn[0] + dy * nn[1] + dz * nn[2]);
        return new double[]{best, ix, iy, dist};
    }

    private Triangulate() { }
}
