/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Lets a PACS profile use classic DICOM networking instead of DICOMweb. Its address is written as
 *   dicom://PACS_AE@host:port                (C-GET retrieve, our AE title INSULA)
 *   dicom://PACS_AE@host:port?calling=MYAE&retrieve=move&rxport=11112
 *   dicoms://PACS_AE@host:port               (the same over TLS; port 2762 if none is given)
 * so search, download, send, and connection tests use the same screens for both kinds of PACS.
 */
final class DimseLink {
    private DimseLink() { }

    static boolean is(Store.Profile p) { return p != null && isAddress(p.url); }

    /** A classic DICOM address: dicom://… (plain) or dicoms://… (TLS). */
    static boolean isAddress(String url) {
        String u = url == null ? "" : url.trim().toLowerCase(java.util.Locale.ROOT);
        return u.startsWith("dicom://") || u.startsWith("dicoms://");
    }

    static boolean isTls(Store.Profile p) { return p != null && p.url != null && p.url.trim().toLowerCase(java.util.Locale.ROOT).startsWith("dicoms://"); }

    static final class Cfg { Dimse.Node node; boolean move, tls; int rxPort = 11112; String calling = "INSULA"; }

    static Cfg cfg(Store.Profile p) throws Dimse.DimseException {
        boolean tls = isTls(p);
        String u = p.url.trim().substring(tls ? 9 : 8);
        String query = "";
        int q = u.indexOf('?');
        if (q >= 0) { query = u.substring(q + 1); u = u.substring(0, q); }
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        int at = u.indexOf('@');
        if (at <= 0) throw new Dimse.DimseException("Write the address as dicom://PACS_AE@host:port (or dicoms:// for TLS), for example dicom://ORTHANC@192.168.1.10:4242.");
        String ae = u.substring(0, at), hp = u.substring(at + 1);
        int colon = hp.lastIndexOf(':');
        if (hp.startsWith("[") && hp.indexOf(']') > colon) colon = -1;   // [IPv6] without a port
        int port = tls ? Tls.DICOM_TLS_PORT : 104;
        String host = hp;
        if (colon > 0) { host = hp.substring(0, colon); try { port = Integer.parseInt(hp.substring(colon + 1)); } catch (NumberFormatException e) { throw new Dimse.DimseException("The port in " + p.url + " isn't a number."); } }
        Cfg c = new Cfg();
        for (String kv : query.split("&")) {
            int e = kv.indexOf('=');
            if (e < 0) continue;
            String k = kv.substring(0, e).toLowerCase(java.util.Locale.ROOT), v = kv.substring(e + 1).trim();
            if (k.equals("calling") || k.equals("aet")) c.calling = v;
            else if (k.equals("retrieve")) c.move = v.equalsIgnoreCase("move");
            else if (k.equals("rxport")) { try { c.rxPort = Integer.parseInt(v); } catch (NumberFormatException ignored) { } }
        }
        if (ae.length() > 16 || c.calling.length() > 16) throw new Dimse.DimseException("AE titles are at most 16 characters.");
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        c.node = new Dimse.Node(host, port, ae, c.calling);
        c.tls = tls;
        if (tls) {
            try { c.node.tls = Tls.socketFactory(p); }
            catch (Exception e) { throw new Dimse.DimseException("The profile's certificates can't be used: " + e.getMessage()); }
        }
        return c;
    }

    /** Connection test text, like DicomWeb.probe: {base, message}. */
    static String[] probe(Store.Profile p) {
        try {
            Cfg c = cfg(p);
            long ms = Dimse.echo(c.node);
            String extra = "";
            try { Dimse.findStudies(c.node, null, 1, null); extra = " Study search works."; }
            catch (Exception e) { extra = " Study search failed: " + e.getMessage(); }
            return new String[]{p.url.trim(), "Connected" + (c.tls ? " securely over TLS" : "") + " (C-ECHO in " + ms + " ms)." + extra + (c.move ? " Retrieve by C-MOVE to " + c.calling + " on port " + c.rxPort + ": add this computer on the PACS with that AE title and port." : " Retrieve by C-GET.")};
        } catch (Exception e) { return new String[]{null, e.getMessage()}; }
    }

