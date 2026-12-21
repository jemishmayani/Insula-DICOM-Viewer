/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.swing.SwingUtilities;

/**
 * How other programs open studies in Insula (hospital information and reporting systems, scripts, file managers):
 *
 *   Insula files-or-folders…                  import them and open the study
 *   Insula --study 1.2.3…                     open a study already in the library by Study Instance UID
 *   Insula --accession A123 [--patient P9]    open by accession number (and patient ID)
 *   Insula --patient P9                       show the patient's studies in the library
 *   Insula "insula://open?study=1.2.3"        the same as links (study, accession, patient, file)
 *
 * A second launch hands its request to the window that's already open (over a local socket only this computer can
 * reach) and exits, so links and "Open with" don't start a second copy.
 */
final class DeskLaunch {
    private DeskLaunch() { }

    static final class Request {
        final List<File> files = new ArrayList<>();
        String study, accession, patient;
        boolean isEmpty() { return files.isEmpty() && study == null && accession == null && patient == null; }
        String encode() {
            StringBuilder b = new StringBuilder();
            for (File f : files) b.append("file\t").append(f.getAbsolutePath()).append('\n');
            if (study != null) b.append("study\t").append(study).append('\n');
            if (accession != null) b.append("accession\t").append(accession).append('\n');
            if (patient != null) b.append("patient\t").append(patient).append('\n');
            return b.toString();
        }
        static Request decode(String s) {
            Request r = new Request();
            for (String line : s.split("\n")) {
                int t = line.indexOf('\t');
                if (t < 0) continue;
                String k = line.substring(0, t), v = line.substring(t + 1);
                if (k.equals("file")) r.files.add(new File(v));
                else if (k.equals("study")) r.study = v;
                else if (k.equals("accession")) r.accession = v;
                else if (k.equals("patient")) r.patient = v;
            }
            return r;
        }
    }

