/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Settings: viewer, MPR, privacy, PACS, backup and transfer, storage. */
final class DeskSettings {
    static final String[] MPR_LAYOUTS = {"Three planes (axial on top)", "Four views with 3D", "Single view"};
    static final int[] MPR_LAYOUT_IDS = {DeskMpr.LAYOUT_THREE, DeskMpr.LAYOUT_FOUR, DeskMpr.LAYOUT_ONE};

    static KV p() { return DeskActions.prefs(); }

    static final String[] SECTIONS = {"Viewer", "MPR and 3D", "Privacy", "PACS", "Backup and transfer", "Storage", "Help", "About"};
    static final String[] SECTION_ICONS = {"layers", "cube", "shield", "server", "export", "folder", "book", "info"};

    static void open(Component parent) { open(parent, null); }

    /** Settings in one window: sections on the left, their settings on the right. section: a name from SECTIONS, or null. */
    /** The open settings window, if any: opening settings again brings it forward on the asked section. */
    static JDialog instance;
    static java.util.function.Consumer<String> show;

    static void open(Component parent, String section) {
        if (instance != null && instance.isDisplayable()) {
            if (section != null && show != null) show.accept(section);
            instance.toFront();
            return;
        }
        // Not modal: guides, the PACS window, notices, and the library stay usable while settings are open, and
        // nothing opened from here closes it.
        final JDialog d = new JDialog(DeskUi.owner(parent), "Insula settings", Dialog.ModalityType.MODELESS);
        instance = d;
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(DeskUi.BAR);
        CardLayout cards = new CardLayout();
        JPanel host = new JPanel(cards);
        host.setBackground(DeskUi.BAR);
        JPanel nav = DeskUi.col();
        nav.setOpaque(true);
        nav.setBackground(DeskUi.BG);
        nav.setBorder(new EmptyBorder(14, 8, 14, 8));
        JPanel brand = new JPanel(new BorderLayout(10, 0));
        brand.setOpaque(false);
        brand.setBorder(new EmptyBorder(0, 8, 14, 8));
        brand.add(new JLabel(new ImageIcon(DeskMain.logo(34))), BorderLayout.WEST);
        JPanel bt = DeskUi.col();
        bt.add(DeskUi.title("Settings", 16));
        bt.add(DeskUi.label("Insula " + DeskMain.VERSION, 12, DeskUi.SUB));
        brand.add(bt, BorderLayout.CENTER);
        brand.setAlignmentX(0);
        brand.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
        nav.add(brand);
        final SecItem[] items = new SecItem[SECTIONS.length];
        final JLabel storage = new JLabel(storageText());
        for (int i = 0; i < SECTIONS.length; i++) {
            final int k = i;
            items[i] = new SecItem(SECTION_ICONS[i], SECTIONS[i], () -> { for (SecItem x : items) x.setOn(x == items[k]); cards.show(host, SECTIONS[k]); });
            items[i].setAlignmentX(0);
            nav.add(items[i]);
            JComponent page = page(d, d, SECTIONS[i], storage);
            JScrollPane sp = DeskUi.scroll(page);
            sp.getViewport().setBackground(DeskUi.BAR);
            sp.setBorder(new EmptyBorder(0, 0, 0, 0));
            host.add(sp, SECTIONS[i]);
        }
        nav.add(Box.createVerticalGlue());
        nav.setPreferredSize(new Dimension(220, 10));
        root.add(nav, BorderLayout.WEST);
        root.add(host, BorderLayout.CENTER);
        JPanel foot = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 10));
        foot.setBackground(DeskUi.BAR);
        foot.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, DeskUi.LINE));
        foot.add(DeskUi.primary("Done", null, e -> d.dispose()));
        root.add(foot, BorderLayout.SOUTH);
        show = sec -> { for (int i = 0; i < SECTIONS.length; i++) if (SECTIONS[i].equalsIgnoreCase(sec)) items[i].click.run(); };
        items[0].click.run();
        if (section != null) show.accept(section);
        d.setContentPane(root);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        Rectangle b = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        d.setSize(Math.min(940, b.width - 40), Math.min(700, b.height - 40));
        d.setLocationRelativeTo(DeskUi.owner(parent));
        d.addWindowListener(new java.awt.event.WindowAdapter() {
            public void windowClosed(java.awt.event.WindowEvent e) { if (instance == d) { instance = null; show = null; } applyChanges(); }
        });
        d.setVisible(true);
    }

    /** Settings that change what other windows show (teacher mode, series panel…) take effect at once. */
    static void applyChanges() {
        if (DeskLibrary.instance != null) DeskLibrary.instance.refresh();
        for (DeskViewer v : DeskViewer.OPEN.values()) { v.teacher = p().getBoolean("teacher", false); v.updateTitle(); }
    }

    /** A section in the settings navigation. */
    static final class SecItem extends JComponent {
        final String icon, name;
        final Runnable click;
        boolean on, hover;
        SecItem(String icon, String name, Runnable click) {
            this.icon = icon; this.name = name; this.click = click;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new java.awt.event.MouseAdapter() {
                public void mouseEntered(java.awt.event.MouseEvent e) { hover = true; repaint(); }
                public void mouseExited(java.awt.event.MouseEvent e) { hover = false; repaint(); }
                public void mousePressed(java.awt.event.MouseEvent e) { click.run(); }
            });
        }
        void setOn(boolean v) { on = v; repaint(); }
        public Dimension getPreferredSize() { return new Dimension(200, 40); }
        public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, 40); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            DeskUi.navFill(g, 0, 2, getWidth(), getHeight() - 4, on, hover);
            new DeskIcons(icon, 20, on ? DeskUi.VALUE : DeskUi.SUB).paintIcon(this, g, 14, (getHeight() - 20) / 2);
            g.setFont(DeskUi.font(14f, on ? Font.BOLD : Font.PLAIN));
            g.setColor(on ? DeskUi.TEXT : DeskUi.SUB);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(name, 46, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            g.dispose();
        }
    }

    static JComponent page(Component parent, JDialog d, String name, JLabel storage) {
        JPanel c = DeskUi.col();
        c.setBorder(new EmptyBorder(18, 24, 24, 24));
        JLabel t = DeskUi.title(name, 20);
        t.setBorder(new EmptyBorder(0, 0, 4, 0));
        c.add(t);
        switch (name) {
            case "Viewer": {
                c.add(DeskUi.heading("Opening and playing"));
                JComboBox<String> fps = new JComboBox<>(new String[]{"2", "5", "10", "15", "20", "24", "30", "45", "60"});
                fps.setSelectedItem(String.valueOf(p().getInt("fps", 10)));
                if (fps.getSelectedIndex() < 0) fps.setSelectedItem("10");
                fps.addActionListener(e -> p().edit().putInt("fps", Integer.parseInt((String) fps.getSelectedItem())).apply());
                c.add(DeskUi.settingRow("Loop speed (frames per second)", "Used when a series doesn't record its own speed.", fps));
                c.add(toggle("cine_recorded", true, "Play at the recorded speed", "Runs that record their timing (Frame Time, Frame Time Vector) play as acquired, including variable frame rates."));
                c.add(toggle("remember_wl", true, "Remember window settings", "Reopen each series with the brightness and contrast you last used. Reset in the viewer forgets it."));
                c.add(DeskUi.heading("Layout"));
                c.add(toggle("series_panel", true, "Show the series panel", "The cards on the left of the viewer. Panel in the toolbar shows or hides it."));
                JComboBox<String> size = new JComboBox<>(new String[]{"Small", "Medium", "Large"});
                size.setSelectedIndex(Math.max(0, Math.min(2, p().getInt("series_size", 1))));
                size.addActionListener(e -> p().edit().putInt("series_size", size.getSelectedIndex()).apply());
                c.add(DeskUi.settingRow("Series card size", "Applies to viewers opened after the change.", size));
                c.add(toggle("cross_refs", true, "Reference lines", "Dashed lines showing where other viewports' slices cut the image (Scout)."));
                c.add(DeskUi.heading("Default layouts"));
                c.add(toggle(Hanging.PRIOR, true, "Prior study side by side", "When the library has an earlier study of the same patient and modality, it opens next to the current one."));
                c.add(toggle(Hanging.GRID, true, "MR: four series at once", "MR studies with four or more series open 2 × 2."));
                c.add(toggle(Hanging.SPINE_MPR, true, "Spine and trauma CT: open MPR", "Recognized spine or trauma CT with a thin stack opens MPR (three planes) as well."));
                c.add(DeskUi.heading("Display"));
                {
                    // Java on Linux scales by whole numbers only
                    final int[] sizes = DeskPlatform.isLinux() ? new int[]{0, 100, 200, 300} : new int[]{0, 100, 125, 150, 175, 200, 250, 300};
                    String[] names = new String[sizes.length];
                    for (int i = 0; i < sizes.length; i++)
                        names[i] = sizes[i] == 0 ? "Automatic (now " + Math.round(DeskScale.used * 100) + "%, from " + DeskScale.source + ")" : sizes[i] + "%";
                    JComboBox<String> sc = new JComboBox<>(names);
                    int cur = p().getInt(DeskScale.PREF, 0);
                    for (int i = 0; i < sizes.length; i++) if (sizes[i] == cur) sc.setSelectedIndex(i);
                    sc.addActionListener(e -> {
                        p().edit().putInt(DeskScale.PREF, sizes[sc.getSelectedIndex()]).apply();
                        DeskUi.toast(d, "Restart Insula to apply the new size");
                    });
                    c.add(DeskUi.settingRow("Interface size", "Text, buttons, and windows. Automatic follows the system's display scaling (on Linux: KDE Plasma, GNOME, Hyprland, Xft.dpi, or GDK_SCALE, rounded to a whole size because Java on Linux can't scale by 125% or 150%). Restart Insula after changing.", sc));
                }
                if (DeskPlatform.isWindows())
                    c.add(toggle("gpu_drawing", false, "Hardware-accelerated drawing",
                            "Off by default: with some graphics drivers and display scaling (125%, 150%), images were drawn in the wrong place. Restart Insula after changing."));
                break;
            }
            case "MPR and 3D": {
                JComboBox<String> lay = new JComboBox<>(MPR_LAYOUTS);
                int cur = p().getInt("mpr_layout", DeskMpr.LAYOUT_THREE);
                for (int i = 0; i < MPR_LAYOUT_IDS.length; i++) if (MPR_LAYOUT_IDS[i] == cur) lay.setSelectedIndex(i);
                lay.addActionListener(e -> p().edit().putInt("mpr_layout", MPR_LAYOUT_IDS[lay.getSelectedIndex()]).apply());
                c.add(DeskUi.settingRow("MPR layout", null, lay));
                JComboBox<String> r3 = new JComboBox<>(DeskMpr.R3);
                r3.setSelectedIndex(Math.max(0, Math.min(3, p().getInt("mpr_3d_style", 0))));
                r3.addActionListener(e -> p().edit().putInt("mpr_3d_style", r3.getSelectedIndex()).apply());
                c.add(DeskUi.settingRow("3D view style", "Shown in the four-view layout.", r3));
                c.add(toggle(DeskGpu.PREF, true, "Use the graphics card (GPU) for 3D VRT", "Tested once in a separate process before use, so a faulty driver can't crash Insula. " + DeskGpu.status()));
                c.add(toggle("mpr_link_planes", true, "Link plane rotation", "Tilting one crosshair line turns both other planes together. Off: only the plane you drag turns."));
                break;
            }
            case "Privacy": {
                c.add(DeskUi.settingRow("Teacher mode", "Hide patient name and IDs on screen, in the library, and in exports, for teaching or presenting.",
                        new DeskUi.Toggle(p().getBoolean("teacher", false), on -> { p().edit().putBoolean("teacher", on).apply(); applyChanges(); })));
                c.add(toggle("hidephi", false, "Hide patient details in exports", "Images and PDFs you save, copy, or share leave out names and IDs."));
                c.add(note("The privacy policy, intended use, and the full safety notices are under About."));
                break;
            }
            case "PACS": {
                int np = Store.profiles(null).size();
                c.add(row("server", "PACS servers", np == 0 ? "No servers yet. Add one for each institution." : np + " server" + (np == 1 ? "" : "s") + " configured", () -> DeskPacs.open(parent)));
                c.add(note(Notices.HTTP.brief + " Passwords and tokens are stored encrypted on this computer."));
                c.add(DeskUi.heading("Receive images (classic DICOM)"));
                c.add(note("Lets a PACS (C-MOVE) or a modality send images straight into the library. Register this computer on the PACS with the AE title, its address, and the port below. Plain DICOM is unencrypted: use it only on the hospital network."));
                JTextField ae = DeskUi.field("INSULA");
                ae.setText(p().getString("scp_ae", "INSULA"));
                ae.setColumns(12);
                JTextField port = DeskUi.field("11112");
                port.setText(String.valueOf(p().getInt("scp_port", 11112)));
                port.setColumns(6);
                JLabel state = DeskUi.label(DeskScp.status(), 12.5f, DeskUi.SUB);
                c.add(DeskUi.settingRow("AE title of this computer", "At most 16 characters, usually capitals.", ae));
                c.add(DeskUi.settingRow("Port", "11112 is the usual choice; below 1024 needs administrator rights on Mac and Linux.", port));
                JTextField allow = DeskUi.field("Anyone on the network");
                allow.setText(p().getString("scp_allow", ""));
                allow.setColumns(18);
                c.add(DeskUi.settingRow("Accept images only from", "AE titles or IP addresses of your PACS and modalities, separated by commas. Leave empty to accept any sender that uses this AE title.", allow));
                java.util.function.Consumer<Boolean> receive = on -> {
                    String a2 = ae.getText().trim().toUpperCase(Locale.ROOT);
                    int pt;
                    try { pt = Integer.parseInt(port.getText().trim()); } catch (NumberFormatException e) { pt = 11112; }
                    if (a2.isEmpty() || a2.length() > 16) a2 = "INSULA";
                    p().edit().putString("scp_ae", a2).putInt("scp_port", pt).putString("scp_allow", allow.getText().trim()).putBoolean("scp_on", on).apply();
                    String err = DeskScp.apply();
                    state.setText(err != null ? err : DeskScp.status());
                };
                // A change here counts at once, also while receiving: a sender that was taken off the list must not get in.
                String[] was = {ae.getText() + "\n" + port.getText() + "\n" + allow.getText()};
                Runnable changed = () -> {
                    String now = ae.getText() + "\n" + port.getText() + "\n" + allow.getText();
                    if (now.equals(was[0])) return;
                    was[0] = now;
                    receive.accept(p().getBoolean("scp_on", false));
                };
                for (JTextField f : new JTextField[]{ae, port, allow}) {
                    f.addActionListener(e -> changed.run());
                    f.addFocusListener(new java.awt.event.FocusAdapter() { public void focusLost(java.awt.event.FocusEvent e) { changed.run(); } });
                }
                d.addWindowListener(new java.awt.event.WindowAdapter() { public void windowClosed(java.awt.event.WindowEvent e) { changed.run(); } });
                c.add(DeskUi.settingRow("Receive images", null, new DeskUi.Toggle(p().getBoolean("scp_on", false), receive::accept)));
                c.add(state);
                break;
            }
            case "Backup and transfer": {
                c.add(row("export", "Export settings", "Preferences, albums, PACS servers", () -> exportSettings(parent)));
                c.add(row("import", "Import settings", "Restore on this computer from a settings file (also from the phone app)", () -> importSettings(parent)));
                c.add(row("export", "Export study set", "Studies with measurements, key images, albums", () -> { if (DeskLibrary.instance != null) DeskLibrary.instance.exportChosen(parent); }));
                c.add(row("import", "Import study set", "Add a shared set or restore a backup", () -> {
                    File[] f = DeskActions.openFiles(parent, "Import a study set", false);
                    if (f.length > 0) { DeskActions.importFiles(parent, java.util.Arrays.asList(f), () -> { if (DeskLibrary.instance != null) DeskLibrary.instance.refresh(); }); }
                }));
                c.add(row("download", "Transfers", "What's running now, and the log", () -> { if (DeskLibrary.instance != null) DeskLibrary.instance.showTransfers(); }));
                break;
            }
            case "Storage": {
                DeskUi.Card head = new DeskUi.Card(new BorderLayout(14, 0), DeskUi.CARD, 16);
                head.setBorder(new EmptyBorder(14, 16, 14, 16));
                storage.setFont(DeskUi.font(13.5f, Font.PLAIN));
                storage.setForeground(DeskUi.TEXT);
                head.add(new JLabel(DeskUi.icon("folder", 28, DeskUi.VALUE)), BorderLayout.WEST);
                head.add(storage, BorderLayout.CENTER);
                head.setMaximumSize(new Dimension(Integer.MAX_VALUE, head.getPreferredSize().height));
                c.add(Box.createVerticalStrut(8));
                c.add(head);
                c.add(DeskUi.heading("Data folder"));
                c.add(row("folder", "Show the data folder", Library.dir.getAbsolutePath(), () -> DeskActions.reveal(Library.dir)));
                c.add(DeskUi.heading("Remove"));
                c.add(row("trash", "Delete all studies", "Removes every study and its measurements from this computer", () -> {
                    if (DeskUi.confirm(parent, "Delete all studies", "Delete every study stored in Insula? Measurements on them are removed too. This can't be undone.", "Delete all")) {
                        for (DeskViewer v : new java.util.ArrayList<>(DeskViewer.OPEN.values())) v.dispose();
                        Library.deleteAll();
                        storage.setText(storageText());
                        if (DeskLibrary.instance != null) DeskLibrary.instance.refresh();
                    }
                }));
                break;
            }
            case "Help": {
                c.add(row("book", "Guide", "What every tool does, with search (F1)", () -> DeskGuide.open(parent)));
                c.add(row("help", "Keyboard and mouse", "Every shortcut", () -> DeskGuide.shortcuts(parent)));
                c.add(row("file", "Online user guide", "The full manual on GitHub", () -> DeskActions.browse(DeskAbout.DOCS + "USER_GUIDE.md")));
                c.add(row("report", "Report a problem or suggest a feature", "Opens GitHub issues", () -> DeskAbout.reportProblem(parent)));
                break;
            }
            case "About": {
                c.remove(t);
                c.add(DeskAbout.page(parent));
                break;
            }
        }
        if (!name.equals("About")) cardify(c, t);
        for (Component k : c.getComponents()) ((JComponent) k).setAlignmentX(0);
        return c;
    }

    /**
     * Groups each heading's rows onto a rounded card (headings stay above their cards), so a settings page reads as a
     * few clear groups rather than one long list. Notes stay inside the card of the group they belong to.
     */
    static void cardify(JPanel c, Component title) {
        Component[] all = c.getComponents();
        c.removeAll();
        JPanel card = null;
        for (Component k : all) {
            boolean head = k == title || (k instanceof JLabel && ((JLabel) k).getText() != null && ((JLabel) k).getFont().isBold() && ((JLabel) k).getText().equals(((JLabel) k).getText().toUpperCase(Locale.getDefault())));
            if (head) { c.add(k); card = null; continue; }
            if (card == null) {
                card = new DeskUi.Card(null, DeskUi.CARD, 14);
                card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
                card.setBorder(new EmptyBorder(6, 14, 8, 14));
                card.setAlignmentX(0);
                c.add(card);
                c.add(Box.createVerticalStrut(4));
            }
            ((JComponent) k).setAlignmentX(0);
            card.add(k);
        }
    }

    /** A notice in a list: its title and one line; click for the full text. */
    static JComponent noticeRow(Component parent, Notices.Notice n) {
        return row("shield", n.title, n.brief, () -> DeskUi.fullNotice(parent, n));
    }

    static String storageText() {
        long bytes = 0;
        int studies = 0, series = 0, images = 0;
        synchronized (Library.class) {
            for (Library.Study st : Library.studies) {
                bytes += st.bytes(); studies++;
                for (Library.Series se : st.series) { series++; images += se.images.size(); }
            }
        }
        int np = Store.profiles(null).size(), na = Store.albums(null).size();
        return "<html>Version " + DeskMain.VERSION + " for " + DeskAbout.osName() + "<br>"
                + studies + " stud" + (studies == 1 ? "y" : "ies") + ", " + series + " series, " + images + " files<br>"
                + Library.fmtSize(bytes) + " stored, " + AnnStore.count() + " measurements<br>"
                + np + " PACS profile" + (np == 1 ? "" : "s") + ", " + na + " album" + (na == 1 ? "" : "s") + "</html>";
    }

    static JComponent toggle(String key, boolean def, String title, String desc) {
        return DeskUi.settingRow(title, desc, new DeskUi.Toggle(p().getBoolean(key, def), on -> p().edit().putBoolean(key, on).apply()));
    }

    static JComponent row(String icon, String title, String sub, Runnable r) {
        DeskUi.Row row = new DeskUi.Row(icon, title, sub, r);
        row.setAlignmentX(0);
        return row;
    }

    static JComponent note(String s) {
        JLabel n = new JLabel("<html><div style='width:520px'>" + DeskUi.esc(s) + "</div></html>");
        n.setFont(DeskUi.font(12.5f, Font.PLAIN));
        n.setForeground(DeskUi.SUB);
        n.setBorder(new EmptyBorder(4, 0, 6, 0));
        return n;
    }

    // ---------------- settings file ----------------
    static void exportSettings(Component parent) {
        boolean hasSecrets = false;
        for (Store.Profile pr : Store.profiles(null)) if (!pr.secret.isEmpty() || !pr.tlsKey.isEmpty()) hasSecrets = true;
        String pass = null;
        if (hasSecrets) {
            int w = DeskUi.choose(parent, "Include PACS passwords?", null, new String[]{"close", "lock"},
                    new String[]{"No, leave passwords and tokens out", "Yes, protect them with a passphrase"});
            if (w < 0) return;
            if (w == 1) { pass = askPassphrase(parent, true); if (pass == null) return; }
        }
        try {
            String json = Backup.exportSettings(null, pass);
            File f = new File(Library.exportDir, "insula-settings-" + new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date()) + ".json");
            try (FileOutputStream fo = new FileOutputStream(f)) { fo.write(json.getBytes(StandardCharsets.UTF_8)); }
            Store.log(null, "share", "Exported settings", pass != null ? "Including passphrase-protected passwords" : "Without passwords", true);
            DeskActions.saveExport(parent, f, f.getName());
        } catch (Exception e) { DeskUi.info(parent, "Couldn't export settings", DeskUi.friendly(e)); }
    }

    static String askPassphrase(Component parent, boolean forExport) {
        JPanel l = DeskUi.col();
        JPasswordField a = new JPasswordField(24), b = new JPasswordField(24);
        l.add(DeskPacs.lab("Passphrase"));
        l.add(a);
        if (forExport) { l.add(DeskPacs.lab("Repeat passphrase")); l.add(b); }
        l.add(Box.createVerticalStrut(6));
        l.add(DeskUi.label(forExport ? "At least 8 characters. You'll need it to import the passwords; it can't be recovered."
                : "Enter the passphrase used when this file was exported, or skip to import without passwords.", 12.5f, DeskUi.SUB));
        for (Component k : l.getComponents()) ((JComponent) k).setAlignmentX(0);
        while (true) {
            int w = DeskUi.dialog(parent, forExport ? "Set a passphrase" : "Passphrase", l, forExport ? "Export" : "Import", forExport ? "Cancel" : "Skip passwords");
            if (w != 0) return forExport ? null : "";
            String s = new String(a.getPassword());
            if (!forExport) return s;
            if (s.length() < 8) { DeskUi.info(parent, "Passphrase", "Use at least 8 characters."); continue; }
            if (!s.equals(new String(b.getPassword()))) { DeskUi.info(parent, "Passphrase", "The passphrases don't match."); continue; }
            return s;
        }
    }

    static void importSettings(Component parent) {
        File[] f = DeskActions.openFiles(parent, "Import an Insula settings file", false);
        if (f.length == 0) return;
        try {
            String json = new String(Library.readFile(f[0]), StandardCharsets.UTF_8);
            if (!Backup.isSettings(json)) {
                DeskUi.info(parent, "Not a settings file", "That file isn't an Insula settings file. To import studies, use Import in the library.");
                return;
            }
            String pass = null;
            if (Backup.needsPassphrase(json)) { pass = askPassphrase(parent, false); if (pass != null && pass.isEmpty()) pass = null; }
            String summary = Backup.importSettings(null, json, pass);
            Store.log(null, "file", "Imported settings", summary, true);
            DeskUi.info(parent, "Settings imported", summary);
            if (DeskLibrary.instance != null) DeskLibrary.instance.refresh();
        } catch (Exception e) { DeskUi.info(parent, "Couldn't import settings", DeskUi.friendly(e)); }
    }
}