    /** One study found, in the same fields the DICOMweb search shows. */
    static final class Hit { String uid, name, id, date, mods, desc, count; }

    static List<Hit> search(Store.Profile p, String name, String id, String date, String mods, int limit) throws Exception {
        Cfg c = cfg(p);
        Map<Integer, String> q = new TreeMap<>();
        if (name != null && !name.isEmpty()) q.put(0x00100010, name.contains("*") ? name : name + "*");
        if (id != null && !id.isEmpty()) q.put(0x00100020, id);
        if (date != null && !date.isEmpty()) q.put(0x00080020, date);
        if (mods != null && !mods.isEmpty()) q.put(0x00080061, mods);
        List<Hit> out = new ArrayList<>();
        for (Map<Integer, String> r : Dimse.findStudies(c.node, q, limit, null)) {
            Hit h = new Hit();
            h.uid = v(r, 0x0020000D); h.name = v(r, 0x00100010).replace('^', ' ').trim(); h.id = v(r, 0x00100020); h.date = v(r, 0x00080020);
            h.mods = v(r, 0x00080061); h.desc = v(r, 0x00081030); h.count = v(r, 0x00201208);
            out.add(h);
        }
        return out;
    }

    static String v(Map<Integer, String> m, int t) { String s = m.get(t); return s == null ? "" : s; }

    /**
     * Retrieves a study into the library: C-GET, or C-MOVE to this app's receiver (started for the transfer if it
     * isn't running). Returns null on success or an error message; stats[0..2] = added, duplicates, failed.
     */
    static String download(Store.Profile p, String studyUid, final int[] stats, final Downloader dl, final Downloader.Listener l) {
        try {
            Cfg c = cfg(p);
            final File tmp = new File(Library.exportDir.getParentFile(), "dimse-rx");
            tmp.mkdirs();
            final Dimse.Control ctl = new Dimse.Control();
            Thread watch = new Thread() { public void run() { while (!isInterrupted()) { ctl.cancel = dl.cancel; try { Thread.sleep(200); } catch (InterruptedException e) { return; } } } };
            watch.setDaemon(true);
            watch.start();
            final long[] bytes = {0};
            final int[] got = {0};
            Dimse.Sink sink = new Dimse.Sink() {
                public boolean store(File f) throws Exception {
                    try {
                        dl.waitIfPaused();
                        byte[] d = Library.readFile(f);
                        bytes[0] += d.length;
                        int[] local = new int[3];
                        Library.importBytes(d, local);
                        synchronized (stats) { stats[0] += local[0]; stats[1] += local[1]; stats[2] += local[2]; }
                        got[0]++;
                        return true;
                    } finally { f.delete(); }   // the received copy holds patient data, kept or not
                }
            };
            Dimse.Progress prog = new Dimse.Progress() { public void update(int done, int total, String msg) { dl.total = total; l.progress(got[0], total, bytes[0]); } };
            Dimse.Retrieve r;
            try {
                if (c.move) {
                    // Over TLS the PACS connects back securely, so the always-on (plain) receiver can't take the images.
                    Dimse.Scp own = c.tls ? null : Receiver.running();
                    Dimse.Scp scp = own;
                    if (scp == null) {
                        scp = new Dimse.Scp(c.calling, c.rxPort, tmp, sink, null);
                        if (c.tls) scp.tls = Tls.serverFactory(p);
                        try { scp.start(); }
                        catch (java.io.IOException e) {
                            if (c.tls && Receiver.running() != null) throw new Dimse.DimseException("The receiver in Settings is using port " + c.rxPort + ". For C-MOVE over TLS, give this profile another rxport, or stop the receiver.");
                            throw e;
                        }
                    }
                    else Receiver.divert(studyUid, sink);
                    try { r = Dimse.move(c.node, studyUid, c.calling, prog, ctl); Thread.sleep(500); }
                    finally { if (own == null) scp.stop(); else Receiver.divert(studyUid, null); }
                } else r = Dimse.get(c.node, studyUid, tmp, sink, prog, ctl);
            } finally { watch.interrupt(); }
            l.progress(got[0], Math.max(got[0], r.completed + r.failed), bytes[0]);
            if (dl.cancel) return "Stopped.";
            if (got[0] == 0) return "The PACS sent no images (" + r.message + ")" + (c.move ? ". Check that this computer is registered on the PACS as " + c.calling + " (port " + c.rxPort + (c.tls ? ", TLS" : "") + ")." : ".");
            return r.failed > 0 ? r.failed + " images failed (" + r.message + ")." : null;
        } catch (Exception e) { return e.getMessage(); }
    }

