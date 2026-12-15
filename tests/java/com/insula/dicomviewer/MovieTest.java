/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.*;

/** Keyframe camera paths and the MJPEG AVI writer (args[0] = output .avi, checked by ffprobe in run_tests.sh). */
public class MovieTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }
    static double diff(double[] a, double[] b) { double m = 0; for (int i = 0; i < a.length; i++) m = Math.max(m, Math.abs(a[i] - b[i])); return m; }

    public static void main(String[] a) throws Exception {
        VrtState.Camera c = new VrtState.Camera();
        c.rotate(0.7, -0.4);
        double[] R = c.R.clone(), q = new double[4], R2 = new double[9];
        Movie.toQuat(R, q); Movie.fromQuat(q, R2);
        check(diff(R, R2) < 1e-9, "camera orientation survives the quaternion round trip");
        Movie.Key k0 = Movie.key(c);
        VrtState.Camera c2 = new VrtState.Camera();
        c2.leftSide(); c2.zoom = 2.5; c2.panX = 0.3;
        Movie.Key k1 = Movie.key(c2);
        List<Movie.Key> ks = Arrays.asList(k0, k1);
        int n = Movie.frames(2, 2, 25);
        VrtState.Camera t = new VrtState.Camera();
        Movie.at(ks, 0, n, t);
        boolean startOk = diff(t.R, R) < 1e-9 && Math.abs(t.zoom - 1.25) < 1e-9;
        Movie.at(ks, n - 1, n, t);
        check(startOk && diff(t.R, c2.R) < 1e-9 && Math.abs(t.zoom - 2.5) < 1e-9 && Math.abs(t.panX - 0.3) < 1e-9, "the path starts and ends exactly on the keyframes (" + n + " frames for a 2 s move at 25 fps)");
        // Smoothness: consecutive frames never jump more than 3× the average step.
        double[] prev = null; double total = 0, maxStep = 0;
        for (int i = 0; i < n; i++) { Movie.at(ks, i, n, t); if (prev != null) { double d = diff(t.R, prev); total += d; maxStep = Math.max(maxStep, d); } prev = t.R.clone(); }
        check(maxStep < 3 * total / (n - 1), "smooth motion with ease-in and ease-out (largest step " + String.format("%.4f", maxStep) + ")");
        for (int i = 0; i < n; i++) { Movie.at(ks, i, n, t); double det = t.R[0] * (t.R[4] * t.R[8] - t.R[5] * t.R[7]) - t.R[1] * (t.R[3] * t.R[8] - t.R[5] * t.R[6]) + t.R[2] * (t.R[3] * t.R[7] - t.R[4] * t.R[6]); if (Math.abs(det - 1) > 1e-6) { check(false, "every frame is a proper rotation"); break; } }
        // One keyframe: a full turn that ends one step short of the start.
        List<Movie.Key> one = Collections.singletonList(k0);
        int m = Movie.frames(1, 4, 25);
        Movie.at(one, m - 1, m, t);
        VrtState.Camera ref = new VrtState.Camera();
        System.arraycopy(R, 0, ref.R, 0, 9);
        ref.spin(2 * Math.PI * (m - 1) / m);
        check(m == 101 && diff(t.R, ref.R) < 1e-9, "one keyframe: a full turn in " + m + " frames");
        // AVI
        File out = new File(a[0]);
        int w = 64, h = 48;
        try (Movie.Avi avi = new Movie.Avi(out, w, h, 25)) {
            java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
            for (int i = 0; i < 30; i++) {
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) bi.setRGB(x, y, ((x + i * 2) % w) * 4 << 16 | y * 5 << 8);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                javax.imageio.ImageIO.write(bi, "jpeg", bo);
                avi.add(bo.toByteArray());
            }
        }
        check(out.length() > 1000, "AVI written (" + out.length() + " bytes)");
        System.out.println(fails == 0 ? "MOVIE OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
