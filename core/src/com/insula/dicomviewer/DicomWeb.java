/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** DICOMweb client (QIDO-RS search, JSON fallbacks, path discovery), shared by Android and desktop. */
public final class DicomWeb {
    public static final class HttpErr extends Exception {
        final int code;
        HttpErr(int code, String msg) { super(msg); this.code = code; }
    }

    static String explain(int code) {
        switch (code) {
            case 400: return "HTTP 400: the server rejected the search. It may not support some search options.";
            case 401: case 403: return "HTTP " + code + ": sign-in refused. Check the username and password or token.";
            case 404: return "HTTP 404: nothing at this address. Check the DICOMweb path (for example /dicom-web).";
            case 405: return "HTTP 405: this address doesn't accept DICOMweb requests. It's probably not the DICOMweb root.";
            case 406: case 415: return "HTTP " + code + ": the server refused the DICOMweb data format. The address is probably the PACS website, not its DICOMweb root. Use Test connection in the profile to look for the right path, or ask IT for the DICOMweb (QIDO-RS) URL.";
            case 407: return "HTTP 407: a network proxy needs sign-in. Try another network.";
            case 429: return "HTTP 429: too many requests. Wait a minute and try again.";
            default: return code >= 500 ? "HTTP " + code + ": the server had an internal error. Try again later or contact its IT team." : "HTTP " + code;
        }
    }

    /** Shortest read timeout; tests lower it to check the timeout message quickly. */
    static int READ_MIN = Integer.getInteger("insula.readTimeoutMin", 60000);

    static byte[] http(Store.Profile p, String url, String accept, String[] ctOut) throws Exception { return http(p, url, accept, ctOut, 15000); }

    static byte[] http(Store.Profile p, String url, String accept, String[] ctOut, int timeout) throws Exception {
        HttpURLConnection c;
        try { c = (HttpURLConnection) new URL(url).openConnection(); }
        catch (java.net.MalformedURLException e) { throw new Exception("The address isn't a valid URL."); }
        c.setConnectTimeout(timeout);
        c.setReadTimeout(Math.max(timeout, READ_MIN));
        c.setRequestProperty("Accept", accept);
        if ("basic".equals(p.auth) && !p.user.isEmpty()) {
            String tok = B64.encode((p.user + ":" + p.secret).getBytes("UTF-8"));
            c.setRequestProperty("Authorization", "Basic " + tok);
        } else if ("bearer".equals(p.auth) && !p.secret.isEmpty()) {
            c.setRequestProperty("Authorization", "Bearer " + p.secret.trim());
        }
        int code;
        try { code = c.getResponseCode(); }
        catch (java.net.UnknownHostException e) { throw new Exception("Can't find the server " + new URL(url).getHost() + ". Check the address and your internet connection. Hospital PACS servers are often reachable only on the hospital network or VPN."); }
        catch (java.net.SocketTimeoutException e) { throw new Exception("The server didn't answer in time. It may be reachable only on the hospital network or VPN."); }
        catch (javax.net.ssl.SSLException e) { throw new Exception("Secure connection failed (" + e.getMessage() + "). The server's certificate may be self-signed or expired."); }
        catch (java.net.ConnectException e) { throw new Exception("Connection refused. Check the address and port."); }
        if (code == 204) return new byte[0];
        if (code >= 400) {
            try { InputStream es = c.getErrorStream(); if (es != null) { Library.readAll(es); es.close(); } } catch (Exception ignored) { }
            throw new HttpErr(code, explain(code));
        }
        if (ctOut != null) ctOut[0] = c.getContentType();
        InputStream in = c.getInputStream();
        byte[] d = Library.readAll(in);
        in.close();   // closing (not disconnecting) keeps the connection alive for the next request
        return d;
    }

    static final String[] JSON_TYPES = {"application/dicom+json", "application/json", "application/dicom+json, application/json;q=0.9, */*;q=0.1"};

    /** GETs a DICOMweb JSON resource, trying other Accept types if the server refuses the standard one. */
    static byte[] json(Store.Profile p, String url) throws Exception { return json(p, url, 15000); }

    static byte[] json(Store.Profile p, String url, int timeout) throws Exception {
        HttpErr last = null;
        for (String a : JSON_TYPES) {
            String[] ct = new String[1];
            byte[] d;
            try { d = http(p, url, a, ct, timeout); }
            catch (HttpErr e) { if (e.code == 406 || e.code == 415) { last = e; continue; } throw e; }
            String t = ct[0] == null ? "" : ct[0].toLowerCase(Locale.ROOT);
            String head = new String(d, 0, Math.min(d.length, 64), "UTF-8").trim().toLowerCase(Locale.ROOT);
            if (t.contains("text/html") || head.startsWith("<!doctype") || head.startsWith("<html"))
                throw new Exception("The address returned a web page instead of DICOMweb data. It's probably the PACS website or its login page, not the DICOMweb root.");
            if (d.length > 0 && !(head.startsWith("[") || head.startsWith("{")))
                throw new Exception("The server's answer isn't DICOMweb JSON. Check that the address is the DICOMweb (QIDO-RS) root.");
            return d;
        }
        throw last;
    }

