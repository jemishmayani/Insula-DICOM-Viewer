/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Import, export, and information actions shared by the library and viewer windows. */
final class DeskActions {
    static String stamp() { return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()); }

    static KV prefs() { return Platform.get().prefs("insula"); }

    static void bg(Runnable r) { Thread t = new Thread(r, "insula-task"); t.setDaemon(true); t.start(); }

    static void ui(Runnable r) { SwingUtilities.invokeLater(r); }

    // ---------------- files ----------------
    static File lastDir() {
        String d = prefs().getString("last_dir", "");
        File f = d.isEmpty() ? new File(System.getProperty("user.home")) : new File(d);
        return f.isDirectory() ? f : new File(System.getProperty("user.home"));
    }

    static void rememberDir(File f) { if (f != null) prefs().edit().putString("last_dir", (f.isDirectory() ? f : f.getParentFile()).getAbsolutePath()).apply(); }

    static Frame frame(Component c) {
        Window w = DeskUi.owner(c);
        while (w != null && !(w instanceof Frame)) w = w.getOwner();
        return (Frame) w;
    }

    /** Native open dialog for one or more files. */
    static File[] openFiles(Component parent, String title, boolean multiple) {
        FileDialog fd = new FileDialog(frame(parent), title, FileDialog.LOAD);
        fd.setMultipleMode(multiple);
        fd.setDirectory(lastDir().getAbsolutePath());
        fd.setVisible(true);
        File[] f = fd.getFiles();
        if (f != null && f.length > 0) rememberDir(f[0]);
        return f == null ? new File[0] : f;
    }

    static File openFolder(Component parent, String title) {
        if (DeskPlatform.isMac()) {
            System.setProperty("apple.awt.fileDialogForDirectories", "true");
            try {
                FileDialog fd = new FileDialog(frame(parent), title, FileDialog.LOAD);
                fd.setDirectory(lastDir().getAbsolutePath());
                fd.setVisible(true);
                if (fd.getFile() == null) return null;
                File f = new File(fd.getDirectory(), fd.getFile());
                rememberDir(f);
                return f;
            } finally { System.setProperty("apple.awt.fileDialogForDirectories", "false"); }
        }
        JFileChooser fc = new JFileChooser(lastDir());
        fc.setDialogTitle(title);
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return null;
        rememberDir(fc.getSelectedFile());
        return fc.getSelectedFile();
    }

    /** Native save dialog; returns the chosen file or null. */
    static File saveDialog(Component parent, String title, String name) {
        FileDialog fd = new FileDialog(frame(parent), title, FileDialog.SAVE);
        fd.setDirectory(lastDir().getAbsolutePath());
        fd.setFile(name);
        fd.setVisible(true);
        if (fd.getFile() == null) return null;
        File f = new File(fd.getDirectory(), fd.getFile());
        rememberDir(f);
        return f;
    }

    /** Asks where to save a finished export, copies it there, and offers to show it. */
    static void saveExport(Component parent, File made, String name) {
        File to = saveDialog(parent, "Save " + name, name);
        if (to == null) return;
        try {
            Files.copy(made.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
            DeskUi.toast(parent, "Saved " + to.getName() + ".");
        } catch (IOException e) { DeskUi.info(parent, "Couldn't save", DeskUi.friendly(e)); }
    }

    static void saveBytes(Component parent, byte[] data, String name) {
        File to = saveDialog(parent, "Save " + name, name);
        if (to == null) return;
        try (FileOutputStream fo = new FileOutputStream(to)) { fo.write(data); DeskUi.toast(parent, "Saved " + to.getName() + "."); }
        catch (IOException e) { DeskUi.info(parent, "Couldn't save", DeskUi.friendly(e)); }
    }

    static void reveal(File f) {
        try { if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(f.isDirectory() ? f : f.getParentFile()); } catch (Exception ignored) { }
    }

    static void browse(String url) {
        try { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(new java.net.URI(url)); } catch (Exception ignored) { }
    }

    // ---------------- import ----------------
    static String summary(int[] st) {
        String msg = st[0] + " image" + (st[0] == 1 ? "" : "s") + " imported";
        if (st[2] > 0) msg += ", " + st[2] + " already in library";
        if (st[1] > 0) msg += ", " + st[1] + " skipped (not DICOM or unreadable)";
        return msg;
    }

    static void collect(File f, List<File> out, int depth) {
        if (f.getName().startsWith(".") && depth > 0) return;
        if (f.isDirectory()) {
            if (depth > 24) return;
            File[] k = f.listFiles();
            if (k == null) return;
            java.util.Arrays.sort(k);
            for (File c : k) collect(c, out, depth + 1);
        } else if (f.isFile()) out.add(f);
    }

    /** Imports files, folders (searched inside), ZIPs, and study sets, with progress. */
    static void importFiles(Component parent, List<File> given, Runnable after) {
        if (given.isEmpty()) return;
        boolean folder = false;
        for (File f : given) if (f.isDirectory()) folder = true;
        final boolean isFolder = folder;
        DeskUi.Busy pd = new DeskUi.Busy(parent, folder ? "Scanning folder…" : "Importing…").cancellable(() -> { }).pausable(on -> { });
        pd.setVisible(true);
        bg(() -> {
            int[] st = new int[3];
            List<byte[]> manifests = java.util.Collections.synchronizedList(new ArrayList<>());
            List<File> files = new ArrayList<>();
            for (File f : given) collect(f, files, 0);
            int total = files.size();
            long t0 = System.currentTimeMillis();
            // Several files at a time: each is identified from its header and copied by the system, so disks and
            // network drives stay busy. Progress is shown at most every quarter second.
            java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger(), done = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicLong bytesA = new java.util.concurrent.atomic.AtomicLong(), lastMsg = new java.util.concurrent.atomic.AtomicLong();
            boolean[] processed = new boolean[total];
            int nThreads = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()));
            Thread[] ts = new Thread[Math.min(nThreads, Math.max(1, total))];
            for (int t = 0; t < ts.length; t++) {
                ts[t] = new Thread(() -> {
                    int i;
                    while ((i = next.getAndIncrement()) < total) {
                        while (pd.paused && !pd.cancelled) { try { Thread.sleep(200); } catch (InterruptedException ex) { break; } }
                        if (pd.cancelled) { next.set(total); break; }
                        processed[i] = true;
                        File f = files.get(i);
                        try { Library.importFile(f, st, manifests); bytesA.addAndGet(f.length()); }
                        catch (Throwable e) { Library.bump(st, 1); }
                        int k = done.incrementAndGet();
                        long now = System.currentTimeMillis(), last = lastMsg.get();
                        if ((now - last > 250 && lastMsg.compareAndSet(last, now)) || k == total) {
                            int added;
                            synchronized (st) { added = st[0]; }
                            pd.sDone = k; pd.sTotal = total; pd.sBytes = bytesA.get(); pd.sUnit = "files";
                            pd.setMessage("Importing: " + added + " images added", (int) (k * 100L / Math.max(1, total)));
                        }
                    }
                }, "insula-import-" + t);
                ts[t].setDaemon(true);
                ts[t].start();
            }
            for (Thread t : ts) { try { t.join(); } catch (InterruptedException ignored) { } }
            long bytes = bytesA.get();
            StringBuilder extra = new StringBuilder();
            for (byte[] m : manifests) { String r = Backup.applyManifest(null, m); if (!r.isEmpty()) extra.append(" ").append(r).append("."); }
            double secs = Math.max(0.1, (System.currentTimeMillis() - t0) / 1000.0);
            String name = isFolder ? "Folder import" : (total == 1 ? "File import: " + files.get(0).getName() : total + " files imported");
            List<File> left = new ArrayList<>();
            for (int i = 0; i < total; i++) if (!processed[i]) left.add(files.get(i));
            Store.log(null, isFolder ? "folder" : "file", name + (left.isEmpty() ? "" : " (stopped)"), summary(st) + ", " + Library.fmtSize(bytes) + " at " + Library.fmtSize((long) (bytes / secs)) + "/s"
                    + (left.isEmpty() ? "" : ", " + left.size() + " files not imported yet"), (st[0] > 0 || st[2] > 0) && left.isEmpty(), left.isEmpty() ? null : Store.retryImport(left));
            ui(() -> {
                pd.close();
                if (after != null) after.run();
                if (total == 0) DeskUi.toast(parent, "No files found there.");
                else DeskUi.toast(parent, (pd.cancelled ? "Import stopped. " : "") + summary(st) + "." + extra);
            });
        });
    }

    /**
     * Files opened from the system (double-click, "Open with", or the command line): imports them, then opens the
     * study if they all belong to one.
     */
    static void openFromSystem(DeskLibrary lib, List<File> files) {
        java.util.Set<String> uids = new java.util.HashSet<>();
        boolean known = true;
        for (File f : files) {
            if (!f.isFile()) { known = false; break; }
            try {
                Dicom.DataSet ds = Dicom.parse(f.length() < (64L << 20) ? Library.readFile(f) : Library.readHead(f, 1 << 20));
                String u = ds.str(0x0020000D);
                if (u.isEmpty()) { known = false; break; }
                uids.add(u);
            } catch (Throwable t) { known = false; break; }
        }
        String only = known && uids.size() == 1 ? uids.iterator().next() : null;
        importFiles(lib, files, () -> {
            lib.refresh();
            Library.Study s = only == null ? null : Library.study(only);
            if (s != null) lib.openStudy(s);
        });
    }

    static void askLink(Component parent, Runnable after) {
        String u = DeskUi.input(parent, "Download link", "A direct link to a DICOM file or a ZIP of DICOM files.", "https://");
        if (u == null || u.isEmpty() || u.equals("https://")) return;
        if (!u.startsWith("http")) u = "https://" + u;
        download(parent, u, after);
    }

    static void download(Component parent, String url, Runnable after) {
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Connecting…");
        pd.setVisible(true);
        bg(() -> {
            int[] st = new int[3];
            String err = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(120000);
                c.setInstanceFollowRedirects(true);
                int code = c.getResponseCode();
                if (code >= 400) throw new IOException("The server answered HTTP " + code + ".");
                long len = c.getContentLengthLong();
                InputStream in = new FilterInputStream(c.getInputStream()) {
                    long n, last;
                    @Override public int read(byte[] b, int o, int l) throws IOException {
                        int r = super.read(b, o, l);
                        if (r > 0) { n += r; if (n - last > 512 * 1024) { last = n; pd.setMessage("Downloading " + Library.fmtSize(n) + (len > 0 ? " of " + Library.fmtSize(len) + " " + (n * 100 / len) + "%" : "")); } }
                        return r;
                    }
                };
                Library.importStream(in, st, null);
                in.close();
                c.disconnect();
            } catch (Exception e) { err = DeskUi.friendly(e); }
            String fe = err, host = url;
            try { host = new URL(url).getHost(); } catch (Exception ignored) { }
            Store.log(null, "download", "Download from " + host, fe != null ? "Failed: " + fe : summary(st), fe == null && st[0] + st[2] > 0);
            ui(() -> {
                pd.close();
                if (after != null) after.run();
                if (fe != null) DeskUi.info(parent, "Download failed", fe);
                else if (st[0] + st[2] == 0) DeskUi.info(parent, "Nothing imported", "The link didn't contain DICOM files. Check that it points to a DICOM file or a ZIP, not a web page.");
                else DeskUi.toast(parent, summary(st) + ".");
            });
        });
    }

    /** Creates the synthetic prior and current demo studies, then calls back with the current one. */
    static void loadDemo(Component parent, Consumer<Library.Study> opened) {
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Creating the demo study…");
        pd.setVisible(true);
        bg(() -> {
            String err = null;
            try {
                DemoStudy.create((done, total) -> { if (done % 8 == 0) pd.setMessage("Creating the demo study… " + (done * 100 / total) + "%"); });
                for (int w = 0; w < 2; w++) { Store.setSource(null, DemoStudy.studyUid(w), "Insula demo (synthetic)"); Store.addToAlbum(null, "Demo", DemoStudy.studyUid(w)); }
            } catch (Throwable t) { err = DeskUi.friendly(t); }
            String fe = err;
            ui(() -> {
                pd.close();
                if (fe != null) { DeskUi.info(parent, "Couldn't create the demo", fe); return; }
                Library.Study cur = Library.study(DemoStudy.studyUid(1));
                if (cur != null) opened.accept(cur);
            });
        });
    }

    // ---------------- export ----------------
    /**
     * Export to a CD, DVD, or USB stick: a DICOM file-set (DICOMDIR and the images, readable by other viewers and PACS)
     * in a folder you choose, plus a copy of Insula for Windows when this is the installed Windows app, with
     * autorun.inf and a README. Burn the folder's contents to the disc's top level, or copy them to the stick.
     */
    static void exportDisc(Component parent, List<Library.Study> studies) {
        if (studies.isEmpty()) return;
        List<Library.ImageInfo> imgs = new ArrayList<>();
        for (Library.Study st : studies) for (Library.Series se : st.series) imgs.addAll(se.images);
        File base = openFolder(parent, "Choose an empty folder (or a USB stick) for the disc");
        if (base == null) return;
        File[] existing = base.listFiles();
        File dir = base;
        if (existing != null && existing.length > 0 && !new File(base, "DICOMDIR").exists()) {
            dir = new File(base, "INSULA_DISC");
            for (int k = 2; dir.exists(); k++) dir = new File(base, "INSULA_DISC_" + k);
        }
        final File out = dir;
        boolean withViewer = DeskPlatform.isWindows() && System.getProperty("jpackage.app-path") != null;
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Writing the disc folder…");
        pd.setVisible(true);
        bg(() -> {
            String err = null;
            int n = 0;
            try {
                out.mkdirs();
                n = DicomDir.write(fileList(imgs), out, "INSULA", (d, t) -> pd.setMessage("Copying image " + d + " of " + t, d * (withViewer ? 70 : 100) / Math.max(1, t)));
                String readme = "Images for a DICOM viewer\r\n\r\n"
                        + "This disc holds medical images in the standard DICOM format: the DICOMDIR file lists them and the DICOM folder holds them.\r\n"
                        + "Any DICOM viewer or PACS can open it: open the DICOMDIR file, or import the whole disc.\r\n\r\n"
                        + (withViewer ? "On Windows, open VIEWER\\Insula DICOM Viewer.exe (or run START.bat) to view the images without installing anything.\r\n\r\n" : "")
                        + "Free viewer: Insula DICOM Viewer, https://github.com/jemishmayani/Insula-DICOM-Viewer\r\n"
                        + "Not for diagnosis unless your clinic has approved the viewer for that use.\r\n";
                try (FileOutputStream fo = new FileOutputStream(new File(out, "README.TXT"))) { fo.write(readme.getBytes(StandardCharsets.UTF_8)); }
                if (withViewer) {
                    File app = new File(System.getProperty("jpackage.app-path")).getParentFile();
                    File dst = new File(out, "VIEWER");
                    copyTree(app, dst, (d, t) -> pd.setMessage("Adding the viewer " + d + " of " + t, 70 + d * 30 / Math.max(1, t)));
                    String exe = new File(System.getProperty("jpackage.app-path")).getName();
                    String autorun = "[autorun]\r\nopen=VIEWER\\" + exe + " DICOMDIR\r\nicon=VIEWER\\" + exe + ",0\r\nlabel=Medical images\r\naction=View medical images (Insula)\r\n";
                    try (FileOutputStream fo = new FileOutputStream(new File(out, "AUTORUN.INF"))) { fo.write(autorun.getBytes(StandardCharsets.US_ASCII)); }
                    String bat = "@echo off\r\nstart \"\" \"%~dp0VIEWER\\" + exe + "\" \"%~dp0DICOMDIR\"\r\n";
                    try (FileOutputStream fo = new FileOutputStream(new File(out, "START.BAT"))) { fo.write(bat.getBytes(StandardCharsets.US_ASCII)); }
                }
            } catch (Exception e) { err = DeskUi.friendly(e); }
            final String fe = err;
            final int fn = n;
            ui(() -> {
                pd.close();
                if (fe != null) { DeskUi.info(parent, "Couldn't write the disc folder", fe); return; }
                Store.log(null, "share", "Disc folder", fn + " images, " + out.getAbsolutePath(), true);
                DeskUi.info(parent, "Disc folder ready", fn + " images with a DICOMDIR in " + out.getAbsolutePath() + "."
                        + (withViewer ? " A copy of Insula is in VIEWER (Windows), with START.BAT." : " Other computers can open it with any DICOM viewer.")
                        + " Burn the folder's contents to the top level of a CD or DVD, or copy them to a USB stick. Images are not anonymized.");
                browse(out.toURI().toString());
            });
        });
    }

    interface CopyProgress { void update(int done, int total); }

    static void copyTree(File src, File dst, CopyProgress p) throws IOException {
        List<File> all = new ArrayList<>();
        collect(src, all);
        int i = 0;
        for (File f : all) {
            File t = new File(dst, src.toPath().relativize(f.toPath()).toString());
            t.getParentFile().mkdirs();
            java.nio.file.Files.copy(f.toPath(), t.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if (++i % 20 == 0) p.update(i, all.size());
        }
    }

    static void collect(File d, List<File> out) {
        File[] l = d.listFiles();
        if (l == null) return;
        for (File f : l) if (f.isDirectory()) collect(f, out); else out.add(f);
    }

    static List<File> fileList(List<Library.ImageInfo> l) { List<File> f = new ArrayList<>(); for (Library.ImageInfo i : l) f.add(i.file); return f; }

    static List<File> studyFiles(Library.Study s) {
        List<Library.ImageInfo> all = new ArrayList<>();
        for (Library.Series se : s.series) all.addAll(se.images);
        return fileList(all);
    }

    /**
     * Images likely to have patient details burned into the pixels (ultrasound, screen captures, dose reports): asks
     * whether to leave them out. Returns the images to export, or null if cancelled.
     */
    static List<Library.ImageInfo> burnedInCheck(Component parent, List<Library.ImageInfo> imgs) {
        String sum = Anonymizer.burnedInSummary(imgs);
        if (sum == null) return imgs;
        List<Library.ImageInfo> safe = Anonymizer.withoutBurnedIn(imgs);
        int risky = imgs.size() - safe.size();
        String[] labels = safe.isEmpty() ? new String[]{"Include them: I'll check the pixels before sharing"}
                : new String[]{"Leave them out: export the other " + safe.size() + " images", "Include them: I'll check the pixels before sharing"};
        String[] icons = safe.isEmpty() ? new String[]{"eye"} : new String[]{"shield", "eye"};
        int w = DeskUi.choose(parent, "Text in the pixels?", "<html><div style='width:440px'>" + DeskUi.esc(Anonymizer.burnedInQuestion(risky, imgs.size(), sum)) + "</div></html>", icons, labels);
        if (w < 0) return null;
        return !safe.isEmpty() && w == 0 ? safe : imgs;
    }

    /**
     * Optional password for an exported ZIP (AES-256). Returns an empty array for no password, null if cancelled.
     */
    static char[] askZipPassword(Component parent) {
        JPasswordField a = new JPasswordField(18), b = new JPasswordField(18);
        JPanel p = new JPanel(new GridLayout(0, 1, 0, 6));
        p.setOpaque(false);
        p.add(DeskUi.label("<html><div style='width:360px'>To protect the ZIP with a password (AES-256: opens in Windows, 7-Zip, and macOS), type it twice. Leave both empty for an ordinary ZIP. Send the password separately from the file.</div></html>", 13f, DeskUi.TEXT));
        p.add(DeskUi.label("Password", 12.5f, DeskUi.SUB));
        p.add(a);
        p.add(DeskUi.label("Again", 12.5f, DeskUi.SUB));
        p.add(b);
        while (true) {
            int r = JOptionPane.showConfirmDialog(parent, p, "Password for the ZIP (optional)", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (r != JOptionPane.OK_OPTION) return null;
            char[] x = a.getPassword(), y = b.getPassword();
            if (!java.util.Arrays.equals(x, y)) { DeskUi.info(parent, "Passwords differ", "The two passwords don't match. Type them again."); continue; }
            if (x.length > 0 && x.length < 6) { DeskUi.info(parent, "Password too short", "Use at least 6 characters (longer is better), or leave both empty."); continue; }
            return x;
        }
    }

    static void exportAnon(Component parent, List<Library.ImageInfo> imgs, String what) {
        if (!DeskUi.notice(parent, Notices.ANONYMIZE, "Export " + what)) return;
        List<Library.ImageInfo> chosen = burnedInCheck(parent, imgs);
        if (chosen == null) return;
        List<File> files = fileList(chosen);
        char[] pw = askZipPassword(parent);
        if (pw == null) return;
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Anonymizing…");
        pd.setVisible(true);
        bg(() -> {
            boolean[] warn = {false};
            File out = new File(Library.exportDir, "anonymized_" + stamp() + ".zip");
            String err = null;
            int n = 0;
            try { n = Anonymizer.writeZip(files, out, warn, (d, t, m) -> pd.setMessage("Anonymizing " + d + " of " + t + " " + (d * 100 / Math.max(1, t)) + "%"), pw.length > 0 ? pw : null); }
            catch (Exception e) { err = DeskUi.friendly(e); }
            String fe = err;
            int fn = n;
            Store.log(null, "share", "Anonymized export", fe == null ? fn + " images, " + Library.fmtSize(out.length()) : "Failed: " + fe, fe == null && fn > 0);
            ui(() -> {
                pd.close();
                if (fe != null || fn == 0) { DeskUi.info(parent, "Export failed", fe != null ? fe : "No images could be exported."); return; }
                if (warn[0]) DeskUi.notice(parent, Notices.BURNED_IN, null);
                saveExport(parent, out, out.getName());
            });
        });
    }

    /** Asks for a name and whether to anonymize, then packs the studies into a study-set ZIP. */
    static void exportStudySet(Component parent, List<Library.Study> studies, String defaultName) {
        if (studies.isEmpty()) { DeskUi.toast(parent, "There are no studies to export."); return; }
        JPanel p = DeskUi.col();
        JTextField name = DeskUi.field("Study set name");
        name.setText(defaultName);
        name.setAlignmentX(0);
        p.add(name);
        p.add(Box.createVerticalStrut(8));
        JCheckBox anon = new JCheckBox("Anonymize patient details");
        anon.setOpaque(false);
        anon.setAlignmentX(0);
        p.add(anon);
        int imgs = 0;
        for (Library.Study s : studies) imgs += s.imageCount();
        JComponent note = (JComponent) DeskUi.wrap(studies.size() + " stud" + (studies.size() == 1 ? "y" : "ies") + ", " + imgs + " files. Includes measurements, annotations, key images, and album membership. "
                + "Anyone with the file can open it in Insula or any DICOM viewer.");
        note.setForeground(DeskUi.SUB);
        note.setAlignmentX(0);
        p.add(Box.createVerticalStrut(6));
        p.add(note);
        if (DeskUi.dialog(parent, "Export study set", p, "Export", "Cancel") != 0) return;
        String n0 = name.getText().trim();
        String n = n0.isEmpty() ? "Study set" : n0;
        boolean an = anon.isSelected();
        if (an) {
            List<Library.ImageInfo> all = new ArrayList<>();
            for (Library.Study s : studies) for (Library.Series se : s.series) all.addAll(se.images);
            String sum = Anonymizer.burnedInSummary(all);
            if (sum != null && !DeskUi.confirm(parent, "Text in the pixels?", Anonymizer.burnedInQuestion(all.size() - Anonymizer.withoutBurnedIn(all).size(), all.size(), sum)
                    + " Check those images before sharing the study set.", "Export anyway")) return;
        }
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Packing study set…");
        pd.setVisible(true);
        bg(() -> {
            String safe = n.replaceAll("[^A-Za-z0-9 _-]", "").trim().replace(' ', '_');
            if (safe.isEmpty()) safe = "study_set";
            File out = new File(Library.exportDir, safe + ".insula.zip");
            String err = null;
            int k = 0;
            try { k = Backup.exportStudySet(null, studies, n, an, out, (d, t, m) -> pd.setMessage("Packing study set… " + d + " of " + t + " " + (d * 100 / Math.max(1, t)) + "%")); }
            catch (Exception e) { err = DeskUi.friendly(e); }
            String fe = err;
            int fk = k;
            Store.log(null, "share", "Exported study set \"" + n + "\"", fe == null ? fk + " files, " + Library.fmtSize(out.length()) + (an ? ", anonymized" : "") : "Failed: " + fe, fe == null);
            ui(() -> {
                pd.close();
                if (fe != null) { DeskUi.info(parent, "Export failed", fe); return; }
                saveExport(parent, out, out.getName());
            });
        });
    }

    // ---------------- information ----------------
    static void studyInfo(Component parent, Library.Study s, boolean hide) {
        StringBuilder sb = new StringBuilder();
        if (!hide) {
            sb.append("Patient: ").append(s.patientName).append('\n');
            if (!s.patientId.isEmpty()) sb.append("Patient ID: ").append(s.patientId).append('\n');
            if (!s.birthDate.isEmpty()) sb.append("Birth date: ").append(Library.fmtDateLong(s.birthDate)).append('\n');
        }
        if (!s.ageSex().isEmpty()) sb.append("Age/sex: ").append(s.ageSex()).append('\n');
        sb.append("\nStudy: ").append(s.desc.isEmpty() ? "(no description)" : s.desc).append('\n');
        sb.append("Date: ").append(Library.fmtDateLong(s.date)).append(' ').append(Library.fmtTime(s.time)).append('\n');
        if (!hide && !s.accession.isEmpty()) sb.append("Accession: ").append(s.accession).append('\n');
        if (!hide && !s.institution.isEmpty()) sb.append("Institution: ").append(s.institution).append('\n');
        sb.append("Modalities: ").append(s.modalities()).append('\n');
        String src = Store.source(null, s.uid);
        if (!src.isEmpty()) sb.append("Downloaded from: ").append(src).append('\n');
        sb.append(s.series.size()).append(" series, ").append(s.imageCount()).append(" files, ").append(Library.fmtSize(s.bytes())).append("\n\nSeries:\n");
        for (Library.Series se : s.series) sb.append("  ").append(se.number).append("  ").append(se.desc.isEmpty() ? se.modality : se.desc).append("  (").append(se.slices().size()).append(")\n");
        JTextArea t = textArea(sb.toString().trim(), false);
        JScrollPane sp = DeskUi.scroll(t);
        sp.setPreferredSize(new Dimension(460, Math.min(460, t.getPreferredSize().height + 10)));
        DeskUi.dialog(parent, "Study details", sp);
    }

    static JTextArea textArea(String s, boolean mono) {
        JTextArea t = new JTextArea(s);
        t.setEditable(false);
        t.setLineWrap(!mono);
        t.setWrapStyleWord(true);
        t.setBackground(DeskUi.BAR);
        t.setForeground(DeskUi.TEXT);
        t.setFont(mono ? new Font(Font.MONOSPACED, Font.PLAIN, 12) : DeskUi.font(13.5f, Font.PLAIN));
        t.setBorder(new EmptyBorder(2, 2, 2, 2));
        return t;
    }

    /** Every DICOM tag in a file, with a filter. */
    static void showTags(Component parent, File f) {
        List<String> all = new ArrayList<>();
        try {
            Dicom.DataSet ds = Dicom.parse(Library.readFile(f));
            all.add("Transfer syntax: " + Dicom.tsName(ds.transferSyntax));
            addTags(all, ds, 0);
        } catch (Exception e) { all.add("Could not read file: " + DeskUi.friendly(e)); }
        JDialog d = new JDialog(DeskUi.owner(parent), "DICOM tags: " + f.getName(), Dialog.ModalityType.MODELESS);
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBackground(DeskUi.BAR);
        root.setBorder(new EmptyBorder(12, 12, 12, 12));
        JTextField q = DeskUi.field("Filter by tag, name, or value");
        root.add(q, BorderLayout.NORTH);
        JTextArea ta = textArea(String.join("\n", all), true);
        ta.setBackground(DeskUi.BG);
        root.add(DeskUi.scroll(ta), BorderLayout.CENTER);
        q.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            void go() {
                String s = q.getText().toLowerCase(Locale.ROOT).trim();
                StringBuilder sb = new StringBuilder();
                for (String l : all) if (s.isEmpty() || l.toLowerCase(Locale.ROOT).contains(s)) sb.append(l).append('\n');
                ta.setText(sb.toString());
                ta.setCaretPosition(0);
            }
            public void insertUpdate(javax.swing.event.DocumentEvent e) { go(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { go(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { go(); }
        });
        ta.setCaretPosition(0);
        d.setContentPane(root);
        d.setSize(860, 680);
        d.setLocationRelativeTo(DeskUi.owner(parent));
        d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.setVisible(true);
    }

    // ---------------- send to PACS (STOW-RS) ----------------
    /** Picks a PACS profile and sends the images over DICOMweb STOW-RS, with pause, cancel, and Retry for failures. */
    static void sendToPacs(Component parent, List<Library.ImageInfo> imgs, String what) {
        List<Store.Profile> ps = Store.profiles(null);
        if (ps.isEmpty()) { DeskUi.info(parent, "No PACS profiles", "Add a PACS profile first (PACS › Profiles). Sending uses the same DICOMweb address as search and download."); return; }
        String[] labels = new String[ps.size()], icons = new String[ps.size()];
        for (int i = 0; i < ps.size(); i++) { labels[i] = ps.get(i).label(); icons[i] = "server"; }
        int w = DeskUi.choose(parent, "Send " + what + " to which PACS?", imgs.size() + " images, sent unchanged (not anonymized) over DICOMweb (STOW-RS).", icons, labels);
        if (w < 0) return;
        Store.Profile prof = ps.get(w);
        if (!DeskUi.confirm(parent, "Send to " + prof.name + "?", "The images go unchanged, with the patient's details, to " + prof.base()
                + ". Only send to a PACS you are allowed to use for this patient.", "Send")) return;
        sendFiles(parent, prof, fileList(imgs), what);
    }

    static void sendFiles(Component parent, Store.Profile prof, List<File> files, String what) {
        Stow.Control ctl = new Stow.Control();
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Sending to " + prof.name + "…").cancellable(() -> ctl.cancel = true).pausable(on -> ctl.paused = on);
        pd.setVisible(true);
        long t0 = System.currentTimeMillis();
        bg(() -> {
            long totalBytes = 0;
            for (File f : files) totalBytes += f.length();
            long tb = totalBytes;
            Stow.Result r = Stow.send(prof, files, ctl, (d, t, m) -> { pd.sDone = d; pd.sTotal = t; pd.sBytes = (long) (tb * (d / (double) Math.max(1, t))); pd.sUnit = "images"; pd.setMessage("Sending to " + prof.name, d * 100 / Math.max(1, t)); });
            long secs = Math.max(1, (System.currentTimeMillis() - t0) / 1000);
            boolean ok = r.failed == 0 && !ctl.cancel;
            String detail = r.sent + " image" + (r.sent == 1 ? "" : "s") + " sent" + (r.failed > 0 ? ", " + r.failed + " not sent" : "") + " in " + secs + " s" + (r.message != null && !ok ? ". " + r.message : "");
            Store.log(null, "server", "Sent " + what + " to " + prof.name, detail, ok, ok ? null : Store.retrySend(prof.id, r.failedFiles));
            ui(() -> {
                pd.close();
                if (DeskLibrary.instance != null) DeskLibrary.instance.refresh();
                if (ok) DeskUi.toast(parent, r.sent + " images sent to " + prof.name + ".");
                else DeskUi.info(parent, ctl.cancel ? "Sending stopped" : "Some images weren't sent", detail + (r.failedFiles.isEmpty() ? "" : "\n\nRetry them from Transfers."));
            });
        });
    }

    /** Runs a failed transfer again (Transfers page): send, download, or import. */
    static void retry(Component parent, Store.Transfer t) {
        org.json.JSONObject o;
        try { o = new org.json.JSONObject(t.retry); } catch (Exception e) { return; }
        String type = o.optString("type");
        if (type.equals("import")) {
            List<File> f = Store.retryFiles(o);
            if (f.isEmpty()) { DeskUi.info(parent, "Nothing to retry", "The files are no longer there."); return; }
            importFiles(parent, f, () -> { if (DeskLibrary.instance != null) DeskLibrary.instance.refresh(); });
            return;
        }
        Store.Profile prof = Store.profile(null, o.optString("profile"));
        if (prof == null) { DeskUi.info(parent, "Profile removed", "The PACS profile used for this transfer no longer exists."); return; }
        if (type.equals("send")) {
            List<File> f = Store.retryFiles(o);
            if (f.isEmpty()) { DeskUi.info(parent, "Nothing to retry", "The images are no longer in the library."); return; }
            sendFiles(parent, prof, f, f.size() + " images");
        } else if (type.equals("download")) DeskPacs.download(parent, prof, o.optString("study"), o.optString("label"));
    }

    /** Reports, dose reports, documents, and presentation states of a study, as readable text (not raw tags). */
    static void showDocs(Component parent, List<Library.Series> series) {
        if (series.isEmpty()) { DeskUi.toast(parent, "This study has no reports or documents."); return; }
        bg(() -> {
            List<DocSummary.Doc> docs = DocSummary.read(series);
            ui(() -> {
                JDialog d = new JDialog(DeskUi.owner(parent), "Reports and documents", Dialog.ModalityType.MODELESS);
                JTabbedPane tabs = new JTabbedPane();
                for (DocSummary.Doc doc : docs) {
                    JPanel p = new JPanel(new BorderLayout(0, 8));
                    p.setBackground(DeskUi.BAR);
                    p.setBorder(new EmptyBorder(12, 12, 12, 12));
                    JPanel head = DeskUi.col();
                    head.add(DeskUi.title(doc.title, 16));
                    head.add(DeskUi.label(doc.kind, 12.5f, DeskUi.SUB));
                    p.add(head, BorderLayout.NORTH);
                    JTextArea ta = textArea(doc.text, false);
                    ta.setBackground(DeskUi.BG);
                    ta.setCaretPosition(0);
                    p.add(DeskUi.scroll(ta), BorderLayout.CENTER);
                    JPanel btns = DeskUi.row(8);
                    btns.add(new DeskUi.Btn("Copy text", "copy", DeskUi.Btn.NORMAL, e -> { Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(doc.title + "\n" + doc.text), null); DeskUi.toast(d, "Copied."); }));
                    if (doc.document != null) {
                        String ext = doc.mime != null && doc.mime.contains("pdf") ? ".pdf" : ".bin";
                        String name = doc.title.replaceAll("[^A-Za-z0-9 _-]", "").trim().replace(' ', '_');
                        btns.add(new DeskUi.Btn("Save document…", "save", DeskUi.Btn.PRIMARY, e -> saveBytes(d, pdfTrim(doc.document), (name.isEmpty() ? "document" : name) + ext)));
                    }
                    p.add(btns, BorderLayout.SOUTH);
                    String tab = doc.title.length() > 28 ? doc.title.substring(0, 27) + "…" : doc.title;
                    tabs.addTab(tab, p);
                }
                d.setContentPane(tabs);
                d.setSize(820, 680);
                d.setLocationRelativeTo(DeskUi.owner(parent));
                d.getRootPane().registerKeyboardAction(e -> d.dispose(), KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
                d.setVisible(true);
            });
        });
    }

    /** Drops the padding byte after a PDF's last %%EOF. */
    static byte[] pdfTrim(byte[] b) {
        int n = b.length;
        while (n > 0 && (b[n - 1] == 0 || b[n - 1] == ' ')) n--;
        return n == b.length ? b : java.util.Arrays.copyOf(b, n);
    }

    static void addTags(List<String> all, Dicom.DataSet ds, int depth) {
        if (all.size() > 20000) return;
        StringBuilder ind = new StringBuilder();
        for (int i = 0; i < depth; i++) ind.append("  ");
        for (Dicom.Element e : ds.map.values()) {
            all.add(String.format("%s(%04X,%04X) %s  %s: %s", ind, e.tag >>> 16, e.tag & 0xFFFF, e.vr, Dicom.Dict.name(e.tag), ds.valueString(e, 200)));
            if (e.items != null) {
                int i = 0;
                for (Dicom.DataSet it : e.items) {
                    all.add(ind + "  › Item " + (++i));
                    addTags(all, it, depth + 2);
                    if (all.size() > 20000) { all.add("(truncated)"); return; }
                }
            }
        }
    }

    /** Analyzes the series in the background and shows the Study Quality report. */
    static void showQuality(Component parent, Library.Series se) {
        if (se == null) return;
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Checking study quality…");
        pd.setVisible(true);
        bg(() -> {
            StudyQuality.Report r = StudyQuality.analyze(se);
            ui(() -> { pd.close(); quality(parent, se, r); });
        });
    }

    static Color rating(int r) {
        return r == StudyQuality.GOOD ? DeskUi.GOOD : r == StudyQuality.FAIR ? DeskUi.WARN : r == StudyQuality.POOR ? DeskUi.BAD : DeskUi.SUB;
    }

    static void quality(Component parent, Library.Series se, StudyQuality.Report r) {
        JPanel c = DeskUi.col();
        c.add(DeskUi.label(se.label(), 13, DeskUi.SUB));
        JLabel sum = new JLabel("<html><div style='width:440px'>" + DeskUi.esc(r.summary) + "</div></html>");
        sum.setFont(DeskUi.font(15.5f, Font.BOLD));
        sum.setForeground(rating(r.overall));
        sum.setBorder(new EmptyBorder(8, 0, 10, 0));
        c.add(sum);
        for (StudyQuality.Item it : r.items) {
            JPanel row = new JPanel(new BorderLayout(10, 0));
            row.setOpaque(false);
            row.setBorder(new EmptyBorder(5, 0, 5, 0));
            JLabel dot = DeskUi.label("●", 13, rating(it.rating));
            dot.setVerticalAlignment(SwingConstants.TOP);
            row.add(dot, BorderLayout.WEST);
            JPanel col = DeskUi.col();
            JPanel line = new JPanel(new BorderLayout(12, 0));
            line.setOpaque(false);
            line.add(DeskUi.label(it.name, 14, DeskUi.TEXT), BorderLayout.CENTER);
            line.add(DeskUi.label(it.value, 14, DeskUi.VALUE), BorderLayout.EAST);
            line.setAlignmentX(0);
            col.add(line);
            if (!it.note.isEmpty()) { JLabel n = new JLabel("<html><div style='width:400px'>" + DeskUi.esc(it.note) + "</div></html>"); n.setFont(DeskUi.font(12.5f, Font.PLAIN)); n.setForeground(DeskUi.SUB); n.setAlignmentX(0); col.add(n); }
            row.add(col, BorderLayout.CENTER);
            row.setAlignmentX(0);
            c.add(row);
        }
        JLabel foot = DeskUi.label("Green is good, amber limits some uses, red limits most. Grey items are for information.", 12, DeskUi.SUB);
        foot.setBorder(new EmptyBorder(10, 0, 0, 0));
        c.add(foot);
        for (Component k : c.getComponents()) ((JComponent) k).setAlignmentX(0);
        JScrollPane sp = DeskUi.scroll(c);
        sp.getViewport().setBackground(DeskUi.BAR);
        sp.setPreferredSize(new Dimension(500, Math.min(560, c.getPreferredSize().height + 10)));
        DeskUi.dialog(parent, "Study quality", sp);
    }
}
