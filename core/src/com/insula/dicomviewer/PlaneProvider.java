/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.HashSet;
import java.util.Set;

/**
 * A reformatted plane of a series shown in an ordinary viewer viewport (MPR in the viewer): axial, coronal, or sagittal,
 * one slice per pixel step. It reports real patient positions and orientations, so reference lines, triangulation,
 * linked scrolling, measurements in mm, and spine labels work with it like with any series.
 */
final class PlaneProvider implements SliceProvider {
    static final int AXIAL = 0, CORONAL = 1, SAGITTAL = 2;
    static final String[] NAMES = {"Axial", "Coronal", "Sagittal"};
    static final int MAXPX = 1024;

    final Library.Series series;
    final Volume vol;
    final int plane;
    final double[] u, v, n;
    final double step, lo;
    final int count;
    final Set<Integer> keys = new HashSet<Integer>();

    PlaneProvider(Library.Series series, Volume vol, int plane) {
        this.series = series;
        this.vol = vol;
        this.plane = plane;
        // patient axes (LPS): x to the left, y to the back, z to the head; images are viewed in the usual way
        if (plane == AXIAL) { u = new double[]{1, 0, 0}; v = new double[]{0, 1, 0}; }
        else if (plane == CORONAL) { u = new double[]{1, 0, 0}; v = new double[]{0, 0, -1}; }
        else { u = new double[]{0, 1, 0}; v = new double[]{0, 0, -1}; }
        n = Volume.norm(Volume.cross(u, v));
        step = Math.max(vol.minSp, 0.3);
        double[] r = vol.range(n);
        lo = r[0];
        count = Math.max(1, (int) Math.floor((r[1] - r[0]) / step) + 1);
    }

    /** The plane a series was acquired in (from its first image's orientation). */
    static int acquired(Library.Series s) {
        java.util.List<Library.SliceRef> sl = s.slices();
        if (sl.isEmpty()) return AXIAL;
        double[] o = sl.get(0).geo().orient;
        if (o == null || o.length < 6) return AXIAL;
        double nx = o[1] * o[5] - o[2] * o[4], ny = o[2] * o[3] - o[0] * o[5], nz = o[0] * o[4] - o[1] * o[3];
        double ax = Math.abs(nx), ay = Math.abs(ny), az = Math.abs(nz);
        return az >= ax && az >= ay ? AXIAL : ay >= ax ? CORONAL : SAGITTAL;
    }

    Volume.Plane planeAt(int i) {
        double t = lo + i * step;
        return vol.planeThrough(Volume.mul(n, t), u, v, MAXPX);
    }

    /** The slice through a patient point (for switching planes or following another viewport). */
    int indexFor(double[] p) {
        return Math.max(0, Math.min(count - 1, (int) Math.round((Volume.dot(p, n) - lo) / step)));
    }

    public int count() { return count; }

    public RawImage image(int i) {
        RawImage im = vol.reslice(planeAt(i), 0, Volume.THIN);
        return im;
    }

    public double[] orientation(int i) { return new double[]{u[0], u[1], u[2], v[0], v[1], v[2]}; }
    public double[] position(int i) { return planeAt(i).origin; }
    public String frameOfRef() { java.util.List<Library.SliceRef> sl = series.slices(); return sl.isEmpty() ? null : sl.get(0).info.frameOfRef; }

    public String[] patientLines() { return new SliceProvider.SeriesProvider(series).patientLines(); }

    public String[] studyLines() {
        Library.Study s = series.study;
        return new String[]{s.desc, (Library.fmtDate(s.date) + " " + Library.fmtTime(s.time)).trim(), series.modality + "  " + NAMES[plane] + " MPR of " + series.label()};
    }

    public String sliceInfo(int i) { return String.format(java.util.Locale.ROOT, "%s  %.1f mm  ·  reconstructed", NAMES[plane], lo + i * step); }
    public Set<Integer> keyImages() { return keys; }
    public Library.SliceRef ref(int i) { return null; }
    public String seriesName() { return NAMES[plane] + " MPR · " + (series.desc.isEmpty() ? "Series " + series.number : series.desc); }
    public int seriesNumber() { return series.number; }
    public boolean async() { return false; }
    public RawImage peek(int i) { return null; }
    public void load(int i, Library.Done cb) { }
}
