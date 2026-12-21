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
     * Public keys (hex of the X.509 encoding, ECDSA P-256) allowed to sign SHA256SUMS.txt. While this list is empty,
     * the updater accepts the release's unsigned SHA256SUMS lists. Once a key is here, every update must come with a
     * SHA256SUMS.txt signed by one of these keys (SHA256SUMS.txt.sig), or it isn't installed. See docs/UPDATE_SIGNING.md.
     * One key per line, in quotes: .github/sign-checksums.sh reads them from between these markers.
     */
    // update-keys-begin
    static final String[] UPDATE_KEYS = {
        "3059301306072a8648ce3d020106082a8648ce3d030107034200046208b429a731db0b8c2fe6b9a55180a07f0e6ebcea4c1315d14b76832fea76d7bf4f7a1405d0211480542a7802b834b0ca7088b667200cb097745370c2f78035",
    };
    // update-keys-end

    /** The checksum list that the release workflow signs, and its signature. */
    static final String SIGNED_SUMS = "SHA256SUMS.txt";
    static final String SIGNED_SUMS_SIG = SIGNED_SUMS + ".sig";

    /** Hosts a download may come from: GitHub, and the servers GitHub redirects release downloads to. */
    static final String[] DOWNLOAD_HOSTS = { "github.com", "objects.githubusercontent.com",
            "release-assets.githubusercontent.com", "github-releases.githubusercontent.com" };

    static final String NO_CHECKSUM = "This release doesn't list a checksum for %s, so Insula can't check the download and won't install it. You can download it yourself from the release page.";
    static final String BAD_CHECKSUM = "The downloaded file doesn't match the release's checksum, so it wasn't kept or installed. Try again, or download it from the release page.";
    static final String NO_SUMS_READ = "Insula couldn't read the release's checksum list, so it won't install this update. Check your connection and try again, or download it from the release page.";
    static final String CONFLICT = "The release's checksum lists disagree about %s, so Insula won't install it. Download it from the release page.";
    static final String NOT_SIGNED = "This release's checksum list isn't signed with Insula's release key, so Insula won't install it. If the release is only minutes old, its files may still be uploading: try again later, or download it from the release page.";
    static final String NOT_VERSIONED = "This release's signed checksum list doesn't say which version it is for, so Insula can't tell it from an older release and won't install it. Download it from the release page.";
    static final String WRONG_VERSION = "This release's signed checksum list is for version %s, not %s, so Insula won't install it (it may be an older release put up again). Download it from the release page, and please report this.";
    static final String BAD_SIGNATURE = "The signature on this release's checksum list didn't check out, so Insula won't install it. Download it from the release page, and please report this.";
    static final String NOT_OURS = "The update's download link doesn't point to Insula's releases on GitHub, so it wasn't downloaded.";

    /** Where downloads come from. Tests replace it; the app uses {@link #NET}. */
    interface Source { InputStream open(String url) throws Exception; }

    static final Source NET = new Source() {
        public InputStream open(String url) throws Exception { return Updates.open(url).getInputStream(); }
    };

    /**
     * Downloads an asset to the file and checks its SHA-256 against the release's checksum list (signed, once a key
     * is in {@link #UPDATE_KEYS}). Nothing is kept unless the check passes; a release without a checksum for the file
     * isn't downloaded at all. Throws with a readable message on failure.
     */
    static void download(Release r, Asset a, java.io.File to, Progress p, Cancel cancel) throws Exception {
        download(r, a, to, p, cancel, NET, UPDATE_KEYS);
    }

    static void download(Release r, Asset a, java.io.File to, Progress p, Cancel cancel, Source src, String[] keys) throws Exception {
        if (a == null || !isReleaseAsset(a.url)) throw new Exception(NOT_OURS);
        String expected = expectedSha(r, a.name, src, keys);   // before downloading, so an unverifiable file isn't fetched
        java.io.File part = new java.io.File(to.getPath() + ".part");
        java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-256");
        long total = a.size, done = 0;
        try (InputStream in = src.open(a.url); java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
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
        if (!expected.equalsIgnoreCase(hex(sha.digest()))) { part.delete(); throw new Exception(BAD_CHECKSUM); }
        to.delete();
        if (!part.renameTo(to)) { part.delete(); throw new Exception("Couldn't save the download to " + to.getParent() + "."); }
        if (p != null) p.update(done, total);
    }

    /**
     * The SHA-256 the release lists for a file. With signing keys, only the signed SHA256SUMS.txt counts; without
     * them, every SHA256SUMS*.txt list on the release is read and they must agree. Throws when there is none.
     */
    static String expectedSha(Release r, String name, Source src, String[] keys) throws Exception {
        if (keys != null && keys.length > 0) {
            Asset sums = named(r, SIGNED_SUMS), sig = named(r, SIGNED_SUMS_SIG);
            if (sums == null || sig == null) throw new Exception(NOT_SIGNED);
            byte[] txt, s;
            try { txt = fetch(src, sums.url); s = fetch(src, sig.url); }
            catch (Exception e) { throw new Exception(NO_SUMS_READ); }
            if (!verify(txt, s, keys)) throw new Exception(BAD_SIGNATURE);
            // The signed list names its own version. Without that, an older, validly signed release could be put up
            // again under a newer tag and installed in place of the current one.
            String v = versionLine(new String(txt, "UTF-8")), tag = r.tag == null ? "" : r.tag.replaceFirst("^[vV]", "");
            if (v == null) throw new Exception(NOT_VERSIONED);
            if (!v.equals(tag)) throw new Exception(String.format(WRONG_VERSION, v, tag));
            String h = findSha(new String(txt, "UTF-8"), name);
            if (h == null) throw new Exception(String.format(NO_CHECKSUM, name));
            return h;
        }
        String found = null;
        boolean unread = false;
        for (Asset s : r.assets) {
            if (!isSumsList(s.name)) continue;
            String h;
            try { h = findSha(new String(fetch(src, s.url), "UTF-8"), name); }
            catch (Exception e) { unread = true; continue; }
            if (h == null) continue;
            if (found != null && !found.equalsIgnoreCase(h)) throw new Exception(String.format(CONFLICT, name));
            found = h;
        }
        if (found != null && !unread) return found;
        if (unread) throw new Exception(NO_SUMS_READ);   // the list we couldn't read might disagree
        throw new Exception(String.format(NO_CHECKSUM, name));
    }

    /** The version in a signed list's "# Insula version X.Y.Z" line, or null. */
    static String versionLine(String list) {
        for (String line : list.split("\\R")) {
            String t = line.trim();
            if (t.startsWith("# Insula version ")) return t.substring("# Insula version ".length()).trim();
        }
        return null;
    }

    /** A checksum list (SHA256SUMS-desktop-windows-2022.txt, SHA256SUMS.txt...), not its signature. */
    static boolean isSumsList(String name) { return name != null && name.startsWith("SHA256SUMS") && name.endsWith(".txt"); }

    /** The hash that a sha256sum-style list gives for exactly this file name, or null. */
    static String findSha(String list, String name) {
        for (String line : list.split("\\R")) {
            String t = line.trim();
            int sp = t.indexOf(' ');
            if (sp != 64 || t.startsWith("#")) continue;
            String h = t.substring(0, 64), file = t.substring(64).trim();
            if (file.startsWith("*")) file = file.substring(1);
            if (file.startsWith("./")) file = file.substring(2);
            if (h.matches("[0-9a-fA-F]{64}") && file.equals(name)) return h;
        }
        return null;
    }

    /** Whether one of the keys signed the data (ECDSA P-256 with SHA-256, DER signature as openssl writes it). */
    static boolean verify(byte[] data, byte[] sig, String[] keys) {
        for (String k : keys) {
            try {
                java.security.PublicKey pk = java.security.KeyFactory.getInstance("EC")
                        .generatePublic(new java.security.spec.X509EncodedKeySpec(unhex(k)));
                java.security.Signature s = java.security.Signature.getInstance("SHA256withECDSA");
                s.initVerify(pk);
                s.update(data);
                if (s.verify(sig)) return true;
            } catch (Exception ignored) { }
        }
        return false;
    }

    /** A file attached to one of Insula's own releases, as GitHub's API links it. */
    static boolean isReleaseAsset(String url) {
        return url != null && url.toLowerCase(java.util.Locale.ROOT)
                .startsWith(("https://github.com/" + REPO + "/releases/download/").toLowerCase(java.util.Locale.ROOT));
    }

    /** Whether a download may come from this address: https, on GitHub or its download servers. */
    static boolean allowedUrl(String url) {
        try {
            URL u = new URL(url);
            if (!"https".equals(u.getProtocol())) return false;
            String host = u.getHost().toLowerCase(java.util.Locale.ROOT);
            for (String h : DOWNLOAD_HOSTS) if (h.equals(host)) return true;
        } catch (Exception ignored) { }
        return false;
    }

    /** A small file (checksum list or signature) from the release; refuses anything over 1 MB. */
    static byte[] fetch(Source src, String url) throws Exception {
        if (!isReleaseAsset(url)) throw new Exception(NOT_OURS);
        try (InputStream in = src.open(url)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > (1 << 20)) throw new Exception("The checksum list is too large.");
            }
            return out.toByteArray();
        }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 255));
        return s.toString();
    }

    static byte[] unhex(String s) {
        String t = s.replaceAll("\\s", "");
        byte[] b = new byte[t.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(t.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Opens a download, following redirects only to https addresses on GitHub's own hosts. */
    static HttpURLConnection open(String url) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            if (!allowedUrl(url)) throw new Exception("The download was sent to an address outside GitHub, so it was stopped.");
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "Insula-DICOM-Viewer");
            int code;
            try { code = c.getResponseCode(); }
            catch (java.net.UnknownHostException e) { throw new Exception("No internet connection, or GitHub can't be reached."); }
            if (code >= 300 && code < 400) {   // GitHub sends assets from another host
                String loc = c.getHeaderField("Location");
                if (loc == null) throw new Exception("The download failed (HTTP " + code + " without an address).");
                url = new URL(new URL(url), loc).toString();
                continue;
            }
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
