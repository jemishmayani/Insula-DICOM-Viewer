/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;


import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Export and import of settings files and study sets. */
final class Backup {
    static final String SET_MANIFEST = "insula-studyset.json";
    static final String[] BOOL_PREFS = {"lock", "secure", "hidephi", "teacher"};

    static final class NeedPassphrase extends Exception { NeedPassphrase() { super("This file's passwords are protected. Enter the passphrase used when it was exported."); } }

    // ---------------- passphrase crypto (PBKDF2 + AES-GCM) ----------------
    /** Files from before 1.23 used PBKDF2-SHA1 with 20,000 rounds; they still open. */
    static SecretKeySpec derive(String pass, byte[] salt) throws Exception { return derive(pass, salt, "PBKDF2WithHmacSHA1", 20000); }

    static SecretKeySpec derive(String pass, byte[] salt, String alg, int rounds) throws Exception {
        SecretKeyFactory f = SecretKeyFactory.getInstance(alg);
        byte[] k = f.generateSecret(new PBEKeySpec(pass.toCharArray(), salt, rounds, 256)).getEncoded();
        return new SecretKeySpec(k, "AES");
    }

    /**
     * The key derivation for new files: PBKDF2-SHA256 with 600,000 rounds (current guidance for a passphrase that
     * protects PACS passwords and certificate keys), or PBKDF2-SHA1 with 1,300,000 on phones without SHA-256 (Android 7).
     */
    static String[] newKdf() {
        try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256"); return new String[]{"PBKDF2WithHmacSHA256", "600000"}; }
        catch (Exception e) { return new String[]{"PBKDF2WithHmacSHA1", "1300000"}; }
    }

    static SecretKeySpec deriveFor(JSONObject file, String pass) throws Exception {
        byte[] salt = B64.decode(file.getString("salt"));
        String alg = file.optString("kdf", "");
        return alg.isEmpty() ? derive(pass, salt) : derive(pass, salt, alg, file.optInt("rounds", 20000));
    }

