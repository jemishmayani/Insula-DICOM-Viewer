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

    static void open(Component parent) {
        JPanel c = DeskUi.col();
        DeskUi.Card head = new DeskUi.Card(new BorderLayout(14, 0), DeskUi.CARD, 16);
        head.setBorder(new EmptyBorder(14, 16, 14, 16));
        head.add(new JLabel(new ImageIcon(DeskMain.logo(52))), BorderLayout.WEST);
        JPanel hc = DeskUi.col();
        hc.add(DeskUi.title("Insula DICOM Viewer", 17));
        JLabel storage = new JLabel(storageText());
        storage.setFont(DeskUi.font(13, Font.PLAIN));
        storage.setForeground(DeskUi.SUB);
        hc.add(storage);
        head.add(hc, BorderLayout.CENTER);
        c.add(head);

        c.add(DeskUi.heading("Viewer"));
        JComboBox<String> fps = new JComboBox<>(new String[]{"2", "5", "10", "15", "20", "24", "30", "45", "60"});
        fps.setSelectedItem(String.valueOf(p().getInt("fps", 10)));
        if (fps.getSelectedIndex() < 0) fps.setSelectedItem("10");
        fps.addActionListener(e -> p().edit().putInt("fps", Integer.parseInt((String) fps.getSelectedItem())).apply());
        c.add(DeskUi.settingRow("Default loop speed (frames per second)", "Series that record their own frame rate start at that rate.", fps));
        c.add(toggle("remember_wl", true, "Remember window settings", "Reopen each series with the brightness and contrast you last used. Reset in the viewer forgets it."));
        c.add(toggle("teacher", false, "Teacher mode", "Hide patient name and IDs on screen, in the library, and in exports, for teaching or presenting."));

        c.add(DeskUi.heading("MPR"));
        JComboBox<String> lay = new JComboBox<>(MPR_LAYOUTS);
        int cur = p().getInt("mpr_layout", DeskMpr.LAYOUT_THREE);
        for (int i = 0; i < MPR_LAYOUT_IDS.length; i++) if (MPR_LAYOUT_IDS[i] == cur) lay.setSelectedIndex(i);
        lay.addActionListener(e -> p().edit().putInt("mpr_layout", MPR_LAYOUT_IDS[lay.getSelectedIndex()]).apply());
        c.add(DeskUi.settingRow("Default layout", null, lay));
        JComboBox<String> r3 = new JComboBox<>(DeskMpr.R3);
        r3.setSelectedIndex(Math.max(0, Math.min(3, p().getInt("mpr_3d_style", 0))));
        r3.addActionListener(e -> p().edit().putInt("mpr_3d_style", r3.getSelectedIndex()).apply());
        c.add(DeskUi.settingRow("3D view style", "Shown in the four-view layout.", r3));
        c.add(toggle("mpr_link_planes", true, "Link plane rotation", "Tilting one crosshair line turns both other planes together. Off: only the plane you drag turns."));

        c.add(DeskUi.heading("Privacy"));
        c.add(toggle("hidephi", false, "Hide patient details in exports", "Images and PDFs you save, copy, or share leave out names and IDs."));
        c.add(note("Studies are stored in your user account's private application folder: " + Library.dir.getParentFile().getAbsolutePath()
                + ". Use your computer's disk encryption (BitLocker, FileVault, or LUKS) and a screen lock to protect them."));

        c.add(DeskUi.heading("PACS"));
        int np = Store.profiles(null).size();
        c.add(row("server", "PACS profiles", np == 0 ? "No servers yet. Add one for each institution." : np + " server" + (np == 1 ? "" : "s") + " configured", () -> DeskPacs.open(parent)));

        c.add(DeskUi.heading("Backup and transfer"));
        c.add(row("export", "Export settings", "Preferences, albums, PACS profiles", () -> exportSettings(parent)));
        c.add(row("import", "Import settings", "Restore on this computer from a settings file (also from the phone app)", () -> importSettings(parent)));
        c.add(row("export", "Export study set", "Studies with measurements, key images, albums", () -> { if (DeskLibrary.instance != null) DeskLibrary.instance.exportChosen(); }));
        c.add(row("import", "Import study set", "Add a shared set or restore a backup", () -> {
            File[] f = DeskActions.openFiles(parent, "Import a study set", false);
            if (f.length > 0) DeskActions.importFiles(parent, java.util.Arrays.asList(f), () -> { if (DeskLibrary.instance != null) DeskLibrary.instance.refresh(); });
        }));

        c.add(DeskUi.heading("Help and legal"));
        c.add(row("book", "Guide", "What every tool does, with search", () -> DeskGuide.open(parent)));
        c.add(row("help", "Keyboard and mouse", "Every shortcut", () -> DeskGuide.shortcuts(parent)));
        c.add(row("info", "About Insula", "Version, updates, licences, source code, contact", () -> DeskAbout.open(parent)));

        c.add(DeskUi.heading("Storage"));
        c.add(row("folder", "Show the data folder", Library.dir.getAbsolutePath(), () -> DeskActions.reveal(Library.dir)));
        c.add(row("trash", "Delete all studies", "Removes every study and its measurements from this computer", () -> {
            if (DeskUi.confirm(parent, "Delete all studies", "Delete every study stored in Insula? Measurements on them are removed too. This can't be undone.", "Delete all")) {
                for (DeskViewer v : new java.util.ArrayList<>(DeskViewer.OPEN.values())) v.dispose();
                Library.deleteAll();
                storage.setText(storageText());
                if (DeskLibrary.instance != null) DeskLibrary.instance.refresh();
            }
        }));
        for (Component k : c.getComponents()) ((JComponent) k).setAlignmentX(0);
        JScrollPane sp = DeskUi.scroll(c);
        sp.getViewport().setBackground(DeskUi.BAR);
        sp.setPreferredSize(new Dimension(620, 660));
        DeskUi.dialog(parent, "Settings", sp);
        if (DeskLibrary.instance != null) DeskLibrary.instance.refresh();
        for (DeskViewer v : DeskViewer.OPEN.values()) { v.teacher = p().getBoolean("teacher", false); v.updateTitle(); }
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
        for (Store.Profile pr : Store.profiles(null)) if (!pr.secret.isEmpty()) hasSecrets = true;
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
