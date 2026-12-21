/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.io.InputStream;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** About: version, updates (only when asked), links, licences, and how to contact the developer. */
final class DeskAbout {
    static final String DEVELOPER = "Dr. Jemish Mayani";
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
                {"Interface size", Math.round(DeskScale.used * 100) + "% (" + DeskScale.source
                        + (DeskScale.detected > 0 && DeskScale.detected != DeskScale.used ? ", desktop " + Math.round(DeskScale.detected * 100) + "% rounded for Java" : "") + ")"},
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

        c.add(DeskUi.heading("Policies and notices"));
        c.add(row("eye", "Privacy policy", "The app collects no data (opens the full policy online)", () -> DeskActions.browse(DOCS + "PRIVACY.md")));
        c.add(row("file", "Intended use and limitations", "Not a medical device (opens the full document online)", () -> DeskActions.browse(DOCS + "INTENDED_USE.md")));
        for (Notices.Notice n : Notices.ALL) c.add(row(n == Notices.STORAGE ? "lock" : "shield", n.title, n.brief, () -> DeskUi.fullNotice(parent, n)));
        c.add(DeskUi.heading("Project"));
        c.add(row("export", "Source code", "github.com/" + Updates.REPO, () -> DeskActions.browse(Updates.REPO_URL)));
        c.add(row("download", "All releases", "Every version, for computers and Android", () -> DeskActions.browse(Updates.RELEASES_URL)));
        c.add(row("report", "Report a problem or suggest a feature", "Opens GitHub issues", () -> reportProblem(parent)));
        c.add(row("file", "Error log", "Errors only, no patient details: attach it to a problem report", () -> {
            java.io.File f = DeskLog.file();
            if (f.isFile()) DeskActions.reveal(f); else DeskUi.toast(parent, "No errors have been logged.");
        }));
        c.add(DeskUi.heading("Licences"));
        c.add(row("info", "GNU General Public License v3", "Insula is free software; see the terms", () -> showText(parent, "GNU General Public License v3", "/licenses/license_gpl3.txt")));
        c.add(row("info", "Copyright and additional permission", "NOTICE: copyright, warranty, JJ2000 permission", () -> showText(parent, "Notice", "/licenses/notice.txt")));
        c.add(row("info", "JJ2000 JPEG 2000 decoder", "Third-party component, own licence", () -> showText(parent, "JJ2000", "/licenses/license_jj2000.txt")));
        c.add(row("info", "OpenJPH HTJ2K block decoder", "Ported to Java; BSD 2-Clause licence", () -> showText(parent, "OpenJPH", "/licenses/license_openjph.txt")));
        c.add(row("info", "JSON-java (org.json)", "Third-party component, public domain", () -> showText(parent, "JSON-java", "/licenses/license_org_json.txt")));
        c.add(row("info", "Inter typeface", "By Rasmus Andersson; SIL Open Font License 1.1", () -> showText(parent, "Inter typeface", "/licenses/license_inter_ofl.txt")));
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
        try (InputStream in = DeskAbout.class.getResourceAsStream("/changelog.md")) {
            if (in == null) return "";
            return Md.whatsNew(new String(Library.readAll(in), "UTF-8"), version);
        } catch (Exception e) { return ""; }
    }

    /** After an update, once: what changed in this version. Nothing on a first install. */
    static void whatsNewOnce(Component parent) {
        String seen = DeskActions.prefs().getString("seen_version", "");
        DeskActions.prefs().edit().putString("seen_version", DeskMain.VERSION).apply();
        if (seen.isEmpty() || seen.equals(DeskMain.VERSION)) return;
        String html = whatsNew(DeskMain.VERSION);
        if (html.isEmpty()) return;
        JEditorPane ep = new JEditorPane("text/html", "<html><body style='font-family:sans-serif;font-size:12pt;color:#E6E6E6'>" + html + "</body></html>");
        ep.setEditable(false);
        ep.setOpaque(false);
        ep.setBorder(new EmptyBorder(4, 4, 4, 4));
        JScrollPane sp = DeskUi.scroll(ep);
        sp.setPreferredSize(new Dimension(620, 420));
        sp.setBorder(new EmptyBorder(0, 0, 0, 0));
        JPanel c = DeskUi.col();
        c.add(DeskUi.title("What's new in " + DeskMain.VERSION, 18));
        c.add(DeskUi.label("Updated from " + seen + ". The full list is in Help › About.", 12.5f, DeskUi.SUB));
        c.add(Box.createVerticalStrut(10));
        c.add(sp);
        for (Component k : c.getComponents()) ((JComponent) k).setAlignmentX(0);
        DeskUi.dialog(parent, "What's new", c, "Close");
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

    /** Asks GitHub for the newest release. tell=true also says "you're up to date". */
    static void checkUpdates(Component parent, boolean tell) {
        DeskActions.bg(() -> {
            Updates.Release r = null;
            String err = null;
            try { r = Updates.fetchLatest(); } catch (Exception e) { err = e.getMessage(); }
            Updates.Release fr = r;
            String fe = err;
            DeskActions.ui(() -> {
                if (fe != null) { if (tell) DeskUi.info(parent, "Check for updates", fe); return; }
                if ("dev".equals(DeskMain.VERSION) || Updates.compare(fr.tag, DeskMain.VERSION) > 0) showUpdate(parent, fr);
                else if (tell) DeskUi.info(parent, "Check for updates", "You have the latest version (" + DeskMain.VERSION + ").");
            });
        });
    }

    /** How this copy was installed, which decides the file to download: msi, dmg, deb, appimage, tar, or jar. */
    static String installKind() {
        if (DeskPlatform.isWindows()) return "msi";
        if (DeskPlatform.isMac()) return "dmg";
        if (System.getenv("APPIMAGE") != null) return "appimage";
        String app = System.getProperty("jpackage.app-path", "");
        if (app.startsWith("/opt/")) return "deb";
        if (!app.isEmpty()) return "tar";
        return "jar";
    }

    static String arch() {
        String a = System.getProperty("os.arch", "").toLowerCase(java.util.Locale.ROOT);
        return a.contains("aarch64") || a.contains("arm64") ? "arm64" : "x64";
    }

    static void showUpdate(Component parent, Updates.Release r) {
        String kind = installKind();
        Updates.Asset asset = Updates.pick(r, kind, arch());
        if (asset == null && !kind.equals("jar")) asset = Updates.pick(r, "jar", arch());
        JEditorPane notes = new JEditorPane("text/html", "");
        notes.setEditable(false);
        notes.setOpaque(true);
        notes.setBackground(DeskUi.BAR);
        notes.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        notes.setFont(DeskUi.font(13.5f, Font.PLAIN));
        notes.setForeground(DeskUi.TEXT);
        String css = "<style>body{font-family:sans-serif;color:#F1F1F2;font-size:12pt}h2,h3,h4{margin:10px 0 4px 0}"
                + "a{color:#42A5F5}blockquote{margin:6px 0;padding-left:8px;color:#B4B4B8}ul{margin-top:2px;margin-left:18px}li{margin-bottom:3px}</style>";
        String head = "<p><b>" + Md.esc(r.name == null || r.name.isEmpty() ? r.tag : r.name) + "</b> is available. You have " + Md.esc(DeskMain.VERSION) + ".</p>";
        notes.setText("<html><head>" + css + "</head><body>" + head + Md.toHtml(r.notes) + "</body></html>");
        notes.addHyperlinkListener(e -> { if (e.getEventType() == javax.swing.event.HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) DeskActions.browse(e.getURL().toString()); });
        notes.setCaretPosition(0);
        JScrollPane sp = DeskUi.scroll(notes);
        sp.setPreferredSize(new Dimension(620, 420));
        if (asset == null) {
            if (DeskUi.dialog(parent, "Update available", sp, "Open release page", "Later") == 0) DeskActions.browse(r.pageUrl);
            return;
        }
        String size = asset.size > 0 ? " (" + Library.fmtSize(asset.size) + ")" : "";
        int w = DeskUi.dialog(parent, "Update available", sp, "Download and install" + size, "Release page", "Later");
        if (w == 1) DeskActions.browse(r.pageUrl);
        if (w != 0) return;
        Updates.Asset fa = asset;
        File dir = new File(System.getProperty("user.home"), "Downloads");
        if (!dir.isDirectory()) dir = new File(System.getProperty("user.home"));
        File to = new File(dir, fa.name);
        Updates.Cancel cancel = new Updates.Cancel();
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Downloading " + fa.name + "…").cancellable(() -> cancel.stop = true);
        pd.setVisible(true);
        DeskActions.bg(() -> {
            String err = null;
            try { Updates.download(r, fa, to, (d, t) -> pd.setMessage("Downloading " + r.tag + ": " + Library.fmtSize(d) + (t > 0 ? " of " + Library.fmtSize(t) + " " + (d * 100 / t) + "%" : "")), cancel); }
            catch (Exception e) { err = e.getMessage(); }
            String fe = err;
            Store.log(null, "download", "Update " + r.tag, fe == null ? fa.name + ", " + Library.fmtSize(to.length()) + ", checksum verified" : "Failed: " + fe, fe == null);
            DeskActions.ui(() -> {
                pd.close();
                if (fe != null) { if (!cancel.stop && DeskUi.confirm(parent, "Update not installed", fe, "Open release page")) DeskActions.browse(r.pageUrl); return; }
                install(parent, to, r.tag);
            });
        });
    }

    /** Opens or applies the downloaded update, depending on how Insula was installed. */
    static void install(Component parent, File f, String tag) {
        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
        try {
            if (n.endsWith(".msi")) {
                if (!DeskUi.confirm(parent, "Install " + tag + "?", "Insula closes and the installer opens. Your studies and settings are kept.", "Install now")) { DeskActions.reveal(f); return; }
                new ProcessBuilder("msiexec", "/i", f.getAbsolutePath(), "/passive").start();   // progress only, no questions
                System.exit(0);
            } else if (n.endsWith(".dmg")) {
                Desktop.getDesktop().open(f);
                DeskUi.info(parent, "Install " + tag, "The disk image is open. Quit Insula, drag Insula to Applications, and choose Replace. Your studies and settings are kept.");
            } else if (n.endsWith(".appimage")) {
                File self = new File(System.getenv("APPIMAGE"));
                File tmp = new File(self.getParentFile(), self.getName() + ".new");
                java.nio.file.Files.copy(f.toPath(), tmp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                tmp.setExecutable(true, false);
                java.nio.file.Files.move(tmp.toPath(), self.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                f.delete();
                if (DeskUi.confirm(parent, "Updated to " + tag, "The AppImage was replaced. Restart Insula now?", "Restart")) { new ProcessBuilder(self.getAbsolutePath()).start(); System.exit(0); }
            } else if (n.endsWith(".deb")) {
                DeskUi.info(parent, "Install " + tag, "Saved to " + f.getParent() + ". Install it with your software installer, or in a terminal:\n\nsudo apt install ./" + f.getName() + "\n\nThen reopen Insula.");
                try { Desktop.getDesktop().open(f); } catch (Exception ignored) { DeskActions.reveal(f); }
            } else if (n.endsWith(".jar")) {
                String java = new File(new File(System.getProperty("java.home"), "bin"), DeskPlatform.isWindows() ? "javaw.exe" : "java").getPath();
                if (DeskUi.confirm(parent, "Downloaded " + tag, "Saved as " + f.getAbsolutePath() + ". Start the new version now?", "Restart")) { new ProcessBuilder(java, "-jar", f.getAbsolutePath()).start(); System.exit(0); }
            } else {
                DeskUi.info(parent, "Downloaded " + tag, "Saved to " + f.getAbsolutePath() + ". Unpack it over the old copy.");
                DeskActions.reveal(f);
            }
        } catch (Exception e) {
            DeskUi.info(parent, "Couldn't open the update", "It's saved at " + f.getAbsolutePath() + " (" + e.getMessage() + ").");
            DeskActions.reveal(f);
        }
    }
}
