/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLDecoder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.json.JSONObject;

/**
 * Hospital sign-in for DICOMweb servers: OAuth 2.0 / OpenID Connect for native apps (RFC 8252), shared by Android
 * and desktop. The user signs in on the hospital's own page in their browser (so passwords, two-factor and single
 * sign-on stay with the hospital); the app receives a code, exchanges it with PKCE (RFC 7636, S256) for tokens, and
 * sends the access token with each DICOMweb request. Refresh tokens renew it, and the newest one is kept encrypted
 * in the profile. The computer receives the browser's redirect on a loopback address (http://127.0.0.1:port/callback);
 * the phone through its own URI scheme (com.insula.dicomviewer:/oauth2redirect).
 */
final class OAuth {
    private OAuth() { }

    static final String ANDROID_REDIRECT = "com.insula.dicomviewer:/oauth2redirect";
    static final String DEFAULT_SCOPE = "openid profile offline_access";

    /** Endpoints from the sign-in server's discovery document. */
    static final class Config { String issuer, authorize, token; }

    /** A sign-in in progress: what the browser was sent to, and what the answer must match. */
    static final class Flow {
        Store.Profile p; Config cfg; String verifier, state, redirect, url;
    }

    /** Tokens in memory, per profile and sign-in server. */
    static final class Session { String access, refresh; long expires; }

    static final Map<String, Session> sessions = new HashMap<>();
    static final Map<String, Config> configs = new HashMap<>();
    static final SecureRandom RNG = new SecureRandom();

    static String key(Store.Profile p) { return p.id + "\u0000" + p.oauthIssuer.trim() + "\u0000" + p.oauthClient.trim(); }

    static String scope(Store.Profile p) { String s = p.oauthScope.trim(); return s.isEmpty() ? DEFAULT_SCOPE : s; }

    // ---------------------------------------------------------------- discovery

    /** Reads the sign-in server's endpoints (OpenID Connect discovery, or RFC 8414 OAuth metadata). */
    static Config discover(Store.Profile p) throws Exception {
        String iss = p.oauthIssuer.trim();
        while (iss.endsWith("/")) iss = iss.substring(0, iss.length() - 1);
        if (iss.isEmpty()) throw new Exception("Enter the sign-in server (issuer) address that the hospital's IT team gave you.");
        if (!iss.startsWith("https://") && !iss.startsWith("http://127.0.0.1") && !iss.startsWith("http://localhost"))
            throw new Exception("The sign-in server address must start with https://.");
        if (p.oauthClient.trim().isEmpty()) throw new Exception("Enter the client ID that the hospital's IT team registered for Insula.");
        synchronized (configs) { Config c = configs.get(iss); if (c != null) return c; }
        Exception first = null;
        String[] docs = {iss + "/.well-known/openid-configuration", wellKnownAtRoot(iss, "oauth-authorization-server"), wellKnownAtRoot(iss, "openid-configuration")};
        for (String u : docs) {
            if (u == null) continue;
            try {
                JSONObject o = new JSONObject(new String(get(p, u), "UTF-8"));
                Config c = new Config();
                c.issuer = o.optString("issuer", iss);
                c.authorize = o.optString("authorization_endpoint", "");
                c.token = o.optString("token_endpoint", "");
                if (c.authorize.isEmpty() || c.token.isEmpty()) throw new Exception("The sign-in server's settings don't list the sign-in and token addresses.");
                synchronized (configs) { configs.put(iss, c); }
                return c;
            } catch (Exception e) { if (first == null) first = e; }
        }
        String m = first == null ? "" : first.getMessage();
        throw new Exception("Couldn't read the sign-in server's settings at " + iss + "/.well-known/openid-configuration (" + m + "). Check the sign-in server address.");
    }

    /** RFC 8414: for an issuer with a path, the well-known document sits at the host's root before that path. */
    static String wellKnownAtRoot(String iss, String name) {
        try {
            URL u = new URL(iss);
            String path = u.getPath();
            if (path.isEmpty() || path.equals("/")) return name.equals("openid-configuration") ? null : u.getProtocol() + "://" + u.getAuthority() + "/.well-known/" + name;
            return u.getProtocol() + "://" + u.getAuthority() + "/.well-known/" + name + path;
        } catch (Exception e) { return null; }
    }

    // ---------------------------------------------------------------- sign-in

