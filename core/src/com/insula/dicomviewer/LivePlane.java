/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * The picture of one MPR view: drawn as finely as there's time for while the planes are being moved, and in full as soon
 * as they rest. Both show exactly the same plane; the quick one only computes fewer of its points (Volume.reslice), so
 * lines, labels and measurements stay in place when the full one replaces it. Used on the UI thread, except full().
 */
final class LivePlane {
    final Volume vol;
    /** Two planes are drawn for every move of the crosshair, and the screen refreshes every 16 ms. */
    final Motion.Pace pace = new Motion.Pace(6);
    /** Above this, one full picture is felt as a hitch even when nothing is being dragged (paging with the wheel). */
    static final double HITCH_MS = 20;

    private RawImage img;
    private int stride;
    private Volume.Plane plane;
    private double mm;
    private int mode;

    LivePlane(Volume vol) { this.vol = vol; }

    /** The plane pl as a slab of mm in this mode. moving: a finger or the mouse is moving it. */
    RawImage get(Volume.Plane pl, double slabMm, int slabMode, boolean moving) {
        double full = (double) pl.w * pl.h * vol.slabSamples(slabMm, slabMode);
        boolean quick = moving || (pace.known() && full / pace.samples() * pace.target > HITCH_MS);
        int want = quick ? pace.stride(full, 2, 4) : 1;
        if (img != null && stride <= want && same(plane, pl) && mode == slabMode && (mode == Volume.THIN || mm == slabMm)) return img;
        long t = System.nanoTime();
        RawImage r = vol.reslice(pl, slabMm, slabMode, want);
        pace.took((System.nanoTime() - t) / 1e6, full / (want * (double) want));
        img = r; stride = want; plane = pl; mm = slabMm; mode = slabMode;
        return r;
    }

    /** True while the picture on screen is the quick one. */
    boolean rough() { return img != null && stride > 1; }

    RawImage image() { return img; }

    /** The work that draws the current plane in full, for a background thread. */
    java.util.concurrent.Callable<RawImage> full() {
        final Volume.Plane pl = plane;
        final double t = mm;
        final int m = mode;
        return new java.util.concurrent.Callable<RawImage>() { public RawImage call() { return vol.reslice(pl, t, m, 1); } };
    }

    /** Takes the full picture made for rough; false if the plane has moved on since. */
    boolean improve(RawImage rough, RawImage full) {
        if (img != rough || full == null) return false;
        img = full; stride = 1;
        return true;
    }

    static boolean same(Volume.Plane a, Volume.Plane b) {
        if (a == null || a.w != b.w || a.h != b.h || a.s != b.s) return false;
        for (int i = 0; i < 3; i++) if (a.origin[i] != b.origin[i] || a.u[i] != b.u[i] || a.v[i] != b.v[i]) return false;
        return true;
    }
}
