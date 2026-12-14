/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.InputStream;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** About: version, updates (only when asked), links, licences, and how to contact the developer. */
final class DeskAbout {
    static final String DEVELOPER = "Jemish Mayani";
    static final String EMAIL = "jemishmayani1403@gmail.com";
    static final String DOCS = Updates.REPO_URL + "/blob/main/docs/";
    static final String ISSUES = Updates.REPO_URL + "/issues/new/choose";

    static String appInfo() {
        return "Insula DICOM Viewer " + DeskMain.VERSION + " (desktop)\n"
                + System.getProperty("os.name") + " " + System.getProperty("os.version") + " (" + System.getProperty("os.arch") + ")\n"
                + "Java " + System.getProperty("java.version") + ", " + Runtime.getRuntime().availableProcessors() + " cores, "
                + (Runtime.getRuntime().maxMemory() / (1024 * 1024)) + " MB memory limit";
    }

    /** About opens as a section of Settings, so everything about the app is in one place. */
    static void open(Component parent) { DeskSettings.open(parent, "About"); }

    static JComponent page(Component parent) {
        JPanel c = DeskUi.col();
        DeskUi.Card hero = new DeskUi.Card(new BorderLayout(18, 0), DeskUi.CARD, 20);
        hero.setBorder(new EmptyBorder(18, 18, 18, 18));
        hero.add(new JLabel(new ImageIcon(DeskMain.logo(84))), BorderLayout.WEST);
        JPanel hc = DeskUi.col();
        hc.add(DeskUi.title("Insula DICOM Viewer", 21));
        hc.add(DeskUi.label("Version " + DeskMain.VERSION + " for " + osName(), 14, DeskUi.SUB));
        JLabel tag = new JLabel("<html><div style='width:380px'>Free, open-source DICOM viewer for Android, Windows, macOS, and Linux. Your images stay on your device.</div></html>");
        tag.setFont(DeskUi.font(14, Font.PLAIN));
        tag.setForeground(DeskUi.TEXT);
        tag.setBorder(new EmptyBorder(8, 0, 10, 0));
        hc.add(tag);
        JPanel ub = DeskUi.row(8);
        ub.add(DeskUi.primary("Check for updates", "download", e -> checkUpdates((Component) e.getSource(), true)));
        ub.add(DeskUi.btn("Release notes", "file", e -> DeskActions.browse(Updates.RELEASES_URL)));
        hc.add(ub);
        hc.add(Box.createVerticalStrut(6));
        hc.add(DeskUi.label("Checking contacts GitHub only when you click it.", 12, DeskUi.SUB));
        for (Component k : hc.getComponents()) ((JComponent) k).setAlignmentX(0);
        hero.add(hc, BorderLayout.CENTER);
        hero.setMaximumSize(new Dimension(Integer.MAX_VALUE, hero.getPreferredSize().height));
        c.add(hero);

        String news = whatsNew(DeskMain.VERSION);
        if (!news.isEmpty()) {
            c.add(DeskUi.heading("What's new in " + DeskMain.VERSION));
            JLabel n = new JLabel("<html><div style='width:480px'>" + news + "</div></html>");
            n.setFont(DeskUi.font(13.5f, Font.PLAIN));
            n.setForeground(DeskUi.TEXT);
            c.add(n);
        }

        c.add(DeskUi.heading("This copy"));
        int studies = 0, images = 0;
        synchronized (Library.class) { for (Library.Study st : Library.studies) { studies++; for (Library.Series se : st.series) images += se.images.size(); } }
        String[][] facts = {
                {"Version", DeskMain.VERSION + " (computer app)"},
                {"System", System.getProperty("os.name") + " " + System.getProperty("os.version") + ", " + System.getProperty("os.arch")},
                {"Java", System.getProperty("java.version") + " (" + System.getProperty("java.vendor", "") + ")"},
                {"Processor and memory", Runtime.getRuntime().availableProcessors() + " cores, up to " + (Runtime.getRuntime().maxMemory() / (1024 * 1024)) + " MB for Insula"},
                {"Library", studies + " stud" + (studies == 1 ? "y" : "ies") + ", " + images + " images"},
                {"Data folder", Library.dir.getParentFile().getAbsolutePath()},
        };
        JPanel grid = new JPanel(new GridBagLayout());
        grid.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.anchor = GridBagConstraints.WEST;
        g.insets = new Insets(3, 0, 3, 18);
        for (int i = 0; i < facts.length; i++) {
            g.gridy = i; g.gridx = 0; g.weightx = 0;
            grid.add(DeskUi.label(facts[i][0], 13, DeskUi.SUB), g);
            g.gridx = 1; g.weightx = 1;
            JLabel v = DeskUi.label(facts[i][1], 13, DeskUi.TEXT);
            grid.add(v, g);
        }
        grid.setMaximumSize(new Dimension(Integer.MAX_VALUE, grid.getPreferredSize().height));
        c.add(grid);
        c.add(row("copy", "Copy these details", "For bug reports (no patient data)", () -> copy(parent, "App info", appInfo())));

        c.add(DeskUi.heading("Important"));
        c.add(row("shield", Notices.MEDICAL.title, Notices.MEDICAL.brief, () -> DeskUi.fullNotice(parent, Notices.MEDICAL)));
        c.add(row("lock", Notices.STORAGE.title, Notices.STORAGE.brief, () -> DeskUi.fullNotice(parent, Notices.STORAGE)));
        c.add(DeskUi.heading("Project"));
        c.add(row("export", "Source code", "github.com/" + Updates.REPO, () -> DeskActions.browse(Updates.REPO_URL)));
        c.add(row("download", "All releases", "Every version, for computers and Android", () -> DeskActions.browse(Updates.RELEASES_URL)));
        c.add(row("report", "Report a problem or suggest a feature", "Opens GitHub issues", () -> reportProblem(parent)));
        c.add(DeskUi.heading("Licences"));
        c.add(row("info", "GNU General Public License v3", "Insula is free software; see the terms", () -> showText(parent, "GNU General Public License v3", "/licenses/license_gpl3.txt")));
        c.add(row("info", "Copyright and additional permission", "NOTICE: copyright, warranty, JJ2000 permission", () -> showText(parent, "Notice", "/licenses/notice.txt")));
        c.add(row("info", "JJ2000 JPEG 2000 decoder", "Third-party component, own licence", () -> showText(parent, "JJ2000", "/licenses/license_jj2000.txt")));
        c.add(row("info", "JSON-java (org.json)", "Third-party component, public domain", () -> showText(parent, "JSON-java", "/licenses/license_org_json.txt")));
        c.add(row("info", "Java runtime (OpenJDK)", "Included in the installers; GPL v2 with the Classpath Exception",
                () -> DeskActions.browse("https://openjdk.org/legal/gplv2+ce.html")));
        c.add(DeskUi.heading("Developer"));
        c.add(row("teacher", DEVELOPER, "Developer and maintainer", null));
        c.add(row("report", "Email", EMAIL, () -> {
            try { Desktop.getDesktop().mail(new java.net.URI("mailto:" + EMAIL + "?subject=Insula%20DICOM%20Viewer%20" + DeskMain.VERSION)); }
            catch (Exception e) { copy(parent, "Email", EMAIL); }
        }));
        JLabel legal = new JLabel("<html><div style='width:480px'>Copyright © 2026 " + DEVELOPER + ".<br><br>"
                + "This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License "
                + "as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.<br><br>"
                + "This program comes with ABSOLUTELY NO WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A "
                + "PARTICULAR PURPOSE.</div></html>");
        legal.setFont(DeskUi.font(12.5f, Font.PLAIN));
        legal.setForeground(DeskUi.SUB);
        legal.setBorder(new EmptyBorder(18, 4, 0, 4));
        c.add(legal);
        for (Component k : c.getComponents()) ((JComponent) k).setAlignmentX(0);
        return c;
    }