    static String seal(String plain, SecretKeySpec key) throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plain.getBytes("UTF-8"));
        byte[] all = new byte[12 + ct.length];
        System.arraycopy(iv, 0, all, 0, 12);
        System.arraycopy(ct, 0, all, 12, ct.length);
        return "p1:" + B64.encode(all);
    }

    static String open(String sealed, SecretKeySpec key) throws Exception {
        byte[] all = B64.decode(sealed.substring(3));
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
        return new String(c.doFinal(all, 12, all.length - 12), "UTF-8");
    }

    // ---------------- settings ----------------
    /** @param passphrase null to leave passwords and tokens out of the file. */
    static String exportSettings(Object c, String passphrase) throws Exception {
        JSONObject o = new JSONObject();
        o.put("type", "insula-settings");
        o.put("version", 1);
        o.put("exported", System.currentTimeMillis());
        KV p = Platform.get().prefs("insula");
        JSONObject prefs = new JSONObject();
        for (String k : BOOL_PREFS) prefs.put(k, p.getBoolean(k, "secure".equals(k)));   // screenshot blocking is on unless turned off
        prefs.put("fps", p.getInt("fps", 10));
        o.put("prefs", prefs);
        JSONObject albums = new JSONObject();
        for (Map.Entry<String, List<String>> e : Store.albums(c).entrySet()) albums.put(e.getKey(), new JSONArray(e.getValue()));
        o.put("albums", albums);
        o.put("sources", new JSONObject(Store.sp(c).getString("sources", "{}")));
        SecretKeySpec key = null;
        if (passphrase != null) {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            String[] kdf = newKdf();
            key = derive(passphrase, salt, kdf[0], Integer.parseInt(kdf[1]));
            o.put("salt", B64.encode(salt));
            o.put("kdf", kdf[0]);
            o.put("rounds", Integer.parseInt(kdf[1]));
            o.put("check", seal("insula", key));
        }
        JSONArray pacs = new JSONArray();
        for (Store.Profile pr : Store.profiles(c)) {
            JSONObject j = new JSONObject();
            j.put("id", pr.id); j.put("name", pr.name); j.put("inst", pr.institution); j.put("url", pr.url);
            j.put("user", pr.user); j.put("auth", pr.auth);
            // A hospital sign-in is not copied: the refresh token belongs to this device, and the other one signs in itself.
            if (key != null && !pr.secret.isEmpty() && !OAuth.isOAuth(pr)) j.put("secret", seal(pr.secret, key));
            if (!pr.oauthIssuer.isEmpty()) { j.put("oIss", pr.oauthIssuer); j.put("oCli", pr.oauthClient); j.put("oScope", pr.oauthScope); }
            if (!pr.tlsCa.isEmpty()) j.put("tlsCa", pr.tlsCa);
            if (key != null && !pr.tlsKey.isEmpty()) { j.put("tlsKey", seal(pr.tlsKey, key)); j.put("tlsPass", seal(pr.tlsPass, key)); }
            pacs.put(j);
        }
        o.put("pacs", pacs);
        o.put("pacsActive", Store.activeProfile(c));
        return o.toString(2);
    }

    static boolean isSettings(String json) {
        try { return "insula-settings".equals(new JSONObject(json).optString("type")); } catch (Exception e) { return false; }
    }

    static boolean needsPassphrase(String json) {
        try { return new JSONObject(json).has("salt"); } catch (Exception e) { return false; }
    }

    /** Merges a settings file into this install. Returns a short summary. */
    static String importSettings(Object c, String json, String passphrase) throws Exception {
        JSONObject o = new JSONObject(json);
        if (!"insula-settings".equals(o.optString("type"))) throw new Exception("This isn't an Insula settings file.");
        SecretKeySpec key = null;
        if (o.has("salt") && passphrase != null) {
            key = deriveFor(o, passphrase);
            try { if (!"insula".equals(open(o.getString("check"), key))) throw new Exception(); }
            catch (Exception e) { throw new Exception("That passphrase doesn't match this file."); }
        }
        List<String> done = new ArrayList<>();
        JSONObject prefs = o.optJSONObject("prefs");
        if (prefs != null) {
            KV cur = Platform.get().prefs("insula");
            KV.Editor ed = cur.edit();
            boolean keptOn = false;
            for (String k : BOOL_PREFS) {
                if (!prefs.has(k)) continue;
                boolean v = prefs.getBoolean(k);
                // A settings file may turn protections on, never off: a file from somewhere else must not quietly
                // switch off the app lock, screenshot blocking or hiding of patient details.
                boolean protection = k.equals("lock") || k.equals("secure") || k.equals("hidephi");
                if (protection && !v && cur.getBoolean(k, k.equals("secure"))) { keptOn = true; continue; }
                ed.putBoolean(k, v);
            }
            if (keptOn) done.add("(app lock, screenshot blocking and hiding patient details stay on: turn them off in Settings if you mean to)");
            if (prefs.has("fps")) ed.putInt("fps", prefs.getInt("fps"));
            ed.apply();
            done.add("preferences");
        }
        JSONObject albums = o.optJSONObject("albums");
        int na = 0;
        if (albums != null) {
            Iterator<String> it = albums.keys();
            while (it.hasNext()) {
                String name = it.next();
                JSONArray a = albums.getJSONArray(name);
                Store.createAlbum(c, name);
                for (int i = 0; i < a.length(); i++) Store.addToAlbum(c, name, a.getString(i));
                na++;
            }
        }
        if (na > 0) done.add(na + " album" + (na == 1 ? "" : "s"));
        JSONObject src = o.optJSONObject("sources");
        if (src != null) { Iterator<String> it = src.keys(); while (it.hasNext()) { String k = it.next(); Store.setSource(c, k, src.getString(k)); } }
        JSONArray pacs = o.optJSONArray("pacs");
        int np = 0, secrets = 0;
        if (pacs != null) {
            List<Store.Profile> mine = Store.profiles(c);
            for (int i = 0; i < pacs.length(); i++) {
                JSONObject j = pacs.getJSONObject(i);
                Store.Profile p = null;
                for (Store.Profile q : mine) if (q.id.equals(j.optString("id"))) p = q;
                if (p == null) { p = new Store.Profile(); p.id = j.optString("id", p.id); mine.add(p); }
                else if (!sameServer(p.url, j.optString("url"))) {
                    // a profile pointed at another server keeps none of this one's passwords, keys or sign-in
                    p.secret = ""; p.tlsKey = ""; p.tlsPass = "";
                }
                p.name = j.optString("name"); p.institution = j.optString("inst"); p.url = j.optString("url");
                p.user = j.optString("user"); p.auth = j.optString("auth", "basic");
                if (key != null && j.has("secret")) { p.secret = open(j.getString("secret"), key); secrets++; }
                p.oauthIssuer = j.optString("oIss"); p.oauthClient = j.optString("oCli"); p.oauthScope = j.optString("oScope");
                p.tlsCa = j.optString("tlsCa");
                if (key != null && j.has("tlsKey")) { p.tlsKey = open(j.getString("tlsKey"), key); p.tlsPass = open(j.getString("tlsPass"), key); secrets++; }
                np++;
            }
            Store.saveProfiles(c, mine);
            String act = o.optString("pacsActive", "");
            if (!act.isEmpty()) Store.setActiveProfile(c, act);
        }
        if (np > 0) done.add(np + " PACS profile" + (np == 1 ? "" : "s") + (secrets > 0 ? " with sign-in details" : o.has("salt") ? "" : " (enter their passwords again)"));
        return done.isEmpty() ? "Nothing to import." : "Imported " + join(done) + ".";
    }

    /** Same scheme, host and port: stored credentials may stay with a profile only then. */
    static boolean sameServer(String a, String b) {
        try {
            java.net.URI x = new java.net.URI(a.trim()), y = new java.net.URI(b.trim());
            return x.getScheme() != null && x.getScheme().equalsIgnoreCase(y.getScheme()) && x.getHost() != null
                    && x.getHost().equalsIgnoreCase(y.getHost()) && x.getPort() == y.getPort();
        } catch (Exception e) { return a.trim().equalsIgnoreCase(b.trim()); }
    }

    static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) { if (i > 0) sb.append(i == l.size() - 1 ? " and " : ", "); sb.append(l.get(i)); }
        return sb.toString();
    }

    // ---------------- study sets ----------------
    /** Writes a ZIP with the studies' DICOM files plus a manifest of measurements, key images, and albums. */
    static int exportStudySet(Object c, List<Library.Study> studies, String name, boolean anon, File out, Library.Progress prog) throws Exception {
        ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out));
        Set<String> sops = new HashSet<>(), uids = new HashSet<>();
        JSONArray list = new JSONArray();
        int n = 0, total = 0;
        for (Library.Study s : studies) total += s.imageCount();
        Anonymizer.Session sess = anon ? new Anonymizer.Session() : null;
        try {
            int si = 0;
            for (Library.Study s : studies) {
                si++;
                uids.add(s.uid);
                JSONObject js = new JSONObject();
                js.put("modalities", s.modalities());
                if (anon) {
                    // The manifest is de-identified like the files: new UIDs, shifted date, no description.
                    js.put("uid", sess.uid(s.uid));
                    String d = s.date == null ? "" : sess.shiftDate(s.date);
                    if (!d.isEmpty()) js.put("date", d);
                } else {
                    js.put("uid", s.uid);
                    js.put("date", s.date);
                    js.put("description", s.desc);
                    js.put("patient", s.patientName);
                    js.put("source", Store.source(c, s.uid));
                }
                list.put(js);
                for (Library.Series se : s.series) {
                    for (Library.ImageInfo im : se.images) {
                        byte[] d = Library.readFile(im.file);
                        if (anon) {
                            try { d = sess.apply(d); } catch (Exception e) { continue; }
                        }
                        z.putNextEntry(new ZipEntry("dicom/study" + si + "/" + String.format(java.util.Locale.ROOT, "%05d", ++n) + ".dcm"));
                        z.write(d);
                        z.closeEntry();
                        sops.add(im.sopUid);
                        if (prog != null && n % 10 == 0) prog.update(n, total, "Packing");
                    }
                }
            }
            JSONObject m = AnnStore.toJson(sops);
            if (anon) remapManifest(m, sess);
            m.put("type", "insula-studyset");
            m.put("version", 1);
            m.put("name", anon ? "Anonymized study set" : name);   // the set's name often names the patient
            m.put("created", System.currentTimeMillis());
            m.put("anonymized", anon);
            m.put("studies", list);
            JSONObject albums = new JSONObject();
            int albumNo = 0;
            for (Map.Entry<String, List<String>> e : Store.albums(c).entrySet()) {
                JSONArray a = new JSONArray();
                for (String u : e.getValue()) if (uids.contains(u)) a.put(anon ? sess.uid(u) : u);
                if (a.length() > 0) albums.put(anon ? "Album " + (++albumNo) : e.getKey(), a);   // album names are free text too
            }
            m.put("albums", albums);
            z.putNextEntry(new ZipEntry(SET_MANIFEST));
            z.write(m.toString(2).getBytes("UTF-8"));
            z.closeEntry();
        } finally { z.close(); }
        return n;
    }

    /** Measurements and key images are keyed "SOP Instance UID#frame": rewrite the keys with the de-identified UIDs. */
    static void remapManifest(JSONObject m, Anonymizer.Session sess) throws Exception {
        JSONObject a = m.optJSONObject("annotations");
        if (a != null) {
            JSONObject b = new JSONObject();
            Iterator<String> it = a.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = a.get(k);
                if (v instanceof JSONArray) {
                    // typed notes and labels are free text and often hold a name: only Insula's own measurement data stays
                    JSONArray arr = (JSONArray) v;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject j = arr.optJSONObject(i);
                        if (j != null && j.has("x") && !j.optString("x").matches("C=[0-9.]+")) j.remove("x");
                    }
                }
                b.put(remapKey(k, sess), v);
            }
            m.put("annotations", b);
        }
        JSONArray k = m.optJSONArray("keys");
        if (k != null) {
            JSONArray b = new JSONArray();
            for (int i = 0; i < k.length(); i++) b.put(remapKey(k.getString(i), sess));
            m.put("keys", b);
        }
    }

    static String remapKey(String key, Anonymizer.Session sess) {
        int i = key.lastIndexOf('#');
        return i < 0 ? sess.uid(key) : sess.uid(key.substring(0, i)) + key.substring(i);
    }

    /** Applies a study-set manifest after its DICOM files were imported. Returns a summary. */
    static String applyManifest(Object c, byte[] data) {
        try {
            JSONObject m = new JSONObject(new String(data, "UTF-8"));
            if (!"insula-studyset".equals(m.optString("type"))) return "";
            int added = AnnStore.merge(m, true);
            JSONObject albums = m.optJSONObject("albums");
            if (albums != null) {
                Iterator<String> it = albums.keys();
                while (it.hasNext()) {
                    String a = it.next();
                    JSONArray arr = albums.getJSONArray(a);
                    for (int i = 0; i < arr.length(); i++) Store.addToAlbum(c, a, arr.getString(i));
                }
            }
            JSONArray studies = m.optJSONArray("studies");
            String name = m.optString("name", "").trim();
            if (studies != null) {
                for (int i = 0; i < studies.length(); i++) {
                    JSONObject s = studies.getJSONObject(i);
                    if (!name.isEmpty()) Store.addToAlbum(c, name, s.optString("uid"));
                    if (!s.optString("source").isEmpty()) Store.setSource(c, s.optString("uid"), s.optString("source"));
                }
            }
            int keys = m.optJSONArray("keys") == null ? 0 : m.optJSONArray("keys").length();
            return "Study set \"" + name + "\": " + added + " measurement" + (added == 1 ? "" : "s") + ", " + keys + " key image" + (keys == 1 ? "" : "s")
                    + (name.isEmpty() ? "" : ", added to the album \"" + name + "\"");
        } catch (Exception e) {
            return "";
        }
    }
}
