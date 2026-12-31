/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileSystemView;

/**
 * Export to CD or USB: one window to choose where (a USB stick or disc drive Insula found, or any folder), what goes
 * on it (the images alone, or the images with a copy of Insula for Windows), and how (anonymized, disc label,
 * README). It shows the size against the free space and a CD or DVD before writing.
 */
final class DeskDisc {
    private DeskDisc() { }

    static final long CD = 700L * 1024 * 1024, DVD = 4700L * 1000 * 1000;

    /** A drive or folder the disc folder can go to. */
    static final class Target {
        final File dir; final String name, kind; final boolean removable;
        Target(File dir, String name, String kind, boolean removable) { this.dir = dir; this.name = name; this.kind = kind; this.removable = removable; }
    }

    /** USB sticks, memory cards and writable disc drives that are plugged in now. */
    static List<Target> removableDrives() {
        List<Target> out = new ArrayList<>();
        try {
            if (DeskPlatform.isWindows()) {
                FileSystemView fsv = FileSystemView.getFileSystemView();
                for (File r : File.listRoots()) {
                    String type = String.valueOf(fsv.getSystemTypeDescription(r)), lower = type.toLowerCase(Locale.ROOT);
                    if (r.getPath().toUpperCase(Locale.ROOT).startsWith("A:")) continue;
                    boolean usb = lower.contains("usb") || lower.contains("removable"), cd = lower.contains("cd") || lower.contains("dvd");
                    if (!usb && !cd) continue;
                    String disp = fsv.getSystemDisplayName(r);
                    out.add(new Target(r, disp == null || disp.isEmpty() ? r.getPath() : disp, cd ? "Disc drive" : "USB drive", true));
                }
            } else {
                String user = System.getProperty("user.name", "");
                File[] bases = DeskPlatform.isMac() ? new File[]{new File("/Volumes")} : new File[]{new File("/media/" + user), new File("/run/media/" + user), new File("/media")};
                for (File b : bases) {
                    File[] l = b.listFiles();
                    if (l == null) continue;
                    for (File f : l) {
                        if (!f.isDirectory() || !f.canWrite()) continue;
                        if (DeskPlatform.isMac() && (f.getName().equals("Macintosh HD") || f.getName().startsWith("Macintosh HD"))) continue;
                        boolean dup = false;
                        for (Target t : out) if (t.dir.equals(f)) dup = true;
                        if (!dup) out.add(new Target(f, f.getName(), "Removable drive", true));
                    }
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    /** The installed Insula for Windows that can be copied onto the disc, or null (with the reason in why[0]). */
    static File viewerSource(String[] why) {
        String app = System.getProperty("jpackage.app-path");
        if (!DeskPlatform.isWindows()) { why[0] = "Available in the Windows app: the copy on the disc runs on Windows PCs."; return null; }
        if (app == null) { why[0] = "Available when Insula is installed with the Windows installer (not the plain JAR)."; return null; }
        File dir = new File(app).getParentFile();
        if (dir == null || !dir.isDirectory()) { why[0] = "The installed app folder wasn't found."; return null; }
        return dir;
    }

    static long folderSize(File f) {
        if (f.isFile()) return f.length();
        long n = 0;
        File[] l = f.listFiles();
        if (l != null) for (File k : l) n += folderSize(k);
        return n;
    }

    /** A large clickable choice with an icon, a title and a line under it; looks selected like a radio button. */
    static final class Choice extends JComponent {
        final String icon, title;
        String sub;
        boolean on, hover, enabled = true;
        Runnable click;
        Choice(String icon, String title, String sub) {
            this.icon = icon; this.title = title; this.sub = sub;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                public void mouseExited(MouseEvent e) { hover = false; repaint(); }
                public void mouseClicked(MouseEvent e) { if (enabled && click != null) click.run(); }
            });
        }
        void setSub(String s) { sub = s; revalidate(); repaint(); }
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(DeskUi.font(12.5f, Font.PLAIN));
            int lines = Math.max(1, (fm.stringWidth(sub == null ? "" : sub) + 380) / 420 + 1);
            return new Dimension(460, 44 + lines * fm.getHeight());
        }
        public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            int w = getWidth(), h = getHeight();
            g.setColor(on ? DeskUi.SELECT : hover && enabled ? DeskUi.BTN : DeskUi.CARD);
            g.fill(new RoundRectangle2D.Float(0, 0, w - 1, h - 1, DeskUi.R_LG, DeskUi.R_LG));
            g.setColor(on ? DeskUi.ACCENT : DeskUi.LINE);
            g.setStroke(new BasicStroke(on ? 1.6f : 1f));
            g.draw(new RoundRectangle2D.Float(0.8f, 0.8f, w - 2.6f, h - 2.6f, DeskUi.R_LG, DeskUi.R_LG));
            // radio mark, as in every other radio choice
            int cx = 20, cy = 24;
            g.setStroke(new BasicStroke(1f));
            g.setColor(!enabled ? DeskUi.BAR : on ? DeskUi.BTN_ON : DeskUi.CARD);
            g.fillOval(cx - 8, cy - 8, 16, 16);
            g.setColor(!enabled ? DeskUi.LINE : on ? DeskUi.BTN_ON : DeskUi.TOOL_EDGE_HOVER);
            g.drawOval(cx - 8, cy - 8, 15, 15);
            if (on) { g.setColor(Color.WHITE); g.fillOval(cx - 3, cy - 3, 6, 6); }
            Color fg = enabled ? DeskUi.TEXT : DeskUi.MUTED;
            new DeskIcons(icon, 22, enabled ? (on ? DeskUi.VALUE : DeskUi.SUB) : DeskUi.MUTED).paintIcon(this, g, 40, cy - 11);
            g.setFont(DeskUi.font(14.5f, Font.BOLD));
            g.setColor(fg);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(title, 72, cy - fm.getHeight() / 2 + fm.getAscent());
            g.setFont(DeskUi.font(12.5f, Font.PLAIN));
            g.setColor(DeskUi.SUB);
            fm = g.getFontMetrics();
            int y = cy + 12 + fm.getAscent();
            for (String line : wrap(sub == null ? "" : sub, fm, w - 72 - 16)) { g.drawString(line, 72, y); y += fm.getHeight(); }
            g.dispose();
        }
    }