    /** Starts a sign-in: returns the flow, whose url the browser should open. */
    static Flow begin(Store.Profile p, String redirect) throws Exception {
        Flow f = new Flow();
        f.p = p;
        f.cfg = discover(p);
        f.redirect = redirect;
        f.verifier = random(48);
        f.state = random(24);
        String challenge = b64url(MessageDigest.getInstance("SHA-256").digest(f.verifier.getBytes("US-ASCII")));
        Map<String, String> q = new LinkedHashMap<>();
        q.put("response_type", "code");
        q.put("client_id", p.oauthClient.trim());
        q.put("redirect_uri", redirect);
        q.put("scope", scope(p));
        q.put("state", f.state);
        q.put("code_challenge", challenge);
        q.put("code_challenge_method", "S256");
        f.url = f.cfg.authorize + (f.cfg.authorize.contains("?") ? "&" : "?") + form(q);
        synchronized (OAuth.class) { pending = f; }
        return f;
    }

    /** The phone's sign-in that is waiting for the browser to come back (the app's redirect screen finishes it). */
    static Flow pending;
    /** The redirect the phone received, until the profile screen picks it up. */
    static String delivered;

    static synchronized void deliver(String uri) { delivered = uri; }

    /**
     * Keeps what's needed to finish the phone's sign-in (profile, PKCE verifier, state) in the app's private
     * settings for 15 minutes: Android often closes the app while the user signs in, with two-factor, in the browser.
     */
    static void persistPending(Flow f) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", f.p.id); o.put("iss", f.p.oauthIssuer); o.put("cli", f.p.oauthClient); o.put("scope", f.p.oauthScope);
            o.put("verifier", f.verifier); o.put("state", f.state); o.put("redirect", f.redirect); o.put("t", System.currentTimeMillis());
            Platform.get().prefs("insula").edit().putString("oauth_pending", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    static void clearPending() { Platform.get().prefs("insula").edit().remove("oauth_pending").apply(); }

    /** Finishes a sign-in whose screen was closed meanwhile, for a saved profile. Returns the profile's name. */
    static String resume(String redirect) throws Exception {
        String js = Platform.get().prefs("insula").getString("oauth_pending", "");
        clearPending();
        if (js.isEmpty()) throw new Exception("The sign-in was interrupted. Open the profile and tap Sign in again.");
        JSONObject o = new JSONObject(js);
        if (System.currentTimeMillis() - o.optLong("t") > 15 * 60 * 1000L) throw new Exception("The sign-in took too long. Open the profile and tap Sign in again.");
        Store.Profile stored = Store.profile(null, o.optString("id"));
        if (stored == null) throw new Exception("The app was closed before this profile was saved. Open it, save it, then tap Sign in again.");
        Flow f = new Flow();
        f.p = stored.copy();
        f.p.auth = "oauth"; f.p.oauthIssuer = o.optString("iss"); f.p.oauthClient = o.optString("cli"); f.p.oauthScope = o.optString("scope");
        f.cfg = discover(f.p);
        f.verifier = o.optString("verifier"); f.state = o.optString("state"); f.redirect = o.optString("redirect");
        finish(f, redirect);
        Store.updateProfile(null, f.p);
        return f.p.name;
    }

    static synchronized String takeDelivered() { String d = delivered; delivered = null; return d; }

    /**
     * Finishes a sign-in with the address the browser was sent back to: checks the state, exchanges the code, stores
     * the tokens. Sets f.p.secret (refresh token) and f.p.user (account name), and returns the account name.
     */
    static String finish(Flow f, String callback) throws Exception {
        if (f == null) throw new Exception("The sign-in was interrupted. Tap Sign in again.");
        Map<String, String> q = query(callback);
        if (q.containsKey("error")) {
            String e = q.get("error"), d = q.get("error_description");
            if ("access_denied".equals(e)) throw new Exception("The sign-in was cancelled or refused" + (d == null ? "." : ": " + d));
            throw new Exception("The sign-in server refused the sign-in (" + e + (d == null ? "" : ": " + d) + ").");
        }
        if (!f.state.equals(q.get("state"))) throw new Exception("The sign-in answer didn't match this sign-in, so it was ignored. Tap Sign in again.");
        String code = q.get("code");
        if (code == null || code.isEmpty()) throw new Exception("The sign-in server sent no code. Tap Sign in again.");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", f.redirect);
        form.put("client_id", f.p.oauthClient.trim());
        form.put("code_verifier", f.verifier);
        JSONObject t = token(f.p, f.cfg, form);
        Session s = new Session();
        s.access = t.getString("access_token");
        s.refresh = t.optString("refresh_token", "");
        s.expires = expiry(t);
        synchronized (sessions) { sessions.put(key(f.p), s); }
        f.p.secret = s.refresh;
        String who = account(t.optString("id_token", ""));
        f.p.user = who;
        synchronized (OAuth.class) { if (pending == f) pending = null; }
        return who;
    }

    /** The account name to show, read from the ID token's claims (shown only; not used to decide anything). */
    static String account(String idToken) {
        try {
            String[] parts = idToken.split("\\.");
            if (parts.length < 2) return "";
            JSONObject c = new JSONObject(new String(b64urlDecode(parts[1]), "UTF-8"));
            for (String k : new String[]{"preferred_username", "email", "upn", "name", "sub"}) { String v = c.optString(k, ""); if (!v.isEmpty()) return v; }
        } catch (Exception ignored) { }
        return "";
    }

    // ---------------------------------------------------------------- tokens for requests

    /** A valid access token for the profile, renewing it with the refresh token when it has expired. */
    static String accessToken(Store.Profile p) throws Exception {
        String k = key(p);
        Session s;
        synchronized (sessions) { s = sessions.get(k); if (s == null) { s = new Session(); s.refresh = p.secret; sessions.put(k, s); } }
        synchronized (s) {
            if (s.access != null && System.currentTimeMillis() < s.expires - 30000) return s.access;
            String refresh = s.refresh == null || s.refresh.isEmpty() ? p.secret : s.refresh;
            if (refresh == null || refresh.isEmpty())
                throw new Exception(s.access == null ? "Not signed in. Open the profile and tap Sign in." : "The sign-in has ended. Open the profile and tap Sign in again.");
            Map<String, String> form = new LinkedHashMap<>();
            form.put("grant_type", "refresh_token");
            form.put("refresh_token", refresh);
            form.put("client_id", p.oauthClient.trim());
            JSONObject t;
            try { t = token(p, discover(p), form); }
            catch (TokenError e) {
                s.access = null; s.refresh = "";
                if ("invalid_grant".equals(e.code)) {
                    p.secret = "";
                    clearStored(p);
                    throw new Exception("The sign-in has ended (the hospital's sign-in server no longer accepts it). Open the profile and tap Sign in again.");
                }
                throw e;
            }
            s.access = t.getString("access_token");
            s.expires = expiry(t);
            String nr = t.optString("refresh_token", "");
            if (!nr.isEmpty() && !nr.equals(refresh)) {   // rotated: keep the new one, or the next renewal fails
                s.refresh = nr;
                p.secret = nr;
                try { Store.Profile stored = Store.profile(null, p.id); if (stored != null && "oauth".equals(stored.auth)) { stored.secret = nr; Store.updateProfile(null, stored); } }
                catch (Exception ignored) { }
            } else s.refresh = refresh;
            return s.access;
        }
    }

    /** Forgets the access token (after the server refused it), so the next request renews it. */
    static void invalidate(Store.Profile p) {
        Session s;
        synchronized (sessions) { s = sessions.get(key(p)); }
        if (s != null) synchronized (s) { s.access = null; }
    }

    /** Signs out now: the session, the editor's copy and the stored refresh token (not only after Save). */
    static void signOut(Store.Profile p) {
        synchronized (sessions) { sessions.remove(key(p)); }
        p.secret = ""; p.user = "";
        clearStored(p);
    }

    /**
     * The refresh token to save from a profile editor. Servers that rotate tokens replace the stored one while the
     * editor is open (each renewal saves the new token); writing back the copy the editor opened with would replay an
     * old token, which servers with reuse detection answer by revoking the whole sign-in. So unless the editor itself
     * signed in again, the stored token wins.
     */
    static String tokenToSave(Store.Profile edited, String openedWith) {
        if (!edited.secret.equals(openedWith)) return edited.secret;   // signed in again in this editor
        try { Store.Profile stored = Store.profile(null, edited.id); if (stored != null && "oauth".equals(stored.auth)) return stored.secret; }
        catch (Exception ignored) { }
        return edited.secret;
    }

    static void clearStored(Store.Profile p) {
        try { Store.Profile stored = Store.profile(null, p.id); if (stored != null && "oauth".equals(stored.auth) && !stored.secret.isEmpty()) { stored.secret = ""; Store.updateProfile(null, stored); } }
        catch (Exception ignored) { }
    }

    static boolean signedIn(Store.Profile p) {
        if (!p.secret.isEmpty()) return true;
        Session s;
        synchronized (sessions) { s = sessions.get(key(p)); }
        return s != null && s.access != null && System.currentTimeMillis() < s.expires;
    }

    static long expiry(JSONObject t) {
        long sec = t.optLong("expires_in", 3600);
        if (sec <= 0) sec = 3600;
        return System.currentTimeMillis() + sec * 1000;
    }

    static final class TokenError extends Exception {
        final String code;
        TokenError(String code, String m) { super(m); this.code = code; }
    }

    /** POSTs to the token endpoint; throws TokenError with the server's error code when it refuses. */
    static JSONObject token(Store.Profile p, Config cfg, Map<String, String> form) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(cfg.token).openConnection();
        Tls.apply(c, p);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        c.setRequestProperty("Accept", "application/json");
        byte[] body = form(form).getBytes("UTF-8");
        c.setFixedLengthStreamingMode(body.length);
        int code;
        try {
            OutputStream o = c.getOutputStream();
            o.write(body);
            o.close();
            code = c.getResponseCode();
        } catch (javax.net.ssl.SSLException e) { throw new Exception(Tls.explain(e, new URL(cfg.token).getHost())); }
        catch (java.net.UnknownHostException e) { throw new Exception("Can't find the sign-in server " + new URL(cfg.token).getHost() + ". It may be reachable only on the hospital network or VPN."); }
        catch (java.net.ConnectException e) { throw new Exception("Can't connect to the sign-in server " + new URL(cfg.token).getHost() + ". It may be reachable only on the hospital network or VPN."); }
        catch (java.net.SocketTimeoutException e) { throw new Exception("The sign-in server didn't answer in time."); }
        catch (java.io.IOException e) { String m = DicomWeb.secureFailure(e, cfg.token, p); if (m == null) throw e; throw new Exception(m); }
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        byte[] d = in == null ? new byte[0] : Library.readCapped(in, 4L << 20);
        if (in != null) in.close();
        JSONObject o;
        try { o = new JSONObject(new String(d, "UTF-8")); }
        catch (Exception e) { throw new Exception("The sign-in server's answer wasn't readable (HTTP " + code + ")."); }
        if (code >= 400 || o.has("error")) {
            String err = o.optString("error", "HTTP " + code), desc = o.optString("error_description", "");
            throw new TokenError(err, "The sign-in server refused the request (" + err + (desc.isEmpty() ? "" : ": " + desc) + ").");
        }
        if (!o.has("access_token")) throw new Exception("The sign-in server sent no access token.");
        String type = o.optString("token_type", "Bearer");
        if (!type.equalsIgnoreCase("bearer")) throw new Exception("The sign-in server sent a " + type + " token; Insula supports Bearer tokens.");
        return o;
    }

