/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.SwingUtilities;

/**
 * Calls something on the UI thread once per screen refresh while it runs: playing a stack, turning the 3D view, zooming
 * to a new place. Swing's own timer waits a whole number of milliseconds after each call and rounds to about 16 ms on
 * Windows, which is uneven at 30 or 60 pictures a second.
 */
final class DeskTicker {
    final Runnable tick;
    private volatile Thread thread;

    DeskTicker(Runnable tick) { this.tick = tick; }

    static double now() { return System.nanoTime() / 1e6; }

    /** Milliseconds between two refreshes of the main screen. */
    static double period() {
        int hz = 0;
        try { hz = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDisplayMode().getRefreshRate(); } catch (Throwable ignored) { }
        return 1000.0 / (hz < 30 ? 60 : Math.min(144, hz));
    }

    boolean running() { return thread != null; }

    void start() {
        if (thread != null) return;
        final double period = period();
        final AtomicBoolean queued = new AtomicBoolean();
        Thread t = new Thread("insula-ticker") {
            public void run() {
                double due = now();
                while (thread == this) {
                    // Skipped while the last call is still waiting: a busy UI thread isn't given a backlog.
                    if (queued.compareAndSet(false, true)) SwingUtilities.invokeLater(() -> { queued.set(false); if (thread == this) tick.run(); });
                    due = Math.max(due + period, now());
                    try {
                        double left;
                        // In short sleeps: Windows wakes up on time only from those.
                        while (thread == this && (left = due - now()) > 0.3) TimeUnit.MICROSECONDS.sleep((long) (Math.min(left, left > 3 ? left - 2 : left) * 1000));
                    } catch (InterruptedException e) { return; }
                }
            }
        };
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY + 1);
        thread = t;
        t.start();
    }

    void stop() { thread = null; }

    // ---------------- less motion ----------------
    /** Reads the system's reduced-motion setting in the background; when it can't be read, motion stays on. */
    static void readReducedMotion() {
        Thread t = new Thread(() -> Motion.reduced = systemReduced(), "insula-motion");
        t.setDaemon(true);
        t.start();
    }

    static boolean systemReduced() {
        try {
            if (DeskPlatform.isWindows()) {
                // Settings › Accessibility › Visual effects › Animation effects is bit 1 of byte 4 of this mask
                String m = value(ask("reg", "query", "HKCU\\Control Panel\\Desktop", "/v", "UserPreferencesMask"));
                return m.length() >= 10 && (Integer.parseInt(m.substring(8, 10), 16) & 2) == 0;
            }
            if (System.getProperty("os.name", "").toLowerCase().contains("mac"))
                return ask("defaults", "read", "com.apple.universalaccess", "reduceMotion").trim().equals("1");
            return ask("gsettings", "get", "org.gnome.desktop.interface", "enable-animations").trim().equals("false");
        } catch (Throwable e) { return false; }
    }

    /** The last word of a reg query answer: the value. */
    static String value(String out) {
        String[] w = out.trim().split("\\s+");
        return w[w.length - 1];
    }

    private static String ask(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        p.getOutputStream().close();
        if (!p.waitFor(3, TimeUnit.SECONDS)) { p.destroyForcibly(); return ""; }
        String s = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        return p.exitValue() == 0 ? s : "";
    }
}
