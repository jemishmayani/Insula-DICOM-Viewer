/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Asks GitHub for the latest published release. Runs only when the user taps "Check for updates". */
final class Updates {
    static final String REPO = "jemishmayani/Insula-DICOM-Viewer";
    static final String REPO_URL = "https://github.com/" + REPO;
    static final String RELEASES_URL = REPO_URL + "/releases";
    static final String API_LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";

    static final class Release {
        String tag, name, notes, pageUrl, apkUrl;
        long apkSize;
        /** Every downloadable file: name, URL, size. */
        final java.util.List<Asset> assets = new java.util.ArrayList<>();
    }

    static final class Asset {
        String name, url;
        long size;
    }

    /** Parses GitHub's "latest release" JSON. */
    static Release parse(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        Release r = new Release();
        r.tag = o.optString("tag_name", "");
        r.name = o.optString("name", r.tag);
        r.notes = o.optString("body", "");
        r.pageUrl = o.optString("html_url", RELEASES_URL);
        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                Asset as = new Asset();
                as.name = a.optString("name"); as.url = a.optString("browser_download_url"); as.size = a.optLong("size");
                r.assets.add(as);
            }
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (a.optString("name").toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                    r.apkUrl = a.optString("browser_download_url");
                    r.apkSize = a.optLong("size");
                    break;
                }
            }
        }
        return r;
    }

    static Release fetchLatest() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(API_LATEST).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "Insula-DICOM-Viewer");
        int code;
        try { code = c.getResponseCode(); }
        catch (java.net.UnknownHostException e) { throw new Exception("No internet connection, or GitHub can't be reached."); }
        catch (java.net.SocketTimeoutException e) { throw new Exception("GitHub didn't answer in time. Try again later."); }
        if (code == 404) throw new Exception("No release has been published yet.");
        if (code == 403 || code == 429) throw new Exception("GitHub is limiting requests from this network. Try again in an hour.");
        if (code >= 400) throw new Exception("GitHub answered HTTP " + code + ".");
        InputStream in = c.getInputStream();
        byte[] d = Library.readAll(in);
        in.close();
        return parse(new String(d, "UTF-8"));
    }

    /**
     * The installer for this computer: kind is "msi" (Windows), "dmg" (macOS), "deb", "appimage", "tar" (Linux), or
     * "jar" (portable). arch "x64" or "arm64". Returns null if the release has no matching file.
     */
    static Asset pick(Release r, String kind, String arch) {
        String want;
        switch (kind) {
            case "msi": want = "-windows-" + arch + ".msi"; break;
            case "zip": want = "-windows-" + arch + "-portable.zip"; break;
            case "dmg": want = "-macos-" + arch + ".dmg"; break;
            case "deb": want = "-linux-" + arch + ".deb"; break;
            case "appimage": want = "-linux-" + arch + ".AppImage"; break;
            case "tar": want = "-linux-" + arch + "-portable.tar.gz"; break;
            case "apk": want = ".apk"; break;
            default: want = ".jar"; break;
        }
        for (Asset a : r.assets) if (a.name.endsWith(want)) return a;
        return null;
    }

    static Asset named(Release r, String name) { for (Asset a : r.assets) if (a.name.equals(name)) return a; return null; }

    interface Progress { void update(long done, long total); }

    /** Lets the user stop a download. */
    static final class Cancel { volatile boolean stop; }

    /**
     * Downloads an asset to the file, then checks its SHA-256 against the release's checksum list when there is one
     * (SHA256SUMS-desktop.txt for computer installers). Throws with a readable message on failure.
     */
    static void download(Release r, Asset a, java.io.File to, Progress p, Cancel cancel) throws Exception {
        java.io.File part = new java.io.File(to.getPath() + ".part");
        java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
        HttpURLConnection c = open(a.url);
        long total = a.size > 0 ? a.size : (long) c.getContentLength(), done = 0;
        try (InputStream in = c.getInputStream(); java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
            byte[] buf = new byte[1 << 16];
            int n;
            long last = 0;
            while ((n = in.read(buf)) > 0) {
                if (cancel != null && cancel.stop) throw new Exception("Download stopped.");
                out.write(buf, 0, n);
                sha.update(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (p != null && now - last > 200) { p.update(done, total); last = now; }
            }
        } catch (Exception e) { part.delete(); throw e; }
        if (total > 0 && done != total) { part.delete(); throw new Exception("The download was incomplete (" + done + " of " + total + " bytes). Try again."); }
        String expected = expectedSha(r, a.name);
        if (expected != null) {
            StringBuilder hex = new StringBuilder();
            for (byte x : sha.digest()) hex.append(String.format("%02x", x & 255));
            if (!expected.equalsIgnoreCase(hex.toString())) { part.delete(); throw new Exception("The downloaded file doesn't match the release's checksum, so it wasn't kept. Try again, or download it from the release page."); }
        }
        to.delete();
        if (!part.renameTo(to)) throw new Exception("Couldn't save the download to " + to.getParent() + ".");
        if (p != null) p.update(done, total);
    }

    /** The SHA-256 of a file from the release's SHA256SUMS list, or null when the release has none for it. */
    static String expectedSha(Release r, String name) {
        for (Asset s : r.assets) {
            if (!s.name.startsWith("SHA256SUMS")) continue;
            try {
                HttpURLConnection c = open(s.url);
                String txt;
                try (InputStream in = c.getInputStream()) { txt = new String(Library.readAll(in), "UTF-8"); }
                for (String line : txt.split("\\R")) {
                    String[] f = line.trim().split("\\s+\\*?");
                    if (f.length >= 2 && f[f.length - 1].replace("*", "").endsWith(name)) return f[0];
                }
            } catch (Exception ignored) { }
        }
        return null;
    }

    static HttpURLConnection open(String url) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "Insula-DICOM-Viewer");
            int code;
            try { code = c.getResponseCode(); }
            catch (java.net.UnknownHostException e) { throw new Exception("No internet connection, or GitHub can't be reached."); }
            if (code >= 300 && code < 400) { url = new URL(new URL(url), c.getHeaderField("Location")).toString(); continue; }   // GitHub sends assets from another host
            if (code >= 400) throw new Exception("The download failed (HTTP " + code + ").");
            return c;
        }
        throw new Exception("Too many redirects.");
    }

    /** Compares versions like "v1.6.0" and "1.5.1". Returns a positive number if a is newer than b. */
    static int compare(String a, String b) {
        int[] x = nums(a), y = nums(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? x[i] : 0, q = i < y.length ? y[i] : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    static int[] nums(String v) {
        String s = v == null ? "" : v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash >= 0) s = s.substring(0, dash);
        String[] p = s.split("\\.");
        int[] r = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            try { r[i] = Integer.parseInt(p[i].replaceAll("[^0-9]", "")); } catch (Exception e) { r[i] = 0; }
        }
        return r;
    }
}