    static byte[] get(Store.Profile p, String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        Tls.apply(c, p);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Accept", "application/json");
        int code;
        try { code = c.getResponseCode(); }
        catch (javax.net.ssl.SSLException e) { throw new Exception(Tls.explain(e, c.getURL().getHost())); }
        catch (java.net.UnknownHostException e) { throw new Exception("can't find " + c.getURL().getHost()); }
        catch (java.io.IOException e) { String m = DicomWeb.secureFailure(e, url, p); if (m == null) throw e; throw new Exception(m); }
        if (code >= 400) throw new Exception("HTTP " + code);
        InputStream in = c.getInputStream();
        byte[] d = Library.readCapped(in, 4L << 20);
        in.close();
        return d;
    }

    // ---------------------------------------------------------------- the computer's loopback redirect

    /** Receives the browser's redirect on 127.0.0.1 (any free port), as RFC 8252 section 7.3 describes. */
    static final class Loopback implements Closeable {
        final ServerSocket server;
        volatile boolean closed;

        Loopback() throws java.io.IOException {
            server = new ServerSocket();
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
        }

        String redirect() { return "http://127.0.0.1:" + server.getLocalPort() + "/callback"; }

        /** Waits for the browser; returns the full redirect address with its query. */
        String await(long ms) throws Exception {
            long end = System.currentTimeMillis() + ms;
            while (!closed) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) throw new Exception("No answer from the browser in " + (ms / 60000) + " minutes. Tap Sign in to try again.");
                server.setSoTimeout((int) Math.min(left, 1000));
                Socket s;
                try { s = server.accept(); } catch (SocketTimeoutException e) { continue; }
                catch (java.net.SocketException e) { if (closed) break; throw e; }
                try {
                    s.setSoTimeout(10000);
                    String line = requestLine(s.getInputStream());
                    String[] parts = line.split(" ");
                    String target = parts.length > 1 ? parts[1] : "";
                    if (!target.startsWith("/callback")) { respond(s, 404, "Not found."); continue; }
                    Map<String, String> q = query(target);
                    boolean ok = q.containsKey("code");
                    respond(s, 200, ok ? "Signed in. You can close this tab and go back to Insula DICOM Viewer."
                            : "The sign-in didn't finish. Go back to Insula DICOM Viewer to see why.");
                    return "http://127.0.0.1:" + server.getLocalPort() + target;
                } finally { try { s.close(); } catch (Exception ignored) { } }
            }
            throw new Exception("Sign-in cancelled.");
        }

        public void close() { closed = true; try { server.close(); } catch (Exception ignored) { } }

        static String requestLine(InputStream in) throws java.io.IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int prev = -1, ch, n = 0;
            while ((ch = in.read()) >= 0 && n++ < 8192) { if (ch == '\n' && prev == '\r') break; b.write(ch); prev = ch; }
            String head = b.toString("ISO-8859-1").trim();
            // read and drop the headers
            int c3 = 0;
            byte[] tail = new byte[4];
            while (n++ < 65536 && (ch = in.read()) >= 0) {
                tail[c3 % 4] = (byte) ch; c3++;
                if (c3 >= 4 && tail[(c3 - 4) % 4] == '\r' && tail[(c3 - 3) % 4] == '\n' && tail[(c3 - 2) % 4] == '\r' && tail[(c3 - 1) % 4] == '\n') break;
                if (c3 == 2 && tail[0] == '\r' && tail[1] == '\n') break;   // no headers at all
            }
            return head;
        }

        static void respond(Socket s, int code, String text) throws java.io.IOException {
            String html = "<!doctype html><html><head><meta charset=\"utf-8\"><title>Insula DICOM Viewer</title></head>"
                    + "<body style=\"font-family:sans-serif;padding:3em;text-align:center\"><h2>Insula DICOM Viewer</h2><p>" + text + "</p></body></html>";
            byte[] b = html.getBytes("UTF-8");
            OutputStream o = s.getOutputStream();
            o.write(("HTTP/1.1 " + code + (code == 200 ? " OK" : " Not Found") + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + b.length
                    + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
            o.write(b);
            o.flush();
        }
    }

    // ---------------------------------------------------------------- helpers

    static String random(int bytes) { byte[] b = new byte[bytes]; RNG.nextBytes(b); return b64url(b); }

    static String b64url(byte[] b) {
        String s = B64.encode(b).replace('+', '-').replace('/', '_');
        int e = s.length();
        while (e > 0 && s.charAt(e - 1) == '=') e--;
        return s.substring(0, e);
    }

    static byte[] b64urlDecode(String s) {
        s = s.replace('-', '+').replace('_', '/');
        while (s.length() % 4 != 0) s += "=";
        return B64.decode(s);
    }

    static String form(Map<String, String> m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(DicomWeb.enc(e.getKey())).append('=').append(DicomWeb.enc(e.getValue()).replace("+", "%20"));
        }
        return sb.toString();
    }

    /** The query parameters of an address (or of a path with a query). */
    static Map<String, String> query(String uri) {
        Map<String, String> m = new LinkedHashMap<>();
        if (uri == null) return m;
        int q = uri.indexOf('?');
        if (q < 0) return m;
        String s = uri.substring(q + 1);
        int h = s.indexOf('#');
        if (h >= 0) s = s.substring(0, h);
        for (String kv : s.split("&")) {
            if (kv.isEmpty()) continue;
            int e = kv.indexOf('=');
            try {
                String k = URLDecoder.decode(e < 0 ? kv : kv.substring(0, e), "UTF-8"), v = e < 0 ? "" : URLDecoder.decode(kv.substring(e + 1), "UTF-8");
                if (!m.containsKey(k)) m.put(k, v);
            } catch (Exception ignored) { }
        }
        return m;
    }

    static boolean isOAuth(Store.Profile p) { return p != null && "oauth".equals(p.auth); }
}