    static Request parse(String[] args) {
        Request r = new Request();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("insula:")) { link(a, r); continue; }
            if ((a.equals("--study") || a.equals("--accession") || a.equals("--patient")) && i + 1 < args.length) {
                String v = args[++i].trim();
                if (a.equals("--study")) r.study = v; else if (a.equals("--accession")) r.accession = v; else r.patient = v;
                continue;
            }
            if (a.equals("--import") && i + 1 < args.length) a = args[++i];
            File f = new File(a).getAbsoluteFile();
            // A DICOMDIR stands for its whole disc or folder.
            if (f.isFile() && f.getName().equalsIgnoreCase("DICOMDIR") && f.getParentFile() != null) f = f.getParentFile();
            if (f.exists()) r.files.add(f);
        }
        return r;
    }

    /** insula://open?study=…&accession=…&patient=… (values URL-encoded). */
    static void link(String uri, Request r) {
        int q = uri.indexOf('?');
        if (q < 0) return;
        for (String kv : uri.substring(q + 1).split("&")) {
            int e = kv.indexOf('=');
            if (e < 0) continue;
            String k = kv.substring(0, e).toLowerCase(Locale.ROOT), v;
            try { v = URLDecoder.decode(kv.substring(e + 1), "UTF-8").trim(); } catch (Exception x) { continue; }
            if (v.isEmpty()) continue;
            switch (k) {
                case "study": case "studyuid": case "studyinstanceuid": r.study = v; break;
                case "accession": case "accessionnumber": r.accession = v; break;
                case "patient": case "patientid": r.patient = v; break;
                // no file= or path=: a web page or an email could name any file or folder, or a network share
                // (\\\\server\\share, which makes Windows send the user's sign-in to that server). Links only find
                // studies already in the library; files open from the command line or Open With.
                default: break;
            }
        }
    }

    // ---------------- single instance ----------------
    static File portFile() { return new File(((DeskPlatform) Platform.get()).data, ".instance"); }

    static java.nio.channels.FileLock lock;

    /** Takes the data folder's lock for this process; false if another Insula holds it. Released when the process ends. */
    static boolean acquireLock() {
        try {
            java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(new File(((DeskPlatform) Platform.get()).data, ".lock").toPath(),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
            lock = ch.tryLock();
            return lock != null;
        } catch (java.nio.channels.OverlappingFileLockException e) {
            return false;
        } catch (Exception e) {
            return true;   // a file system without locks (some network drives): run as before rather than not at all
        }
    }

    /** Sends the request to a running Insula; true if one took it (this launch should then exit). */
    static boolean handOff(Request r) {
        File pf = portFile();
        if (!pf.isFile()) return false;
        try {
            String[] p = new String(Library.readFile(pf), StandardCharsets.UTF_8).trim().split(" ");
            int port = Integer.parseInt(p[0]);
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 700);
                s.setSoTimeout(1500);
                OutputStream o = s.getOutputStream();
                o.write((p.length > 1 ? p[1] : "") .getBytes(StandardCharsets.UTF_8));
                o.write('\n');
                o.write(r.encode().getBytes(StandardCharsets.UTF_8));
                s.shutdownOutput();
                return s.getInputStream().read() == 'k';
            }
        } catch (Exception e) { return false; }
    }

    /** Listens for requests from later launches; each runs on the UI thread through handler. */
    static void listen(java.util.function.Consumer<Request> handler) {
        try {
            ServerSocket ss = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
            String token = UUID.randomUUID().toString();
            File pf = portFile();
            try (FileOutputStream fo = new FileOutputStream(pf)) { fo.write((ss.getLocalPort() + " " + token).getBytes(StandardCharsets.UTF_8)); }
            pf.deleteOnExit();
            Thread t = new Thread(() -> {
                while (true) {
                    try (Socket s = ss.accept()) {
                        s.setSoTimeout(3000);
                        String in = new String(Library.readAll(s.getInputStream()), StandardCharsets.UTF_8);
                        int nl = in.indexOf('\n');
                        if (nl < 0 || !in.substring(0, nl).equals(token)) continue;   // only our own launches
                        Request r = Request.decode(in.substring(nl + 1));
                        s.getOutputStream().write('k');
                        SwingUtilities.invokeLater(() -> handler.accept(r));
                    } catch (Exception ignored) { }
                }
            }, "insula-instance");
            t.setDaemon(true);
            t.start();
        } catch (Exception ignored) { }
    }

    // ---------------- link registration ----------------
    /**
     * Windows: registers insula:// links for this user (HKEY_CURRENT_USER, no administrator rights) so a hospital
     * system or a web page can open studies with a link. Runs once per installed location; the installer's own
     * uninstall leaves only these few keys, which point nowhere once Insula is removed.
     */
    static void registerLinks() {
        String exe = System.getProperty("jpackage.app-path");
        if (!DeskPlatform.isWindows() || exe == null || !new File(exe).isFile()) return;
        if (exe.equals(DeskActions.prefs().getString("links_registered", ""))) return;
        DeskActions.bg(() -> {
            try {
                // A .reg file avoids Windows command-line quoting of the quoted program path.
                String e = exe.replace("\\", "\\\\").replace("\"", "\\\"");
                String reg = "Windows Registry Editor Version 5.00\r\n\r\n"
                        + "[HKEY_CURRENT_USER\\Software\\Classes\\insula]\r\n@=\"URL:Insula DICOM Viewer\"\r\n\"URL Protocol\"=\"\"\r\n\r\n"
                        + "[HKEY_CURRENT_USER\\Software\\Classes\\insula\\DefaultIcon]\r\n@=\"\\\"" + e + "\\\",0\"\r\n\r\n"
                        + "[HKEY_CURRENT_USER\\Software\\Classes\\insula\\shell\\open\\command]\r\n@=\"\\\"" + e + "\\\" \\\"%1\\\"\"\r\n";
                File f = File.createTempFile("insula-links", ".reg");
                try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_16LE)) { w.write('\uFEFF'); w.write(reg); }
                Process p = new ProcessBuilder("reg", "import", f.getAbsolutePath()).redirectErrorStream(true).start();
                Library.readAll(p.getInputStream());
                int rc = p.waitFor();
                f.delete();
                if (rc != 0) return;
                DeskActions.prefs().edit().putString("links_registered", exe).apply();
            } catch (Exception ignored) { }
        });
    }

    // ---------------- acting on a request ----------------
    static final List<Request> pending = new ArrayList<>();

    /** The library has loaded: act on requests that arrived while it was loading. */
    static void ready(DeskLibrary lib) {
        List<Request> l = new ArrayList<>(pending);
        pending.clear();
        for (Request r : l) handle(lib, r);
    }

    static void handle(DeskLibrary lib, Request r) {
        if (r.isEmpty()) { if (lib != null) { lib.setExtendedState(lib.getExtendedState() & ~java.awt.Frame.ICONIFIED); lib.toFront(); lib.requestFocus(); } return; }
        if (lib == null || !Library.scanned) { pending.add(r); return; }
        lib.toFront();
        if (!r.files.isEmpty()) { DeskActions.openFromSystem(lib, r.files); return; }
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        Library.Study hit = null;
        List<Library.Study> patient = new ArrayList<>();
        for (Library.Study s : all) {
            if (r.study != null && s.uid.equals(r.study)) hit = s;
            if (r.accession != null && r.accession.equalsIgnoreCase(s.accession.trim()) && (r.patient == null || r.patient.equalsIgnoreCase(s.patientId.trim()))) hit = s;
            if (r.patient != null && r.patient.equalsIgnoreCase(s.patientId.trim())) patient.add(s);
        }
        if (hit != null) { lib.openStudy(hit); return; }
        if (r.patient != null && !patient.isEmpty()) {
            lib.search.setText(r.patient);
            if (patient.size() == 1 && r.accession == null && r.study == null) lib.openStudy(patient.get(0));
            return;
        }
        String what = r.study != null ? "study " + r.study : r.accession != null ? "accession " + r.accession : "patient " + r.patient;
        DeskUi.info(lib, "Not in the library", "No study matches " + what + ". Import it, or download it from PACS (PACS button), then open the link again.");
    }
}
