/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Interface size on high-DPI screens. Windows and macOS report their display scaling to Java, but on Linux Java
 * only reads GDK_SCALE (whole numbers), so at 125%, 150% or 175% Insula came up tiny unless the user set an
 * environment variable. This reads the desktop's own setting before any window opens: the user's choice in
 * Settings › Viewer › Interface size first, then GDK_SCALE / GDK_DPI_SCALE, QT_SCALE_FACTOR, Hyprland, KDE Plasma,
 * GNOME (and other GTK desktops), and the X resources' Xft.dpi. It sets sun.java2d.uiScale, which Java applies to
 * every window, font, and image.
 *
 * Java's Linux toolkit (X11, also under XWayland) scales only by whole numbers: a fractional sun.java2d.uiScale such
 * as 1.5 is ignored and the interface stays at 100%. So on Linux the scale is rounded to a whole number, halves up
 * (125% → 100%, 150% and 175% → 200%), which keeps text from ever being much too small; Windows and macOS get the
 * exact value.
 */
final class DeskScale {
    private DeskScale() { }

    static final String PREF = "ui_scale";
    /** The scale in use and where it came from, for About › This copy. */
    static double used = 1;
    static String source = "system";
    /** On Linux: the desktop's own (possibly fractional) scale before rounding. */
    static double detected = 0;

    /** Called first in main, before AWT starts. */
    static void apply(KV prefs) {
        if (System.getProperty("sun.java2d.uiScale") != null) { source = "command line"; used = parse(System.getProperty("sun.java2d.uiScale")); return; }
        double chosen = prefs == null ? 0 : prefs.getInt(PREF, 0) / 100.0;   // 0: automatic
        double s;
        if (chosen > 0) { s = chosen; source = "Settings"; }
        else if (DeskPlatform.isLinux()) { s = detectLinux(); }
        else return;                                                          // Windows and macOS scale on their own
        if (s <= 0) return;
        s = Math.max(1, Math.min(4, Math.round(s * 4) / 4.0));                 // quarter steps, as desktops offer
        if (DeskPlatform.isLinux()) {
            detected = s;
            s = Math.max(1, Math.floor(s + 0.5));                               // whole numbers only (see above)
        }
        used = s;
        System.setProperty("sun.java2d.uiScale", String.valueOf(s));
    }

    static double detectLinux() {
        String gdk = System.getenv("GDK_SCALE"), gdkDpi = System.getenv("GDK_DPI_SCALE");
        if (gdk != null || gdkDpi != null) {
            double v = (gdk == null ? 1 : parse(gdk)) * (gdkDpi == null ? 1 : parse(gdkDpi));
            if (v > 0) { source = "GDK_SCALE"; return v; }
        }
        double q = parse(System.getenv("QT_SCALE_FACTOR"));
        if (q > 0) { source = "QT_SCALE_FACTOR"; return q; }
        String desk = (String.valueOf(System.getenv("XDG_CURRENT_DESKTOP")) + ":" + System.getenv("DESKTOP_SESSION")).toLowerCase(Locale.ROOT);
        if (System.getenv("HYPRLAND_INSTANCE_SIGNATURE") != null || desk.contains("hyprland")) {
            double h = hyprland();
            if (h > 0) { source = "Hyprland"; return h; }
        }
        if (desk.contains("kde") || System.getenv("KDE_FULL_SESSION") != null) {
            double k = kde();
            if (k > 0) { source = "KDE Plasma"; return k; }
        }
        if (desk.contains("gnome") || desk.contains("unity") || desk.contains("cinnamon") || desk.contains("budgie") || desk.contains("mate") || desk.contains("xfce")) {
            double g = gnome();
            if (g > 0) { source = "desktop settings"; return g; }
        }
        double x = xftDpi();
        if (x > 0) { source = "Xft.dpi"; return x; }
        return 0;
    }

    /** Hyprland: the scale of the focused monitor (hyprctl monitors). */
    static double hyprland() {
        String out = run("hyprctl", "monitors", "-j");
        if (out == null) return 0;
        double best = 0;
        Matcher m = Pattern.compile("\"scale\"\\s*:\\s*([0-9.]+)").matcher(out);
        Matcher f = Pattern.compile("\"focused\"\\s*:\\s*(true|false)").matcher(out);
        while (m.find()) {
            double v = parse(m.group(1));
            boolean focused = f.find() && f.group(1).equals("true");
            if (focused) return v;
            best = Math.max(best, v);
        }
        return best;
    }