    /** The bullet points of this version's CHANGELOG section (bundled in the app), as HTML; empty if not found. */
    static String whatsNew(String version) {
        String text;
        try (InputStream in = DeskAbout.class.getResourceAsStream("/changelog.md")) {
            if (in == null) return "";
            text = new String(Library.readAll(in), "UTF-8");
        } catch (Exception e) { return ""; }
        int a = text.indexOf("\n## " + version);
        if (a < 0) return "";
        int b = text.indexOf("\n## ", a + 4);
        String sec = text.substring(a, b < 0 ? text.length() : b);
        StringBuilder h = new StringBuilder();
        for (String line : sec.split("\n")) {
            if (!line.startsWith("- ") || line.startsWith("- Tests")) continue;
            String raw = line.substring(2);
            int dot = raw.indexOf(". ", 60);
            if (dot > 0) raw = raw.substring(0, dot + 1);
            String l = DeskUi.esc(raw).replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>");
            h.append("• ").append(l).append("<br>");
        }
        return h.toString();
    }

    static String osName() { return DeskPlatform.isWindows() ? "Windows" : DeskPlatform.isMac() ? "macOS" : "Linux"; }

    static JComponent row(String icon, String title, String sub, Runnable r) {
        DeskUi.Row row = new DeskUi.Row(icon, title, sub, r);
        if (r == null) row.setCursor(Cursor.getDefaultCursor());
        return row;
    }