    static List<String> wrap(String s, FontMetrics fm, int width) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String t = line.length() == 0 ? word : line + " " + word;
            if (fm.stringWidth(t) > width && line.length() > 0) { out.add(line.toString()); line = new StringBuilder(word); }
            else line = new StringBuilder(t);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    /** A bar showing the export's size against a CD, a DVD and the free space where it goes. */
    static final class SizeBar extends JComponent {
        long need, free = -1;
        public Dimension getPreferredSize() { return new Dimension(460, 46); }
        public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, 46); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            int w = getWidth();
            long scale = Math.max(need, free > 0 ? Math.min(free, Math.max(need * 2, DVD)) : DVD);
            g.setColor(DeskUi.BTN);
            g.fill(new RoundRectangle2D.Float(0, 4, w, 10, 10, 10));
            boolean fits = free < 0 || need <= free;
            g.setColor(fits ? DeskUi.ACCENT : DeskUi.BAD);
            g.fill(new RoundRectangle2D.Float(0, 4, Math.max(6, (int) (w * Math.min(1.0, need / (double) scale))), 10, 10, 10));
            g.setFont(DeskUi.font(12, Font.PLAIN));
            FontMetrics fm = g.getFontMetrics();
            for (long mark : new long[]{CD, DVD}) {
                if (mark > scale) continue;
                int x = (int) (w * mark / (double) scale);
                g.setColor(DeskUi.SUB);
                g.drawLine(x, 1, x, 17);
                String t = mark == CD ? "CD" : "DVD";
                g.drawString(t, Math.min(w - fm.stringWidth(t), Math.max(0, x - fm.stringWidth(t) / 2)), 32);
            }
            g.setColor(fits ? DeskUi.TEXT : DeskUi.BAD);
            String l = Library.fmtSize(need) + (free >= 0 ? " of " + Library.fmtSize(free) + " free" : "")
                    + (need <= CD ? " · fits on a CD" : need <= DVD ? " · needs a DVD or a USB stick" : " · needs a USB stick or drive");
            g.drawString(l, 0, 44);
            g.dispose();
        }
    }

    static void open(Component parent, List<Library.Study> studies) {
        if (studies.isEmpty()) return;
        List<Library.ImageInfo> imgs = new ArrayList<>();
        long imgBytes = 0;
        for (Library.Study st : studies) for (Library.Series se : st.series) for (Library.ImageInfo i : se.images) { imgs.add(i); imgBytes += i.file.length(); }
        final long dataBytes = imgBytes;
        boolean teacher = DeskActions.prefs().getBoolean("teacher", false);

        final JDialog d = new JDialog(DeskUi.owner(parent), "Export to CD or USB", Dialog.ModalityType.APPLICATION_MODAL);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(DeskUi.BAR);
        JPanel body = DeskUi.col();
        body.setBorder(new EmptyBorder(18, 22, 10, 22));

        // what is exported
        DeskUi.Card head = new DeskUi.Card(new BorderLayout(14, 0), DeskUi.CARD, 16);
        head.setBorder(new EmptyBorder(12, 14, 12, 14));
        head.add(new JLabel(DeskUi.icon("save", 30, DeskUi.VALUE)), BorderLayout.WEST);
        JPanel hc = DeskUi.col();
        hc.add(DeskUi.title("Export to CD or USB", 18));
        String who = studies.size() == 1 ? studies.get(0).displayName(teacher) : studies.size() + " studies";
        hc.add(DeskUi.label(who + "  ·  " + imgs.size() + " images  ·  " + Library.fmtSize(dataBytes), 13, DeskUi.SUB));
        hc.add(DeskUi.label("A standard DICOM disc (DICOMDIR): any DICOM viewer or PACS opens it.", 12.5f, DeskUi.SUB));
        head.add(hc, BorderLayout.CENTER);
        head.setMaximumSize(new Dimension(Integer.MAX_VALUE, head.getPreferredSize().height));
        body.add(head);

        // where
        body.add(DeskUi.heading("Where"));
        final File[] dest = {null};
        final SizeBar bar = new SizeBar();
        final List<Choice> whereChoices = new ArrayList<>();
        JPanel where = DeskUi.col();
        Runnable[] refreshSize = new Runnable[1];
        List<Target> drives = removableDrives();
        for (Target t : drives) {
            long free = t.dir.getUsableSpace();
            Choice c = new Choice(t.kind.startsWith("Disc") ? "save" : "export", t.name, t.kind + " · " + Library.fmtSize(free) + " free · " + t.dir.getAbsolutePath());
            c.click = () -> { for (Choice x : whereChoices) { x.on = x == c; x.repaint(); } dest[0] = t.dir; refreshSize[0].run(); };
            whereChoices.add(c);
            where.add(c);
            where.add(Box.createVerticalStrut(6));
        }
        Choice folder = new Choice("folder", drives.isEmpty() ? "Choose a folder" : "Another folder",
                drives.isEmpty() ? "No USB stick found. Plug one in and reopen this window, or choose a folder (then burn it to a CD or DVD)." : "A folder on this computer, to burn to a CD or DVD later");
        folder.click = () -> {
            File f = DeskActions.openFolder(d, "Choose an empty folder (or a USB stick) for the disc");
            if (f == null) return;
            for (Choice x : whereChoices) { x.on = x == folder; x.repaint(); }
            dest[0] = f;
            folder.setSub(f.getAbsolutePath() + " · " + Library.fmtSize(f.getUsableSpace()) + " free");
            refreshSize[0].run();
        };
        whereChoices.add(folder);
        where.add(folder);
        body.add(where);

        // what goes on it
        body.add(DeskUi.heading("What goes on it"));
        String[] why = new String[1];
        File viewerDir = viewerSource(why);
        final long[] viewerBytes = {viewerDir == null ? 0 : -1};
        Choice only = new Choice("layers", "Images only", "The study with its DICOMDIR. Smallest; opens in any DICOM viewer, PACS, or Insula.");
        Choice with = new Choice("play", "Images with Insula viewer (Windows)", viewerDir == null ? why[0]
                : "Adds a copy of Insula, START.BAT and AUTORUN.INF, so the disc opens on a Windows PC without installing anything.");
        with.enabled = viewerDir != null;
        final boolean[] withViewer = {false};
        only.on = true;
        only.click = () -> { only.on = true; with.on = false; withViewer[0] = false; only.repaint(); with.repaint(); refreshSize[0].run(); };
        with.click = () -> { only.on = false; with.on = true; withViewer[0] = true; only.repaint(); with.repaint(); refreshSize[0].run(); };
        body.add(only);
        body.add(Box.createVerticalStrut(6));
        body.add(with);

        // options
        body.add(DeskUi.heading("Options"));
        JPanel opts = new DeskUi.Card(null, DeskUi.CARD, 14);
        opts.setLayout(new BoxLayout(opts, BoxLayout.Y_AXIS));
        opts.setBorder(new EmptyBorder(6, 14, 8, 14));
        final boolean[] anon = {false}, readme = {true}, openAfter = {true};
        opts.add(DeskUi.settingRow("Remove patient names and IDs", "Anonymize every image, as for teaching or sharing outside the hospital. Text burned into the pixels stays.",
                new DeskUi.Toggle(false, v -> anon[0] = v)));
        opts.add(DeskUi.settingRow("Add a README", "How to open the images, in a text file at the top of the disc.", new DeskUi.Toggle(true, v -> readme[0] = v)));
        JTextField label = DeskUi.field("MEDICAL IMAGES");
        label.setColumns(16);
        label.setText("MEDICAL IMAGES");
        opts.add(DeskUi.settingRow("Disc name", "Up to 16 letters, shown for the disc.", label));
        opts.add(DeskUi.settingRow("Open the folder when finished", null, new DeskUi.Toggle(true, v -> openAfter[0] = v)));
        for (Component k : opts.getComponents()) ((JComponent) k).setAlignmentX(0);
        body.add(opts);

        body.add(DeskUi.heading("Size"));
        body.add(bar);
        JLabel warn = DeskUi.label(" ", 12.5f, DeskUi.WARN);
        body.add(warn);
        for (Component k : body.getComponents()) ((JComponent) k).setAlignmentX(0);

        DeskUi.Btn go = DeskUi.primary("Export", "save", null);
        refreshSize[0] = () -> {
            long need = dataBytes + 64 * 1024 + (withViewer[0] ? Math.max(0, viewerBytes[0]) : 0);
            bar.need = need;
            bar.free = dest[0] == null ? -1 : dest[0].getUsableSpace();
            bar.repaint();
            String w = dest[0] == null ? "Choose where the disc folder goes." : bar.free >= 0 && need > bar.free ? "There isn't enough free space there." : " ";
            if (withViewer[0] && viewerBytes[0] < 0) w = "Measuring the viewer…";
            warn.setText(w);
            go.setEnabled(dest[0] != null && (bar.free < 0 || need <= bar.free));
        };
        if (viewerDir != null) new Thread(() -> {
            long n = folderSize(viewerDir);
            SwingUtilities.invokeLater(() -> {
                viewerBytes[0] = n;
                with.setSub("Adds a copy of Insula (" + Library.fmtSize(n) + "), START.BAT and AUTORUN.INF, so the disc opens on a Windows PC without installing anything.");
                refreshSize[0].run();
            });
        }, "disc-viewer-size").start();
        if (drives.size() == 1) whereChoices.get(0).click.run(); else refreshSize[0].run();

        JScrollPane sp = DeskUi.scroll(body);
        sp.getViewport().setBackground(DeskUi.BAR);
        sp.setBorder(new EmptyBorder(0, 0, 0, 0));
        root.add(sp, BorderLayout.CENTER);
        JPanel foot = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 10));
        foot.setBackground(DeskUi.BAR);
        foot.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, DeskUi.LINE));
        foot.add(DeskUi.btn("Cancel", null, e -> d.dispose()));
        final boolean[] ok = {false};
        go.action = e -> { if (go.isEnabled()) { ok[0] = true; d.dispose(); } };
        foot.add(go);
        root.add(foot, BorderLayout.SOUTH);
        d.setContentPane(root);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        Rectangle b = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        d.setSize(Math.min(620, b.width - 40), Math.min(820, b.height - 40));
        d.setLocationRelativeTo(DeskUi.owner(parent));
        d.setVisible(true);
        if (!ok[0] || dest[0] == null) return;
        String id = label.getText().trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 _]", "");
        if (id.isEmpty()) id = "MEDICAL IMAGES";
        if (id.length() > 16) id = id.substring(0, 16);
        write(parent, imgs, dest[0], withViewer[0] ? viewerDir : null, anon[0], readme[0], openAfter[0], id);
    }

    /** Writes the disc folder in the background, with progress. viewer: the Insula folder to copy, or null. */
    static void write(Component parent, List<Library.ImageInfo> imgs, File base, File viewer, boolean anonymize, boolean readme, boolean openAfter, String discName) {
        File[] existing = base.listFiles();
        File dir = base;
        if (existing != null && existing.length > 0 && !new File(base, "DICOMDIR").exists()) {
            dir = new File(base, "INSULA_DISC");
            for (int k = 2; dir.exists(); k++) dir = new File(base, "INSULA_DISC_" + k);
        }
        final File out = dir;
        final boolean withViewer = viewer != null;
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Writing the disc folder…");
        pd.setVisible(true);
        DeskActions.bg(() -> {
            String err = null;
            int n = 0;
            try {
                out.mkdirs();
                List<File> files = new ArrayList<>();
                for (Library.ImageInfo i : imgs) files.add(i.file);
                n = DicomDir.write(files, out, discName, (dn, t) -> pd.setMessage((anonymize ? "Anonymizing and copying image " : "Copying image ") + dn + " of " + t, dn * (withViewer ? 70 : 100) / Math.max(1, t)), anonymize);
                if (readme) {
                    String txt = "Images for a DICOM viewer\r\n\r\n"
                            + "This disc holds medical images in the standard DICOM format: the DICOMDIR file lists them and the DICOM folder holds them.\r\n"
                            + "Any DICOM viewer or PACS can open it: open the DICOMDIR file, or import the whole disc.\r\n\r\n"
                            + (withViewer ? "On Windows, open START.BAT (or VIEWER\\Insula DICOM Viewer.exe) to view the images without installing anything.\r\n\r\n" : "")
                            + (anonymize ? "Patient names and IDs have been removed from these images.\r\n\r\n" : "")
                            + "Free viewer: Insula DICOM Viewer, https://github.com/jemishmayani/Insula-DICOM-Viewer\r\n"
                            + "Not for diagnosis unless your clinic has approved the viewer for that use.\r\n";
                    try (FileOutputStream fo = new FileOutputStream(new File(out, "README.TXT"))) { fo.write(txt.getBytes(StandardCharsets.UTF_8)); }
                }
                if (withViewer) {
                    File dst = new File(out, "VIEWER");
                    DeskActions.copyTree(viewer, dst, (dn, t) -> pd.setMessage("Adding the viewer " + dn + " of " + t, 70 + dn * 30 / Math.max(1, t)));
                    // marks the copy as portable: on another computer it shows the disc without saving anything there
                    try (FileOutputStream fo = new FileOutputStream(new File(dst, "insula-portable"))) { fo.write("Insula keeps no data on the computer when started from here.\r\n".getBytes(StandardCharsets.US_ASCII)); }
                    String exe = new File(System.getProperty("jpackage.app-path")).getName();
                    String autorun = "[autorun]\r\nopen=VIEWER\\" + exe + " DICOMDIR\r\nicon=VIEWER\\" + exe + ",0\r\nlabel=" + discName + "\r\naction=View medical images (Insula)\r\n";
                    try (FileOutputStream fo = new FileOutputStream(new File(out, "AUTORUN.INF"))) { fo.write(autorun.getBytes(StandardCharsets.US_ASCII)); }
                    String bat = "@echo off\r\nstart \"\" \"%~dp0VIEWER\\" + exe + "\" \"%~dp0DICOMDIR\"\r\n";
                    try (FileOutputStream fo = new FileOutputStream(new File(out, "START.BAT"))) { fo.write(bat.getBytes(StandardCharsets.US_ASCII)); }
                }
            } catch (Exception e) { err = DeskUi.friendly(e); }
            final String fe = err;
            final int fn = n;
            DeskActions.ui(() -> {
                pd.close();
                if (fe != null) { DeskUi.info(parent, "Couldn't write the disc folder", fe); return; }
                Store.log(null, "share", "Disc folder", fn + " images" + (anonymize ? ", anonymized" : "") + (withViewer ? ", with viewer" : "") + ", " + out.getAbsolutePath(), true);
                DeskUi.info(parent, "Disc folder ready", (fn < imgs.size() ? (imgs.size() - fn) + " of " + imgs.size() + " files could not be copied (damaged, or missing their identifiers). " : "") + fn + " images with a DICOMDIR in " + out.getAbsolutePath() + "."
                        + (withViewer ? " A copy of Insula is in VIEWER (Windows), with START.BAT." : " Other computers can open it with any DICOM viewer.")
                        + " To make a CD or DVD, burn the folder's contents to the top level of the disc."
                        + (anonymize ? " Patient names and IDs were removed." : " Images are not anonymized."));
                if (openAfter) DeskActions.browse(out.toURI().toString());
            });
        });
    }
}