    /** KDE Plasma: the global scale (kdeglobals [KScreen] ScaleFactor), else the forced font DPI. */
    static double kde() {
        File cfg = new File(System.getProperty("user.home"), ".config/kdeglobals");
        String txt = read(cfg);
        if (txt != null) {
            Matcher m = Pattern.compile("(?m)^ScaleFactor=([0-9.]+)").matcher(txt);
            if (m.find()) { double v = parse(m.group(1)); if (v > 0) return v; }
            m = Pattern.compile("(?m)^ScreenScaleFactors=[^=]*=([0-9.]+)").matcher(txt);
            if (m.find()) { double v = parse(m.group(1)); if (v > 0) return v; }
        }
        String kcm = read(new File(System.getProperty("user.home"), ".config/kcmfonts"));
        if (kcm != null) {
            Matcher m = Pattern.compile("(?m)^forceFontDPI=([0-9]+)").matcher(kcm);
            if (m.find()) { double v = parse(m.group(1)) / 96.0; if (v > 0) return v; }
        }
        // Plasma on Wayland: the per-screen scale lives in kwinoutputconfig.json
        String kw = read(new File(System.getProperty("user.home"), ".config/kwinoutputconfig.json"));
        if (kw != null) {
            Matcher m = Pattern.compile("\"scale\"\\s*:\\s*([0-9.]+)").matcher(kw);
            double best = 0;
            while (m.find()) best = Math.max(best, parse(m.group(1)));
            if (best > 0) return best;
        }
        return 0;
    }

    /** GNOME and GTK desktops: scaling-factor × text-scaling-factor; GNOME's fractional scaling from monitors.xml. */
    static double gnome() {
        double factor = 0;
        String f = run("gsettings", "get", "org.gnome.desktop.interface", "scaling-factor");
        if (f != null) { Matcher m = Pattern.compile("([0-9]+)\\s*$").matcher(f.trim()); if (m.find()) factor = parse(m.group(1)); }
        if (factor <= 0) {
            String mon = read(new File(System.getProperty("user.home"), ".config/monitors.xml"));
            if (mon != null) {
                Matcher m = Pattern.compile("<primary>yes</primary>[\\s\\S]*?<scale>([0-9.]+)</scale>|<scale>([0-9.]+)</scale>[\\s\\S]*?<primary>yes</primary>").matcher(mon);
                if (m.find()) factor = parse(m.group(1) != null ? m.group(1) : m.group(2));
                else { m = Pattern.compile("<scale>([0-9.]+)</scale>").matcher(mon); if (m.find()) factor = parse(m.group(1)); }
            }
        }
        double text = 1;
        String t = run("gsettings", "get", "org.gnome.desktop.interface", "text-scaling-factor");
        if (t != null) { double v = parse(t.trim()); if (v > 0) text = v; }
        if (factor <= 0 && text == 1) return 0;
        return Math.max(1, factor) * text;
    }

    /** X resources: Xft.dpi / 96 (set by most desktops' font DPI or scaling settings). */
    static double xftDpi() {
        String out = run("xrdb", "-query");
        if (out == null) return 0;
        Matcher m = Pattern.compile("(?m)^Xft\\.dpi:\\s*([0-9.]+)").matcher(out);
        return m.find() ? parse(m.group(1)) / 96.0 : 0;
    }

    static double parse(String s) {
        if (s == null) return 0;
        try { return Double.parseDouble(s.trim().replace(',', '.')); } catch (NumberFormatException e) { return 0; }
    }

    static String read(File f) {
        try { return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null; } catch (Exception e) { return null; }
    }

    /** A short command's output, or null (missing, failed, or slower than 1.5 s). */
    static String run(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            // read on another thread, so a command that hangs (a stuck desktop service) can't hold up start-up:
            // the 1.5 s limit counts from the start, not from when its output ends
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null && sb.length() < 200000) synchronized (sb) { sb.append(line).append('\n'); }
                } catch (Exception ignored) { }
            }, "insula-scale-probe");
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(1500, TimeUnit.MILLISECONDS)) { p.destroyForcibly(); return null; }
            reader.join(300);
            synchronized (sb) { return p.exitValue() == 0 ? sb.toString() : null; }
        } catch (Exception e) { return null; }
    }
}
