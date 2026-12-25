/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Desktop entry point (Windows, macOS, Linux). */
public final class DeskMain {
    static final String VERSION = version();
    static BufferedImage logoImage;

    /** Windows: dark title bars on every window (Java 22+; older runtimes keep the system colour). */
    static void darkTitleBars() {
        if (!DeskPlatform.isWindows()) return;
        java.lang.reflect.Method m;
        try { m = Class.forName("com.insula.dicomviewer.DarkTitle").getMethod("apply", java.awt.Window.class); } catch (Throwable t) { return; }
        final java.lang.reflect.Method fm = m;
        java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (e.getID() != java.awt.event.WindowEvent.WINDOW_OPENED) return;
            java.awt.Window w = ((java.awt.event.WindowEvent) e).getWindow();
            if (w instanceof java.awt.Frame && ((java.awt.Frame) w).isUndecorated()) return;
            if (w instanceof java.awt.Dialog && ((java.awt.Dialog) w).isUndecorated()) return;
            try { fm.invoke(null, w); } catch (Throwable ignored) { }
        }, java.awt.AWTEvent.WINDOW_EVENT_MASK);
    }

    public static void main(String[] args) {
        System.setProperty("sun.java2d.uiScale.enabled", "true");
        if (System.getProperty("os.name", "").toLowerCase().contains("linux") && System.getProperty("sun.java2d.opengl") == null)
            System.setProperty("sun.java2d.xrender", "true");
        DeskPlatform p = new DeskPlatform();
        // high-DPI screens: the desktop's scaling (Linux) or the size chosen in Settings, before any window opens
        try { DeskScale.apply(p.prefs("insula")); } catch (Throwable ignored) { }
        Platform.set(p);
        DeskLog.install();
        DeskTicker.readReducedMotion();
        darkTitleBars();
        // Windows: Direct3D drawing misplaces transformed images on some graphics drivers at fractional display scaling
        // (125%, 150%), so software drawing is the default. Settings › Viewer › Hardware-accelerated drawing turns it back on.
        if (DeskPlatform.isWindows() && System.getProperty("sun.java2d.d3d") == null && !p.prefs("insula").getBoolean("gpu_drawing", false))
            System.setProperty("sun.java2d.d3d", "false");
        Library.init(p.data, p.cache);
        Store.migrateLegacy(null);
        final DeskLaunch.Request req = DeskLaunch.parse(args);
        // One Insula per data folder: two copies would each rewrite the settings from their own memory (losing PACS
        // profiles and albums) and keep separate libraries. A later launch hands its files, links and study requests
        // to the running window (or just brings it to the front) and stops here.
        if (!DeskLaunch.acquireLock()) {
            for (int i = 0; i < 40; i++) {   // the first copy may still be starting: give it up to 10 s to listen
                if (DeskLaunch.handOff(req)) { System.exit(0); return; }
                try { Thread.sleep(250); } catch (InterruptedException ignored) { }
            }
            javax.swing.JOptionPane.showMessageDialog(null, "Insula is already running, but its window isn't answering. Close it (or end it in Task Manager / Activity Monitor), then open Insula again.", "Insula DICOM Viewer", javax.swing.JOptionPane.WARNING_MESSAGE);
            System.exit(1);
            return;
        }
        // listen before building the window, so files opened together in Explorer all reach this copy
        DeskLaunch.listen(r -> DeskLaunch.handle(DeskLibrary.instance, r));
        final List<File> open = req.files;
        if (Desktop.isDesktopSupported()) {
            try {
                Desktop.getDesktop().setOpenFileHandler(e -> SwingUtilities.invokeLater(() -> {
                    if (DeskLibrary.instance != null && Library.scanned) DeskActions.openFromSystem(DeskLibrary.instance, e.getFiles());
                    else open.addAll(e.getFiles());
                }));
            } catch (Throwable ignored) { }
            try {
                Desktop.getDesktop().setOpenURIHandler(e -> SwingUtilities.invokeLater(() -> {
                    DeskLaunch.Request r = DeskLaunch.parse(new String[]{e.getURI().toString()});
                    if (DeskLibrary.instance != null && Library.scanned) DeskLaunch.handle(DeskLibrary.instance, r);
                }));
            } catch (Throwable ignored) { }
            try { Desktop.getDesktop().setAboutHandler(e -> DeskAbout.open(DeskLibrary.instance)); } catch (Throwable ignored) { }
            try { Desktop.getDesktop().setPreferencesHandler(e -> DeskSettings.open(DeskLibrary.instance)); } catch (Throwable ignored) { }
        }
        SwingUtilities.invokeLater(() -> {
            DeskUi.install();
            if (Taskbar.isTaskbarSupported()) try { Taskbar.getTaskbar().setIconImage(logo(256)); } catch (Throwable ignored) { }
            DeskLibrary lib = new DeskLibrary();
            lib.setVisible(true);
            Thread t = new Thread(() -> {
                Library.scan((done, total, msg) -> { });
                SwingUtilities.invokeLater(() -> {
                    lib.refresh();
                    DeskLaunch.ready(lib);
                    if (!DeskActions.prefs().getBoolean("disclaimer", false)) welcome(lib, open.isEmpty());
                    if (!open.isEmpty()) DeskActions.openFromSystem(lib, open);
                    else if (!req.isEmpty()) DeskLaunch.handle(lib, req);
                    DeskLaunch.registerLinks();
                    if (DeskActions.prefs().getBoolean("disclaimer", false)) SwingUtilities.invokeLater(() -> DeskAbout.whatsNewOnce(lib));
                    if (DeskActions.prefs().getBoolean("scp_on", false)) DeskActions.bg(() -> { String err = DeskScp.apply(); if (err != null) DeskActions.ui(() -> DeskUi.toast(lib, "DICOM receiver not started: " + err)); });
                });
            }, "insula-scan");
            t.setDaemon(true);
            t.start();
        });
    }

    static String version() {
        try (java.io.InputStream in = DeskMain.class.getResourceAsStream("/insula-version.txt")) {
            if (in != null) return new String(Library.readAll(in), "UTF-8").trim();
        } catch (Exception ignored) { }
        String v = DeskMain.class.getPackage() == null ? null : DeskMain.class.getPackage().getImplementationVersion();
        if (v == null) v = System.getProperty("insula.version");
        return v == null ? "dev" : v;
    }

    static BufferedImage logo(int size) {
        if (logoImage == null) {
            try { logoImage = ImageIO.read(DeskMain.class.getResource("/logo.png")); } catch (Exception ignored) { }
            if (logoImage == null) logoImage = new DeskIcons("layers", 256, DeskUi.ACCENT).image();
        }
        BufferedImage b = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = b.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        // Step down in halves for a clean small icon.
        Image src = logoImage;
        int w = logoImage.getWidth();
        while (w / 2 >= size) {
            w /= 2;
            BufferedImage h = new BufferedImage(w, w, BufferedImage.TYPE_INT_ARGB);
            Graphics2D hg = h.createGraphics();
            hg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            hg.drawImage(src, 0, 0, w, w, null);
            hg.dispose();
            src = h;
        }
        g.drawImage(src, 0, 0, size, size, null);
        g.dispose();
        return b;
    }

    static List<Image> icons() {
        List<Image> l = new ArrayList<>();
        for (int s : new int[]{16, 24, 32, 48, 64, 128, 256}) l.add(logo(s));
        return l;
    }

    /** First run: what the app is, and confirming it isn't for primary diagnosis. */
    static void welcome(DeskLibrary lib, boolean offerActions) {
        JDialog d = new JDialog(lib, "Welcome to Insula", Dialog.ModalityType.APPLICATION_MODAL);
        d.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        JPanel c = DeskUi.col();
        c.setOpaque(true);
        c.setBackground(DeskUi.BG);
        c.setBorder(new EmptyBorder(28, 34, 24, 34));
        JLabel logo = new JLabel(new ImageIcon(logo(88)));
        logo.setAlignmentX(0.5f);
        c.add(logo);
        JLabel t = DeskUi.title("Welcome to Insula", 26);
        t.setAlignmentX(0.5f);
        t.setBorder(new EmptyBorder(14, 0, 4, 0));
        c.add(t);
        JLabel st = DeskUi.label("A free DICOM viewer that keeps your images on this computer.", 15, DeskUi.SUB);
        st.setAlignmentX(0.5f);
        c.add(st);
        c.add(Box.createVerticalStrut(18));
        feature(c, "import", DeskUi.WARN, "Open studies from anywhere", "Files, ZIPs, patient CDs, USB drives, download links, and hospital PACS. Or drop them onto the window.");
        feature(c, "layers", DeskUi.VALUE, "Read them comfortably", "Smooth scrolling, window presets, measurements, MPR and 3D, and side-by-side comparison with prior studies.");
        feature(c, "lock", DeskUi.GOOD, "Private by design", "No accounts, ads, or tracking. Nothing leaves the computer unless you share it.");
        DeskUi.Card warn = new DeskUi.Card(new BorderLayout(0, 6), DeskUi.alpha(DeskUi.WARN, 0x26), 16);
        warn.setBorder(new EmptyBorder(14, 16, 12, 16));
        warn.add(DeskUi.title("Not a medical device", 16), BorderLayout.NORTH);
        ((JLabel) warn.getComponent(0)).setForeground(DeskUi.WARN);
        JLabel wb = new JLabel("<html><div style='width:430px'>" + DeskUi.esc(Notices.MEDICAL.brief) + "</div></html>");
        wb.setFont(DeskUi.font(14, Font.PLAIN));
        wb.setForeground(DeskUi.TEXT);
        JPanel wc = DeskUi.col();
        wb.setAlignmentX(0);
        wc.add(wb);
        wc.add(Box.createVerticalStrut(4));
        JLabel more = DeskUi.link("Read the full notice", () -> DeskUi.fullNotice(d, Notices.MEDICAL));
        more.setAlignmentX(0);
        wc.add(more);
        warn.add(wc, BorderLayout.CENTER);
        JCheckBox ok = new JCheckBox("I understand Insula must not be used for primary diagnosis");
        ok.setOpaque(false);
        warn.add(ok, BorderLayout.SOUTH);
        warn.setAlignmentX(0.5f);
        warn.setMaximumSize(new Dimension(560, 200));
        c.add(Box.createVerticalStrut(8));
        c.add(warn);
        JPanel br = new JPanel(new GridLayout(1, 2, 10, 0));
        br.setOpaque(false);
        final int[] choice = {-1};
        DeskUi.Btn demo = DeskUi.primary("Explore with a demo study", "cube", e -> { choice[0] = 0; d.dispose(); });
        DeskUi.Btn imp = DeskUi.btn("Import my own studies", "import", e -> { choice[0] = 1; d.dispose(); });
        demo.setEnabled(false);
        imp.setEnabled(false);
        ok.addActionListener(e -> { demo.setEnabled(ok.isSelected()); imp.setEnabled(ok.isSelected()); demo.repaint(); imp.repaint(); });
        br.add(demo);
        br.add(imp);
        br.setBorder(new EmptyBorder(20, 0, 8, 0));
        br.setAlignmentX(0.5f);
        br.setMaximumSize(new Dimension(560, 64));
        c.add(br);
        JLabel note = DeskUi.label("The demo is a synthetic CT head phantom, not a real patient, as a prior and a current study.", 12.5f, DeskUi.SUB);
        note.setAlignmentX(0.5f);
        c.add(note);
        d.getRootPane().registerKeyboardAction(e -> System.exit(0), KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.addWindowListener(new java.awt.event.WindowAdapter() { public void windowClosing(java.awt.event.WindowEvent e) { System.exit(0); } });
        d.setContentPane(c);
        d.pack();
        d.setLocationRelativeTo(lib);
        d.setVisible(true);
        DeskActions.prefs().edit().putBoolean("disclaimer", true).apply();
        if (!offerActions) return;
        if (choice[0] == 0) lib.demo(); else if (choice[0] == 1) lib.importMenu(lib.getContentPane());
    }

    static void feature(JPanel parent, String icon, Color color, String title, String body) {
        JPanel r = new JPanel(new BorderLayout(14, 0));
        r.setOpaque(false);
        r.setBorder(new EmptyBorder(8, 0, 8, 0));
        DeskUi.Card b = new DeskUi.Card(new GridBagLayout(), new Color(color.getRed(), color.getGreen(), color.getBlue(), 0x33), 40);
        b.setPreferredSize(new Dimension(40, 40));
        b.add(new JLabel(DeskUi.icon(icon, 22, color)));
        JPanel bw = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        bw.setOpaque(false);
        bw.add(b);
        r.add(bw, BorderLayout.WEST);
        JPanel col = DeskUi.col();
        col.add(DeskUi.title(title, 16));
        JLabel l = new JLabel("<html><div style='width:400px'>" + DeskUi.esc(body) + "</div></html>");
        l.setFont(DeskUi.font(14, Font.PLAIN));
        l.setForeground(DeskUi.SUB);
        col.add(l);
        r.add(col, BorderLayout.CENTER);
        r.setAlignmentX(0.5f);
        r.setMaximumSize(new Dimension(560, 120));
        r.setPreferredSize(new Dimension(560, r.getPreferredSize().height));
        parent.add(r);
    }
}
