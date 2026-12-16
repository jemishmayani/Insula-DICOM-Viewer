/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import org.json.*;

/**
 * Hospital sign-in (OAuth 2.0 with PKCE) against tests/python/mock_oauth.py: the computer's loopback sign-in, renewal
 * of expired and revoked tokens, refusals, settings files, and the same sign-in over HTTPS with the hospital's own CA
 * and a client certificate. -Dcerts = folder from run_tests.sh (ca.pem, client.p12).
 */
public class OAuthTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    static final String PLAIN = "http://127.0.0.1:8701", SECURE = "https://127.0.0.1:8702", WRONG_NAME = "https://127.0.0.1:8703";
    static File certs;

    public static void main(String[] a) throws Exception {
        certs = new File(System.getProperty("certs"));
        Library.dir = new File(System.getProperty("work", "tests/.work") + "/oauth-lib"); Library.dir.mkdirs();
        Store.saveProfiles(null, new ArrayList<Store.Profile>());

        // ---- settings checks before anything is sent
        Store.Profile bad = profile(PLAIN, "insula-test");
        bad.oauthIssuer = "";
        check(msg(bad).contains("sign-in server (issuer)"), "no sign-in server: asks for it");
        bad.oauthIssuer = "http://login.example.org";
        check(msg(bad).contains("https://"), "plain http sign-in server refused: " + msg(bad));
        bad.oauthIssuer = PLAIN; bad.oauthClient = "";
        check(msg(bad).contains("client ID"), "no client ID: asks for it");

        // ---- sign in through the loopback address, as the desktop app does
        Store.Profile p = profile(PLAIN, "insula-test");
        Store.saveProfiles(null, new ArrayList<>(Collections.singletonList(p)));
        String who = signIn(p, true);
        check("dr.mehta".equals(who) && "dr.mehta".equals(p.user), "signed in on the loopback address as " + who);
        check(p.secret.startsWith("rt-"), "the refresh token is kept in the profile");
        Store.updateProfile(null, p);
        String raw = Platform.get().prefs("insula_store").getString("pacs_profiles", "");
        check(!raw.contains(p.secret), "the refresh token isn't written in plain text");
        check(studies(p).contains("OAUTH^TEST"), "DICOMweb search answers with the access token");
        JSONObject st = stats(PLAIN);
        check(st.getInt("token_code") == 1 && st.getInt("token_refresh") == 0 && st.getInt("dicomweb_401") == 0, "one code exchange, no renewal yet: " + st);

        // ---- the server forgets the access token early: one 401, renewed, request repeated
        String before = p.secret;
        post(PLAIN + "/test/expire-access");
        check(studies(p).contains("OAUTH^TEST"), "after a 401 the token is renewed and the search repeated");
        st = stats(PLAIN);
        check(st.getInt("dicomweb_401") == 1 && st.getInt("token_refresh") == 1, "exactly one 401 and one renewal: " + st);
        Store.Profile stored = Store.profile(null, p.id);
        check(!p.secret.equals(before) && stored.secret.equals(p.secret), "the server's new refresh token replaced the old one in the saved profile");

        // ---- app restarted: nothing in memory, the saved refresh token signs in silently
        OAuth.sessions.clear();
        Store.Profile reloaded = Store.profile(null, p.id);
        check(studies(reloaded).contains("OAUTH^TEST"), "after a restart the saved sign-in still works");

        // ---- short-lived tokens are renewed before each request, and each new refresh token is saved
        Store.Profile s = profile(PLAIN, "insula-short");
        List<Store.Profile> all = Store.profiles(null); all.add(s); Store.saveProfiles(null, all);
        signIn(s, false);
        Store.updateProfile(null, s);
        int r0 = stats(PLAIN).getInt("token_refresh");
        boolean ok = true;
        for (int i = 0; i < 3; i++) ok &= studies(s).contains("OAUTH^TEST");
        int r1 = stats(PLAIN).getInt("token_refresh");
        check(ok && r1 - r0 == 3, "tokens that expire at once: renewed before each of 3 searches (" + (r1 - r0) + " renewals)");
        check(Store.profile(null, s.id).secret.equals(s.secret), "the newest rotated refresh token is saved");

        // ---- the hospital ends the sign-in: a clear message, and the stale token is removed
        post(PLAIN + "/test/revoke");
        post(PLAIN + "/test/expire-access");
        String m = msgSearch(p);
        check(m.contains("Sign in again"), "sign-in ended by the hospital: " + m);
        check(Store.profile(null, p.id).secret.isEmpty(), "the refused refresh token is removed from the saved profile");
        m = msgSearch(p);
        check(m.contains("Sign in"), "the next search asks to sign in, without calling the server: " + m);

        // ---- refusals during sign-in
        Store.Profile d = profile(PLAIN, "insula-deny");
        try { signIn(d, false); check(false, "refused sign-in reported"); }
        catch (Exception e) { check(e.getMessage().contains("cancelled or refused"), "the user refused on the hospital page: " + e.getMessage()); }
        Store.Profile w = profile(PLAIN, "insula-test");
        OAuth.Flow f = OAuth.begin(w, "http://127.0.0.1:9/callback");
        check(f.url.contains("code_challenge_method=S256") && f.url.contains("code_challenge=") && !f.url.contains("secret"), "the sign-in page address carries a PKCE challenge and no secret");
        String back = browser(w, f.url);
        try { OAuth.finish(f, back.replace("state=", "state=x")); check(false, "a changed state is refused"); }
        catch (Exception e) { check(e.getMessage().contains("didn't match"), "an answer from another sign-in is ignored: " + e.getMessage()); }
        OAuth.Flow f2 = OAuth.begin(w, "http://127.0.0.1:9/callback");
        String back2 = browser(w, f2.url);
        f2.verifier = "not-the-verifier-not-the-verifier-not-the-verifier";
        try { OAuth.finish(f2, back2); check(false, "a wrong PKCE verifier is refused"); }
        catch (Exception e) { check(e.getMessage().contains("invalid_grant"), "the server refuses a code without its PKCE verifier: " + e.getMessage()); }
        OAuth.Loopback lb = new OAuth.Loopback();
        lb.close();
        try { lb.await(5000); check(false, "a cancelled wait ends"); }
        catch (Exception e) { check(e.getMessage().contains("cancelled"), "closing the sign-in window ends the wait: " + e.getMessage()); }

        // ---- settings files carry the sign-in server and certificates, not the device's sign-in
        Store.Profile t = profile(SECURE, "insula-test");
        t.tlsCa = new String(Library.readFile(new File(certs, "ca.pem")), "ISO-8859-1");
        t.tlsKey = B64.encode(Library.readFile(new File(certs, "client.p12")));
        t.tlsPass = "p12pass";
        signIn(t, true);
        all = Store.profiles(null); all.add(t); Store.saveProfiles(null, all);
        String file = Backup.exportSettings(null, "backup pass");
        check(!file.contains(t.secret) && !file.contains("p12pass"), "the settings file has no refresh token or certificate password in plain text");
        Store.saveProfiles(null, new ArrayList<Store.Profile>());
        Backup.importSettings(null, file, "backup pass");
        Store.Profile back3 = Store.profile(null, t.id);
        check(back3 != null && back3.oauthIssuer.equals(t.oauthIssuer) && back3.oauthClient.equals("insula-test") && back3.oauthScope.equals(t.oauthScope),
                "the sign-in server, client ID and scope come back from the settings file");
        check(back3 != null && back3.secret.isEmpty(), "the other device signs in itself (no refresh token copied)");
        check(back3 != null && back3.tlsCa.equals(t.tlsCa) && back3.tlsKey.equals(t.tlsKey) && back3.tlsPass.equals("p12pass"), "the CA and client certificate come back with the passphrase");

        // ---- the same over HTTPS: the hospital's own CA and a client certificate
        OAuth.sessions.clear();
        check(studies(t).contains("OAUTH^TEST"), "HTTPS with the hospital CA and client certificate: sign-in, renewal and search work");
        Store.Profile noCa = t.copy(); noCa.tlsCa = ""; OAuth.sessions.clear();
        m = msgSearch(noCa);
        check(m.contains("isn't trusted") && m.contains("CA certificate"), "without the hospital CA: " + m);
        Store.Profile noKey = t.copy(); noKey.tlsKey = ""; noKey.tlsPass = ""; OAuth.sessions.clear();
        m = msgSearch(noKey);
        check(m.toLowerCase(Locale.ROOT).contains("certificate"), "without the client certificate: " + m);
        Store.Profile wrongName = t.copy(); wrongName.auth = "none"; wrongName.url = WRONG_NAME + "/dicom-web";
        try { DicomWeb.http(wrongName, WRONG_NAME + "/dicom-web/studies", "application/dicom+json", null); check(false, "a certificate for another name is refused"); }
        catch (Exception e) { check(e.getMessage().contains("different name") || e.getMessage().contains("doesn't match"), "a certificate for another server name: " + e.getMessage()); }
        Store.Profile badPass = t.copy(); badPass.tlsPass = "wrong";
        try { Tls.context(badPass); check(false, "a wrong certificate password is reported"); }
        catch (Exception e) { check(e.getMessage().toLowerCase(Locale.ROOT).contains("password"), "a wrong certificate password: " + e.getMessage()); }

        System.out.println(fails == 0 ? "   all hospital sign-in checks passed" : "   " + fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }

    static Store.Profile profile(String base, String client) {
        Store.Profile p = new Store.Profile();
        p.name = "Sign-in test " + client; p.url = base + "/dicom-web"; p.auth = "oauth";
        p.oauthIssuer = base; p.oauthClient = client; p.oauthScope = "openid profile offline_access";
        return p;
    }

    /** Signs in as the desktop app does: loopback address, browser in another thread. */
    static String signIn(final Store.Profile p, boolean strayRequestFirst) throws Exception {
        final OAuth.Loopback lb = new OAuth.Loopback();
        try {
            final OAuth.Flow f = OAuth.begin(p, lb.redirect());
            final boolean stray = strayRequestFirst;
            final Exception[] err = new Exception[1];
            Thread t = new Thread() { public void run() {
                try {
                    if (stray) check(fetchCode(lb.redirect().replace("/callback", "/favicon.ico")) == 404, "the loopback page answers other paths with 404 and keeps waiting");
                    fetchCode(browser(p, f.url));
                } catch (Exception e) { err[0] = e; }
            } };
            t.start();
            String cb = lb.await(20000);
            t.join();
            if (err[0] != null) throw err[0];
            return OAuth.finish(f, cb);
        } finally { lb.close(); }
    }

    /** The browser's part: opens the sign-in page and returns where the server sends it back. */
    static String browser(Store.Profile p, String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        Tls.apply(c, p);
        c.setInstanceFollowRedirects(false);
        int code = c.getResponseCode();
        if (code != 302) throw new Exception("authorize answered " + code);
        return c.getHeaderField("Location");
    }

    static int fetchCode(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) { Library.readAll(in); in.close(); }
        return code;
    }

    static String studies(Store.Profile p) throws Exception { return new String(DicomWeb.json(p, p.base() + "/studies"), "UTF-8"); }

    static String msgSearch(Store.Profile p) { try { studies(p); return "(no error)"; } catch (Exception e) { return String.valueOf(e.getMessage()); } }

    static String msg(Store.Profile p) { try { OAuth.discover(p); return "(no error)"; } catch (Exception e) { return String.valueOf(e.getMessage()); } }

    static JSONObject stats(String base) throws Exception { return stats(base, null); }

    static JSONObject stats(String base, Store.Profile p) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(base + "/test/stats").openConnection();
        if (p != null) Tls.apply(c, p);
        InputStream in = c.getInputStream();
        JSONObject o = new JSONObject(new String(Library.readAll(in), "UTF-8"));
        in.close();
        return o;
    }

    static void post(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST"); c.setDoOutput(true); c.getOutputStream().close();
        c.getResponseCode();
    }
}