    static void copy(Component parent, String label, String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        DeskUi.toast(parent, label + " copied.");
    }

    static void reportProblem(Component parent) {
        if (DeskUi.notice(parent, Notices.REPORT, "Continue to GitHub")) {
            copy(parent, "App info", appInfo());
            DeskActions.browse(ISSUES);
        }
    }

    static void showText(Component parent, String title, String res) {
        String s;
        try (InputStream in = DeskAbout.class.getResourceAsStream(res)) {
            s = in == null ? "This text isn't included in this build. It's in the source code at " + Updates.REPO_URL : new String(Library.readAll(in), "UTF-8");
        } catch (Exception e) { s = "Couldn't load the text: " + e.getMessage(); }
        JTextArea t = DeskActions.textArea(s, true);
        t.setLineWrap(true);
        t.setCaretPosition(0);
        JScrollPane sp = DeskUi.scroll(t);
        sp.setPreferredSize(new Dimension(720, 560));
        DeskUi.dialog(parent, title, sp);
    }

    /** Asks GitHub for the newest release. quiet=false shows "you're up to date". */
    static void checkUpdates(Component parent, boolean tell) {
        DeskActions.bg(() -> {
            Updates.Release r = null;
            String err = null;
            try { r = Updates.fetchLatest(); } catch (Exception e) { err = e.getMessage(); }
            Updates.Release fr = r;
            String fe = err;
            DeskActions.ui(() -> {
                if (fe != null) { if (tell) DeskUi.info(parent, "Check for updates", fe); return; }
                if ("dev".equals(DeskMain.VERSION) || Updates.compare(fr.tag, DeskMain.VERSION) > 0) {
                    String notes = fr.notes == null ? "" : fr.notes.length() > 1200 ? fr.notes.substring(0, 1200) + "…" : fr.notes;
                    JTextArea t = DeskActions.textArea((fr.name == null ? fr.tag : fr.name) + " is available (you have " + DeskMain.VERSION + ").\n\n" + notes, false);
                    JScrollPane sp = DeskUi.scroll(t);
                    sp.setPreferredSize(new Dimension(520, 320));
                    if (DeskUi.dialog(parent, "Update available", sp, "Open download page", "Later") == 0) DeskActions.browse(fr.pageUrl);
                } else if (tell) DeskUi.info(parent, "Check for updates", "You have the latest version (" + DeskMain.VERSION + ").");
            });
        });
    }
}
