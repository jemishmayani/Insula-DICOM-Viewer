/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;


import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small persisted state: albums (named groups of studies) and the transfer history. */
final class Store {
    /** c is the caller (an Android Context, or anything on desktop); storage comes from the platform. */
    static KV sp(Object c) { return Platform.get().prefs("insula_store"); }

    // ---- Albums ----
    static synchronized Map<String, List<String>> albums(Object c) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        try {
            JSONObject o = new JSONObject(sp(c).getString("albums", "{}"));
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONArray a = o.getJSONArray(k);
                List<String> l = new ArrayList<>();
                for (int i = 0; i < a.length(); i++) l.add(a.getString(i));
                m.put(k, l);
            }
        } catch (Exception ignored) { }
        return m;
    }

    static synchronized void saveAlbums(Object c, Map<String, List<String>> m) {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, List<String>> e : m.entrySet()) o.put(e.getKey(), new JSONArray(e.getValue()));
            sp(c).edit().putString("albums", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    static void createAlbum(Object c, String name) {
        Map<String, List<String>> m = albums(c);
        if (!m.containsKey(name)) m.put(name, new ArrayList<String>());
        saveAlbums(c, m);
    }

    static void addToAlbum(Object c, String name, String studyUid) {
        Map<String, List<String>> m = albums(c);
        List<String> l = m.get(name);
        if (l == null) { l = new ArrayList<>(); m.put(name, l); }
        if (!l.contains(studyUid)) l.add(studyUid);
        saveAlbums(c, m);
    }

    static void removeFromAlbum(Object c, String name, String studyUid) {
        Map<String, List<String>> m = albums(c);
        List<String> l = m.get(name);
        if (l != null) l.remove(studyUid);
        saveAlbums(c, m);
    }

    static void deleteAlbum(Object c, String name) {
        Map<String, List<String>> m = albums(c);
        m.remove(name);
        saveAlbums(c, m);
    }

    static void renameAlbum(Object c, String from, String to) {
        Map<String, List<String>> m = albums(c), n = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : m.entrySet()) n.put(e.getKey().equals(from) ? to : e.getKey(), e.getValue());
        saveAlbums(c, n);
    }

    // ---- Transfers ----
    static final class Transfer {
        String kind, title, detail;
        /** What Retry should do for a failed entry (JSON: type send / download / import), or empty. */
        String retry = "";
        long time;
        boolean ok;
    }

    static synchronized List<Transfer> transfers(Object c) {
        List<Transfer> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("transfers", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Transfer t = new Transfer();
                t.kind = o.optString("k"); t.title = o.optString("t"); t.detail = o.optString("d");
                t.time = o.optLong("time"); t.ok = o.optBoolean("ok", true); t.retry = o.optString("r", "");
                l.add(t);
            }
        } catch (Exception ignored) { }
        return l;
    }

    /** kind: file, folder, download, server, share */
    static void log(Object c, String kind, String title, String detail, boolean ok) { log(c, kind, title, detail, ok, null); }

    /** retry: what the Retry button does for a failed entry (see Transfer.retry), or null. */
    static synchronized void log(Object c, String kind, String title, String detail, boolean ok, JSONObject retry) {
        try {
            JSONArray a = new JSONArray(sp(c).getString("transfers", "[]")), n = new JSONArray();
            JSONObject o = new JSONObject();
            o.put("k", kind); o.put("t", title); o.put("d", detail); o.put("time", System.currentTimeMillis()); o.put("ok", ok);
            if (retry != null && !ok) o.put("r", retry.toString());
            n.put(o);
            for (int i = 0; i < a.length() && i < 99; i++) {
                // only the 10 newest failures keep their Retry list (up to 5,000 file paths each): the log is one
                // setting read and rewritten on every transfer, and must stay small
                JSONObject e = a.optJSONObject(i);
                if (e != null && i >= 9) e.remove("r");
                n.put(e != null ? e : a.get(i));
            }
            sp(c).edit().putString("transfers", n.toString()).apply();
        } catch (Exception ignored) { }
    }

    static void clearTransfers(Object c) { sp(c).edit().remove("transfers").apply(); }

    /** For "Delete all studies": forgets every per-study record (PACS profiles and app settings stay). */
    static synchronized void forgetStudies(Object c) {
        sp(c).edit().remove("transfers").remove("albums").remove("sources").remove("wl").apply();
        KV p = Platform.get().prefs("insula");
        KV.Editor ed = p.edit();
        for (String k : p.getAll().keySet()) if (k.startsWith("calib_")) ed.remove(k);
        ed.apply();
    }

    /** Retry specs: files to send to a PACS profile, a study to download again, files to import again. */
    static JSONObject retrySend(String profileId, List<java.io.File> files) {
        try {
            JSONObject o = new JSONObject().put("type", "send").put("profile", profileId);
            JSONArray a = new JSONArray();
            for (int i = 0; i < files.size() && i < 5000; i++) a.put(files.get(i).getAbsolutePath());
            return o.put("files", a);
        } catch (Exception e) { return null; }
    }

    static JSONObject retryDownload(String profileId, String studyUid, String label) {
        try { return new JSONObject().put("type", "download").put("profile", profileId).put("study", studyUid).put("label", label); } catch (Exception e) { return null; }
    }

    static JSONObject retryImport(List<java.io.File> files) {
        try {
            JSONArray a = new JSONArray();
            for (int i = 0; i < files.size() && i < 5000; i++) a.put(files.get(i).getAbsolutePath());
            return new JSONObject().put("type", "import").put("files", a);
        } catch (Exception e) { return null; }
    }

    static List<java.io.File> retryFiles(JSONObject o) {
        List<java.io.File> l = new ArrayList<>();
        JSONArray a = o.optJSONArray("files");
        if (a != null) for (int i = 0; i < a.length(); i++) { java.io.File f = new java.io.File(a.optString(i)); if (f.exists()) l.add(f); }
        return l;
    }

    // ---- PACS profiles ----
    static final class Profile {
        String id = UUID.randomUUID().toString(), name = "", institution = "", url = "", user = "", secret = "", auth = "basic";
        /** Hospital sign-in (auth "oauth"): sign-in server, the app's client ID there, and the scopes asked for. The
         *  refresh token is kept in secret (encrypted) and the signed-in account's name in user. */
        String oauthIssuer = "", oauthClient = "", oauthScope = "";
        /** Hospital certificates (Tls): CA certificates as PEM; client certificate as base64 PKCS#12 and its password. */
        String tlsCa = "", tlsKey = "", tlsPass = "";

        String base() {
            String u = url.trim();
            while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
            return u;
        }

        String label() { return institution.isEmpty() || institution.equalsIgnoreCase(name) ? name : name + " (" + institution + ")"; }

        Profile copy() {
            Profile p = new Profile();
            p.id = id; p.name = name; p.institution = institution; p.url = url; p.user = user; p.secret = secret; p.auth = auth;
            p.oauthIssuer = oauthIssuer; p.oauthClient = oauthClient; p.oauthScope = oauthScope;
            p.tlsCa = tlsCa; p.tlsKey = tlsKey; p.tlsPass = tlsPass;
            return p;
        }
    }

    static final String ALL = "*";
    /** Secrets the device couldn't encrypt are kept only for this session, never written in plain text. */
    static final Map<String, String> sessionSecrets = new HashMap<>();

    static synchronized List<Profile> profiles(Object c) {
        migrateLegacy(c);
        List<Profile> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("pacs_profiles", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Profile p = new Profile();
                p.id = o.optString("id", p.id); p.name = o.optString("name"); p.institution = o.optString("inst");
                p.url = o.optString("url"); p.user = o.optString("user"); p.auth = o.optString("auth", "basic");
                p.secret = Platform.get().decrypt(o.optString("secret"));
                if (p.secret.isEmpty() && sessionSecrets.containsKey(p.id)) p.secret = sessionSecrets.get(p.id);
                p.oauthIssuer = o.optString("oIss"); p.oauthClient = o.optString("oCli"); p.oauthScope = o.optString("oScope");
                p.tlsCa = o.optString("tlsCa");
                p.tlsKey = Platform.get().decrypt(o.optString("tlsKey"));
                if (p.tlsKey.isEmpty() && sessionSecrets.containsKey(p.id + "/key")) p.tlsKey = sessionSecrets.get(p.id + "/key");
                p.tlsPass = Platform.get().decrypt(o.optString("tlsPass"));
                if (p.tlsPass.isEmpty() && sessionSecrets.containsKey(p.id + "/pass")) p.tlsPass = sessionSecrets.get(p.id + "/pass");
                l.add(p);
            }
        } catch (Exception ignored) { }
        return l;
    }

    /** @return false if a secret couldn't be encrypted on this device (it is then kept for this session only). */
    static synchronized boolean saveProfiles(Object c, List<Profile> l) {
        boolean ok = true;
        try {
            JSONArray a = new JSONArray();
            for (Profile p : l) {
                String enc = Platform.get().encrypt(p.secret);
                if (enc == null) { ok = false; sessionSecrets.put(p.id, p.secret); enc = ""; }
                JSONObject o = new JSONObject();
                o.put("id", p.id); o.put("name", p.name); o.put("inst", p.institution); o.put("url", p.url);
                o.put("user", p.user); o.put("auth", p.auth); o.put("secret", enc);
                if (!p.oauthIssuer.isEmpty()) { o.put("oIss", p.oauthIssuer); o.put("oCli", p.oauthClient); o.put("oScope", p.oauthScope); }
                if (!p.tlsCa.isEmpty()) o.put("tlsCa", p.tlsCa);
                if (!p.tlsKey.isEmpty()) {
                    String k = Platform.get().encrypt(p.tlsKey), pw = Platform.get().encrypt(p.tlsPass);
                    if (k == null || pw == null) { ok = false; sessionSecrets.put(p.id + "/key", p.tlsKey); sessionSecrets.put(p.id + "/pass", p.tlsPass); }
                    else { o.put("tlsKey", k); o.put("tlsPass", pw); }
                }
                a.put(o);
            }
            sp(c).edit().putString("pacs_profiles", a.toString()).apply();
        } catch (Exception e) { ok = false; }
        return ok;
    }

    /** Saves one profile's changes (a new refresh token after sign-in, for example), keeping the others as they are. */
    static synchronized void updateProfile(Object c, Profile p) {
        List<Profile> l = profiles(c);
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(p.id)) { l.set(i, p); saveProfiles(c, l); return; }
    }

    static Profile profile(Object c, String id) {
        for (Profile p : profiles(c)) if (p.id.equals(id)) return p;
        return null;
    }

    static String activeProfile(Object c) {
        String id = sp(c).getString("pacs_active", "");
        if (ALL.equals(id)) return ALL;
        List<Profile> l = profiles(c);
        for (Profile p : l) if (p.id.equals(id)) return id;
        return l.isEmpty() ? "" : l.get(0).id;
    }

    static void setActiveProfile(Object c, String id) { sp(c).edit().putString("pacs_active", id).apply(); }

    /** Moves the single server from version 1.0/1.1 into the first profile and removes the plain-text password. */
    static void migrateLegacy(Object c) {
        KV old = Platform.get().prefs("insula");
        String url = old.getString("pacs_url", "");
        if (url.trim().isEmpty() || sp(c).contains("pacs_profiles")) return;
        Profile p = new Profile();
        p.name = "My PACS";
        p.url = url.trim();
        p.user = old.getString("pacs_user", "");
        p.secret = old.getString("pacs_pass", "");
        p.auth = p.user.isEmpty() ? "none" : "basic";
        List<Profile> l = new ArrayList<>();
        l.add(p);
        saveProfiles(c, l);
        old.edit().remove("pacs_url").remove("pacs_user").remove("pacs_pass").apply();
    }

    // ---- Where each study came from ----
    static void setSource(Object c, String studyUid, String source) {
        try {
            JSONObject o = new JSONObject(sp(c).getString("sources", "{}"));
            o.put(studyUid, source);
            sp(c).edit().putString("sources", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    static String source(Object c, String studyUid) {
        try { return new JSONObject(sp(c).getString("sources", "{}")).optString(studyUid, ""); } catch (Exception e) { return ""; }
    }

    // ---- Remembered window settings, per series ----
    static synchronized void saveWindow(Object c, String seriesUid, double wc, double ww) {
        try {
            JSONObject o = new JSONObject(sp(c).getString("wl", "{}"));
            o.remove(seriesUid);
            JSONObject n = new JSONObject();
            Iterator<String> it = o.keys();
            int skip = Math.max(0, o.length() - 399);
            while (it.hasNext()) { String k = it.next(); if (skip > 0) { skip--; continue; } n.put(k, o.get(k)); }
            n.put(seriesUid, new JSONArray(new double[]{wc, ww}));
            sp(c).edit().putString("wl", n.toString()).apply();
        } catch (Exception ignored) { }
    }

    static synchronized double[] loadWindow(Object c, String seriesUid) {
        try {
            JSONArray a = new JSONObject(sp(c).getString("wl", "{}")).optJSONArray(seriesUid);
            if (a == null || a.length() < 2) return null;
            return new double[]{a.getDouble(0), a.getDouble(1)};
        } catch (Exception e) { return null; }
    }

    static synchronized void clearWindow(Object c, String seriesUid) {
        try {
            JSONObject o = new JSONObject(sp(c).getString("wl", "{}"));
            o.remove(seriesUid);
            sp(c).edit().putString("wl", o.toString()).apply();
        } catch (Exception ignored) { }
    }
}
