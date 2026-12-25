/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * Timing of everything that moves, shared by the phone and the computer app: playing a stack, momentum after a flick,
 * zooming to a new place, and how finely to draw while something is being dragged. It decides when and how coarsely to
 * draw, never what: every slice is shown whole, one at a time and in order.
 */
final class Motion {
    private Motion() { }

    /** The system asks for less motion: things then go straight to where they'd end. Set by each app. */
    static volatile boolean reduced;

    /** How long a view takes to reach a new zoom or a panel to open, in ms. */
    static final int MOVE_MS = 200;

    /** Fast start, soft landing: 0..1 to 0..1. */
    static double ease(double t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        double u = 1 - t;
        return 1 - u * u * u;
    }

    /** Zoom and pan on their way to a new place. Zoom moves in equal ratios, so it looks even all the way. */
    static final class Glide {
        double z0, x0, y0, z1, x1, y1, start;
        boolean on;

        void begin(double now, double zoom, double panX, double panY, double toZoom, double toX, double toY) {
            z0 = zoom; x0 = panX; y0 = panY; z1 = toZoom; x1 = toX; y1 = toY; start = now;
            on = Math.abs(z1 / z0 - 1) > 1e-4 || Math.hypot(x1 - x0, y1 - y0) > 0.5;
        }

        /** {zoom, panX, panY} at this time; the exact destination, and on = false, once the time is up. */
        double[] at(double now) {
            double t = reduced ? 1 : (now - start) / MOVE_MS;
            if (t >= 1) { on = false; return new double[]{z1, x1, y1}; }
            double e = ease(t), z = z0 * Math.pow(z1 / z0, e);
            // Pan follows the zoom, so the point the view is zooming to stays on a straight line.
            double k = Math.abs(z1 - z0) < 1e-9 ? e : (z - z0) / (z1 - z0);
            return new double[]{z, x0 + (x1 - x0) * k, y0 + (y1 - y0) * k};
        }
    }

    /**
     * When to show the next frame while a stack plays. The times are kept from the first frame on, so the speed is the
     * one chosen however long each frame takes to draw. A frame that comes late is still shown for its full time and
     * none is left out: playing slows down rather than skip an image.
     */
    static final class Play {
        double due;

        void start(double now, double delay) { due = now + delay; }

        /** True when the next frame should be shown now; early is half the time between screen refreshes. */
        boolean ready(double now, double early) { return now >= due - early; }

        /** The frame that was due is on screen, and stays for delay ms. */
        void shown(double now, double delay) { due = now > due + delay / 2 ? now + delay : due + delay; }
    }

    /**
     * Slices scrolled on after a flick. At most one slice per screen refresh, so every slice passed is really shown,
     * and it runs down to a slow, readable pace instead of stopping dead.
     */
    static final class Fling {
        /** Slices per second, with the direction. */
        double v;
        double part;
        static final double FRICTION = 2.8, STOP = 3;

        void start(double slicesPerSecond) { v = slicesPerSecond; part = 0; }

        boolean moving() { return Math.abs(v) >= STOP; }

        /** Slices to move this refresh, dt seconds after the last: -1, 0 or 1. */
        int step(double dt) {
            if (!moving()) { v = 0; return 0; }
            part += v * Math.min(0.05, dt);
            v *= Math.exp(-Math.min(0.05, dt) * FRICTION);
            if (Math.abs(part) < 1) return 0;
            int s = part > 0 ? 1 : -1;
            part = Math.max(-0.999, Math.min(0.999, part - s));
            return s;
        }
    }

    /**
     * How finely to draw while something is dragged, from how long the last pictures took, so movement keeps up on slow
     * devices and stays sharp on fast ones. Works in samples (pixels, or rays) per picture.
     */
    static final class Pace {
        final double target;
        private double cost;   // ms per sample, smoothed

        Pace(double targetMs) { target = targetMs; }

        void took(double ms, double samples) {
            double c = ms / Math.max(1, samples);
            // quick to notice that a picture got dearer, slower to believe that it got cheaper: no flicker between sizes
            cost = cost == 0 ? c : c > cost ? cost * 0.4 + c * 0.6 : cost * 0.8 + c * 0.2;
        }

        boolean known() { return cost > 0; }

        /** Samples that fit the target time. */
        double samples() { return cost == 0 ? Double.MAX_VALUE : target / cost; }

        /** A share of full width and height between lo and hi, in steps of 0.05, for a picture of so many samples when full. */
        double scale(double full, double lo, double hi, double unknown) {
            if (cost == 0) return Math.max(lo, Math.min(hi, unknown));
            double s = Math.sqrt(samples() / Math.max(1, full));
            return Math.max(lo, Math.min(hi, Math.floor(s * 20 + 1e-6) / 20));
        }

        /** Every how-manieth sample to compute (1 = all, at most max) for a picture of so many samples when full. */
        int stride(double full, int unknown, int max) {
            if (cost == 0) return unknown;
            return Math.max(1, Math.min(max, (int) Math.ceil(Math.sqrt(full / samples()) - 1e-6)));
        }
    }
}
