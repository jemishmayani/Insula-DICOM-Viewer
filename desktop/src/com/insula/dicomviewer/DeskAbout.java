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

    static void open(Component parent) {
        JPanel c = DeskUi.col();
        DeskUi.Card hero = new DeskUi.Card(new BorderLayout(18, 0), DeskUi.CARD, 20);
        hero.setBorder(new EmptyBorder(18, 18, 18, 18));
        hero.add(new JLabel(new ImageIcon(DeskMain.logo(84))), BorderLayout.WEST);
        JPanel hc = DeskUi.col();
        hc.add(DeskUi.title("Insula DICOM Viewer", 21));
        hc.add(DeskUi.label("Version " + DeskMain.VERSION + " for " + osName(), 14, DeskUi.SUB));
        JLabel tag = new JLabel("<html><div style='width:360px'>Free, open-source DICOM viewer. Your images stay on your computer.</div></html>");
        tag.setFont(DeskUi.font(14, Font.PLAIN));
        tag.setForeground(DeskUi.TEXT);
        tag.setBorder(new EmptyBorder(8, 0, 10, 0));
        hc.add(tag);
        JPanel ub = DeskUi.row(10);
        ub.add(DeskUi.primary("Check for updates", "download", e -> checkUpdates((Component) e.getSource(), true)));
        ub.add(DeskUi.label("Contacts GitHub only when you click it.", 12.5f, DeskUi.SUB));
        hc.add(ub);
        for (Component k : hc.getComponents()) ((JComponent) k).setAlignmentX(0);
        hero.add(hc, BorderLayout.CENTER);
        hero.setAlignmentX(0);
        c.add(hero);
        c.add(DeskUi.heading("Important"));
        c.add(row("shield", "Not a medical device", "For reference, teaching, and patient use. Not for primary diagnosis.", () -> DeskActions.browse(DOCS + "INTENDED_USE.md")));
        c.add(DeskUi.heading("Help and project"));
        c.add(row("book", "Guide", "What every tool does", () -> DeskGuide.open(parent)));
        c.add(row("file", "Online user guide", "The full manual on GitHub", () -> DeskActions.browse(DOCS + "USER_GUIDE.md")));
        c.add(row("export", "Source code", "github.com/" + Updates.REPO, () -> DeskActions.browse(Updates.REPO_URL)));
        c.add(row("download", "All releases", "Download any version, for computers and Android", () -> DeskActions.browse(Updates.RELEASES_URL)));
        c.add(row("report", "Report a problem or suggest a feature", "Opens GitHub issues", () -> reportProblem(parent)));
        c.add(row("eye", "Privacy policy", "The app collects no data", () -> DeskActions.browse(DOCS + "PRIVACY.md")));
        c.add(DeskUi.heading("Licences"));
        c.add(row("info", "GNU General Public License v3", "Insula is free software; see the terms", () -> showText(parent, "GNU General Public License v3", "/licenses/license_gpl3.txt")));
        c.add(row("info", "Copyright and additional permission", "NOTICE: copyright, warranty, JJ2000 permission", () -> showText(parent, "Notice", "/licenses/notice.txt")));
        c.add(row("info", "JJ2000 JPEG 2000 decoder", "Third-party component, own licence", () -> showText(parent, "JJ2000", "/licenses/license_jj2000.txt")));
        c.add(row("info", "JSON-java (org.json)", "Third-party component, public domain", () -> showText(parent, "JSON-java", "/licenses/license_org_json.txt")));
        c.add(row("info", "Java runtime (OpenJDK)", "Included in the installers; GPL v2 with the Classpath Exception. Full texts are in the app's runtime/legal folder",
                () -> DeskActions.browse("https://openjdk.org/legal/gplv2+ce.html")));
        c.add(DeskUi.heading("Developer"));
        c.add(row("teacher", DEVELOPER, "Developer and maintainer", null));
        c.add(row("report", "Email", EMAIL, () -> {
            try { Desktop.getDesktop().mail(new java.net.URI("mailto:" + EMAIL + "?subject=Insula%20DICOM%20Viewer%20" + DeskMain.VERSION)); }
            catch (Exception e) { copy(parent, "Email", EMAIL); }
        }));
        c.add(row("copy", "Copy app and computer info", "Paste it into bug reports", () -> copy(parent, "App info", appInfo())));
        JLabel legal = new JLabel("<html><div style='width:520px'>Copyright © 2026 " + DEVELOPER + ".<br><br>"
                + "This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License "
                + "as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.<br><br>"
                + "This program comes with ABSOLUTELY NO WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A "
                + "PARTICULAR PURPOSE.</div></html>");
        legal.setFont(DeskUi.font(12.5f, Font.PLAIN));
        legal.setForeground(DeskUi.SUB);
        legal.setBorder(new EmptyBorder(18, 4, 0, 4));
        c.add(legal);
        for (Component k : c.getComponents()) ((JComponent) k).setAlignmentX(0);
        JScrollPane sp = DeskUi.scroll(c);
        sp.getViewport().setBackground(DeskUi.BAR);
        sp.setPreferredSize(new Dimension(600, 640));
        DeskUi.dialog(parent, "About", sp);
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
        if (DeskUi.confirm(parent, "Before you report", "GitHub issues are public. Never attach real patient images or screenshots showing names or IDs. "
                + "Turn on Teacher mode or crop them first.\n\nYour app and computer details will be copied so you can paste them into the report.", "Continue")) {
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
