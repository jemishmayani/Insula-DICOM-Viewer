/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Sends images to a PACS with DICOMweb STOW-RS (POST {root}/studies, multipart/related; type="application/dicom"), the
 * same profiles used for search and download. Files go unchanged, in batches of about 16 MB, so a failure costs one
 * batch and the server's answer says which instances it stored or refused.
 */
final class Stow {
    static long BATCH_BYTES = 16L << 20;
    static int BATCH_FILES = 200;

    static final class Result {
        int sent, failed, skipped;
        String message;
        /** Files the server refused or that couldn't be sent, for Retry. */
        final List<File> failedFiles = new ArrayList<>();
    }

    /** Pause and stop, checked between batches and files. */
    static class Control {
        volatile boolean cancel, paused;
        void waitIfPaused() throws InterruptedException { while (paused && !cancel) Thread.sleep(200); }
    }

    private Stow() { }

    static Result send(Store.Profile p, List<File> files, Control ctl, Library.Progress prog) {
        if (DimseLink.is(p)) return DimseLink.send(p, files, ctl, prog);
        Result r = new Result();
        List<File> batch = new ArrayList<>();
        long size = 0;
        int done = 0;
        for (int i = 0; i <= files.size(); i++) {
            File f = i < files.size() ? files.get(i) : null;
            if (f != null && (!f.isFile() || f.length() == 0)) { r.skipped++; continue; }
            boolean flush = f == null || (!batch.isEmpty() && (size + f.length() > BATCH_BYTES || batch.size() >= BATCH_FILES));
            if (flush && !batch.isEmpty()) {
                try { ctl.waitIfPaused(); } catch (InterruptedException e) { ctl.cancel = true; }
                if (ctl.cancel) { r.failed += remaining(files, i, batch, r); r.message = "Stopped."; return r; }
                try {
                    int[] ok = post(p, batch);
                    r.sent += ok[0];
                    r.failed += ok[1];
                    if (ok[1] > 0) {
                        // Retry resends the whole batch: images the server already stored are simply stored again.
                        r.failedFiles.addAll(batch);
                        r.message = "The server refused " + r.failed + " image" + (r.failed == 1 ? "" : "s") + " (it may already have them in another version, or not accept their type).";
                    }
                } catch (Exception e) {
                    r.failed += batch.size();
                    r.failedFiles.addAll(batch);
                    r.message = e.getMessage();
                    if (e instanceof DicomWeb.HttpErr) {
                        int code = ((DicomWeb.HttpErr) e).code;
                        // sign-in, a wrong address, or a server without STOW-RS: the rest would fail the same way
                        if (code == 401 || code == 403 || code == 404 || code == 405 || code == 501) {
                            r.failed += remaining(files, i, new ArrayList<File>(), r);
                            if (code == 405 || code == 501) r.message = "This server doesn't accept images over DICOMweb (STOW-RS). Ask its IT team, or export a study set and import it there.";
                            return r;
                        }
                    }
                }
                done += batch.size();
                if (prog != null) prog.update(done, files.size(), "Sending");
                batch.clear();
                size = 0;
            }
            if (f != null) { batch.add(f); size += f.length(); }
        }
        return r;
    }

    static int remaining(List<File> files, int from, List<File> batch, Result r) {
        int n = batch.size();
        r.failedFiles.addAll(batch);
        for (int j = from; j < files.size(); j++) { r.failedFiles.add(files.get(j)); n++; }
        return n;
    }

    /** One multipart POST. Returns {stored, refused}. */
    static int[] post(Store.Profile p, List<File> batch) throws Exception {
        String boundary = "insula-" + UUID.randomUUID();
        byte[] partHead = ("--" + boundary + "\r\nContent-Type: application/dicom\r\n\r\n").getBytes("US-ASCII");
        byte[] crlf = "\r\n".getBytes("US-ASCII"), end = ("--" + boundary + "--\r\n").getBytes("US-ASCII");
        long total = end.length;
        for (File f : batch) total += partHead.length + f.length() + crlf.length;
        HttpURLConnection c;
        try { c = (HttpURLConnection) new URL(p.base() + "/studies").openConnection(); }
        catch (java.net.MalformedURLException e) { throw new Exception("The address isn't a valid URL."); }
        c.setConnectTimeout(20000);
        c.setReadTimeout(180000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setFixedLengthStreamingMode(total);
        c.setRequestProperty("Content-Type", "multipart/related; type=\"application/dicom\"; boundary=" + boundary);
        c.setRequestProperty("Accept", "application/dicom+json");
        DicomWeb.sign(c, p);
        try {
            OutputStream out = c.getOutputStream();
            byte[] buf = new byte[1 << 16];
            for (File f : batch) {
                out.write(partHead);
                InputStream in = new FileInputStream(f);
                try { int n; while ((n = in.read(buf)) > 0) out.write(buf, 0, n); } finally { in.close(); }
                out.write(crlf);
            }
            out.write(end);
            out.close();
        } catch (javax.net.ssl.SSLException e) { throw new Exception(DicomWeb.sslMessage(e, new URL(p.base()).getHost(), p)); }
        catch (java.net.UnknownHostException e) { throw new Exception("Can't find the server " + new URL(p.base()).getHost() + ". Check the address and your connection; hospital PACS servers are often reachable only on the hospital network or VPN."); }
        catch (java.net.ConnectException e) { throw new Exception("Connection refused. Check the address and port."); }
        catch (java.net.SocketTimeoutException e) { throw new Exception("The server didn't answer in time."); }
        catch (java.io.IOException e) { String m = DicomWeb.secureFailure(e, p.base(), p); if (m == null) throw e; throw new Exception(m); }
        int code;
        try { code = c.getResponseCode(); }
        catch (java.net.SocketTimeoutException e) { throw new Exception("The server didn't answer in time."); }
        catch (java.io.IOException e) { String m = DicomWeb.secureFailure(e, p.base(), p); if (m == null) throw e; throw new Exception(m); }
        byte[] body;
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        body = in == null ? new byte[0] : Library.readCapped(in, 16L << 20);
        if (in != null) in.close();
        int[] counts = parse(body, batch.size(), code);
        if (code >= 400 && code != 409) { if (code == 401) OAuth.invalidate(p); throw new DicomWeb.HttpErr(code, code == 400 ? "HTTP 400: the server rejected the images." : DicomWeb.explain(code, p)); }
        return counts;
    }

    /** Counts ReferencedSOPSequence (stored) and FailedSOPSequence (refused) in the response; falls back to the status. */
    static int[] parse(byte[] body, int n, int code) {
        int ok = -1, bad = -1;
        try {
            String s = new String(body, "UTF-8").trim();
            if (s.startsWith("[")) s = s.substring(1, s.lastIndexOf(']')).trim();
            if (s.startsWith("{")) {
                org.json.JSONObject o = new org.json.JSONObject(s);
                ok = seqLen(o, "00081199");
                bad = seqLen(o, "00081198");
            }
        } catch (Exception ignored) { }
        if (ok <= 0 && bad <= 0) return code == 200 ? new int[]{n, 0} : code == 202 ? new int[]{n, 0} : new int[]{0, n};
        return new int[]{Math.max(0, ok), Math.max(0, bad)};
    }

    static int seqLen(org.json.JSONObject o, String tag) {
        org.json.JSONObject e = o.optJSONObject(tag);
        if (e == null) return 0;
        org.json.JSONArray v = e.optJSONArray("Value");
        return v == null ? 0 : v.length();
    }
}