    static Stow.Result send(Store.Profile p, List<File> files, final Stow.Control ctl, final Library.Progress prog) {
        Stow.Result out = new Stow.Result();
        try {
            Cfg c = cfg(p);
            final Dimse.Control dc = new Dimse.Control();
            Thread watch = new Thread() { public void run() { while (!isInterrupted()) { dc.cancel = ctl.cancel; dc.paused = ctl.paused; try { Thread.sleep(200); } catch (InterruptedException e) { return; } } } };
            watch.setDaemon(true);
            watch.start();
            try {
                Dimse.Sent s = Dimse.store(c.node, files, new Dimse.Progress() { public void update(int d, int t, String m) { if (prog != null) prog.update(d, t, m); } }, dc);
                out.sent = s.sent; out.failed = s.failed; out.failedFiles.addAll(s.failedFiles);
                out.message = ctl.cancel ? "Stopped." : s.message.isEmpty() ? null : s.message;
            } finally { watch.interrupt(); }
        } catch (Exception e) { out.failed = files.size(); out.failedFiles.addAll(files); out.message = e.getMessage(); }
        return out;
    }

    // ---------------- this app's always-on receiver (desktop) ----------------
    /** The receiver started from Settings, shared so C-MOVE downloads can borrow it. */
    static final class Receiver {
        static Dimse.Scp scp;
        /** Downloads waiting for their study through this receiver, by Study Instance UID: two at once don't mix. */
        static final Map<String, Dimse.Sink> diverted = new java.util.concurrent.ConcurrentHashMap<>();
        static Dimse.Scp running() { return scp != null && scp.isRunning() ? scp : null; }
        static void divert(String studyUid, Dimse.Sink s) { if (s == null) diverted.remove(studyUid); else diverted.put(studyUid, s); }

        /** Starts receiving as ae on port; each image goes into the library (or to a download that's waiting for it). */
        static synchronized void start(String ae, int port, final Dimse.ScpListener l) throws java.io.IOException { start(ae, port, null, l); }

        /** allowed: comma- or space-separated AE titles and IP addresses that may send here; empty for anyone. */
        static synchronized void start(String ae, int port, String allowed, final Dimse.ScpListener l) throws java.io.IOException {
            stop();
            File tmp = new File(Library.exportDir.getParentFile(), "dimse-scp");
            tmp.mkdirs();
            scp = new Dimse.Scp(ae, port, tmp, new Dimse.Sink() {
                public boolean store(File f) throws Exception {
                    if (!diverted.isEmpty()) {
                        String su = "";
                        try { su = Dicom.parse(Library.readHead(f, 256 << 10)).str(0x0020000D); } catch (Exception ignored) { }
                        Dimse.Sink d = diverted.get(su);
                        if (d != null) return d.store(f);   // a download's own images; anything else is imported as usual
                    }
                    try {
                        int[] local = new int[3];
                        Library.importBytes(Library.readFile(f), local);
                        return local[1] == 0;   // duplicates are fine; unreadable files are refused
                    } finally { f.delete(); }
                }
            }, l);
            java.util.Set<String> set = new java.util.HashSet<>();
            if (allowed != null) for (String t : allowed.split("[,;\\s]+")) if (!t.trim().isEmpty()) set.add(t.trim().toUpperCase(java.util.Locale.ROOT));
            scp.allowed = set;
            scp.start();
        }

        static synchronized void stop() { if (scp != null) { scp.stop(); scp = null; } }
    }
}