    static final String[] PATHS = {"/dicom-web", "/dicomweb", "/dicomWeb", "/wado-rs", "/rs", "/dcm4chee-arc/aets/DCM4CHEE/rs", "/orthanc/dicom-web", "/pacs/dicom-web", "/api/dicom-web", "/DICOMweb"};

    /** Tries the address, then common DICOMweb paths. Returns {workingBase or null, message}. */
    static String[] probe(Store.Profile t) {
        if (DimseLink.is(t)) return DimseLink.probe(t);
        String base = t.base();
        String first;
        try {
            json(t, base + "/studies?limit=1", 10000);
            return new String[]{base, "Connected. The server answered a study search."};
        } catch (HttpErr e) {
            if (e.code == 401 || e.code == 403) return new String[]{null, e.getMessage() + " The address itself looks right."};
            first = e.getMessage();
        } catch (Exception e) {
            first = e.getMessage();
            if (first != null && (first.startsWith("Can't find") || first.startsWith("Connection refused") || first.startsWith("The server didn't") || first.startsWith("Secure connection") || first.startsWith("The address isn't")))
                return new String[]{null, first};
        }
        java.util.LinkedHashSet<String> cands = new java.util.LinkedHashSet<>();
        String root = base;
        try { URL u = new URL(base); root = u.getProtocol() + "://" + u.getAuthority(); } catch (Exception ignored) { }
        for (String s : PATHS) { cands.add(base + s); cands.add(root + s); }
        cands.remove(base);
        for (String cnd : cands) {
            try {
                json(t, cnd + "/studies?limit=1", 6000);
                return new String[]{cnd, "Found DICOMweb at " + cnd + ". The address has been updated; tap Save."};
            } catch (HttpErr e) {
                if (e.code == 401 || e.code == 403) return new String[]{cnd, "Found DICOMweb at " + cnd + ", but sign-in was refused. The address has been updated; check the sign-in details, then tap Save."};
            } catch (Exception ignored) { }
        }
        return new String[]{null, first + "\n\nAlso tried " + cands.size() + " common DICOMweb paths without success. Ask the hospital's IT team for the DICOMweb (QIDO-RS/WADO-RS) URL, and whether it's reachable from outside the hospital network."};
    }

    static String enc(String s) { try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; } }

    static String jv(JSONObject o, String tag) {
        JSONObject a = o.optJSONObject(tag);
        if (a == null) return "";
        JSONArray v = a.optJSONArray("Value");
        if (v == null || v.length() == 0) return "";
        Object x = v.opt(0);
        if (x instanceof JSONObject) return Library.pn(((JSONObject) x).optString("Alphabetic", ""));
        if (v.length() > 1 && "CS".equals(a.optString("vr"))) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < v.length(); i++) { if (i > 0) sb.append('/'); sb.append(v.optString(i)); }
            return sb.toString();
        }
        return String.valueOf(x);
    }

    public static List<byte[]> multipart(byte[] body, String ct) {
        List<byte[]> parts = new ArrayList<>();
        if (ct == null || !ct.toLowerCase(Locale.ROOT).contains("multipart")) { parts.add(body); return parts; }
        String boundary = null;
        for (String p : ct.split(";")) {
            p = p.trim();
            if (p.toLowerCase(Locale.ROOT).startsWith("boundary=")) { boundary = p.substring(9).trim(); if (boundary.startsWith("\"")) boundary = boundary.substring(1, boundary.length() - 1); }
        }
        if (boundary == null) { parts.add(body); return parts; }
        byte[] delim = ("--" + boundary).getBytes(), next = ("\r\n--" + boundary).getBytes(), hdrEnd = "\r\n\r\n".getBytes();
        int idx = indexOf(body, delim, 0);
        while (idx >= 0) {
            int s = idx + delim.length;
            if (s + 1 < body.length && body[s] == '-' && body[s + 1] == '-') break;
            int he = indexOf(body, hdrEnd, s);
            if (he < 0) break;
            int ds = he + 4;
            int ne = indexOf(body, next, ds);
            if (ne < 0) ne = body.length;
            byte[] part = new byte[ne - ds];
            System.arraycopy(body, ds, part, 0, part.length);
            parts.add(part);
            idx = ne + 2;
            if (ne >= body.length) break;
        }
        return parts;
    }

    static int indexOf(byte[] a, byte[] p, int from) {
        outer:
        for (int i = Math.max(0, from); i <= a.length - p.length; i++) {
            if (a[i] != p[0]) continue;
            for (int j = 1; j < p.length; j++) if (a[i + j] != p[j]) continue outer;
            return i;
        }
        return -1;
    }
}
