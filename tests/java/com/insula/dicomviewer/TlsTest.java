/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.security.cert.X509Certificate;
import java.util.*;

/**
 * DICOM over TLS (PS3.15 Annex B, dicoms://) against tests/python/mock_dimse.py in TLS mode (pynetdicom), and this
 * app's own TLS listener. args = PACS port, receive port, folder of the PACS's files, folder it stores into, work
 * folder, certificate folder (tests/make_tls_certs.sh).
 */
public class TlsTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    static File certs;

    public static void main(String[] a) throws Exception {
        int pacsPort = Integer.parseInt(a[0]), myPort = Integer.parseInt(a[1]);
        File src = new File(a[2]), stored = new File(a[3]), work = new File(a[4]);
        certs = new File(a[5]);
        work.mkdirs();
        int nSrc = 0;
        for (File f : src.listFiles()) if (f.getName().endsWith(".dcm")) nSrc++;

        // ---- certificates: reading, checking, describing
        List<X509Certificate> pem = Tls.certs(Library.readFile(new File(certs, "ca.pem")));
        List<X509Certificate> der = Tls.certs(Library.readFile(new File(certs, "ca.der")));
        check(pem.size() == 1 && der.size() == 1 && pem.get(0).equals(der.get(0)), "the CA certificate reads from PEM and DER files");
        check(Tls.certs(Tls.pem(pem)).get(0).equals(pem.get(0)), "the CA certificate is kept as PEM text and reads back");
        try { Tls.certs("not a certificate".getBytes("UTF-8")); check(false, "a file that isn't a certificate is refused"); }
        catch (Exception e) { check(true, "a file that isn't a certificate is refused: " + e.getMessage()); }
        Store.Profile p = profile("dicoms://MOCKPACS@localhost:" + pacsPort, "client", true);
        check(Tls.describeCa(p).contains("Insula Test Hospital CA"), "the profile shows which CA it trusts: " + Tls.describeCa(p));
        check(Tls.describeKey(p).contains("INSULA"), "the profile shows its client certificate: " + Tls.describeKey(p));
        try { Tls.keyStore(B64.decode(p.tlsKey), "wrong"); check(false, "a wrong certificate password is reported"); }
        catch (Exception e) { check(e.getMessage().toLowerCase(Locale.ROOT).contains("password"), "a wrong certificate password: " + e.getMessage()); }
        try { Tls.keyStore(Library.readFile(new File(certs, "ca.pem")), "x"); check(false, "a CA file in place of the client certificate is refused"); }
        catch (Exception e) { check(true, "a CA file in place of the client certificate is refused: " + e.getMessage()); }

        // ---- server names (RFC 6125)
        X509Certificate server = Tls.certs(Library.readFile(new File(certs, "server.pem"))).get(0);
        X509Certificate other = Tls.certs(Library.readFile(new File(certs, "other.pem"))).get(0);
        check(nameOk("localhost", server) && nameOk("LOCALHOST", server) && nameOk("127.0.0.1", server), "a certificate for localhost and 127.0.0.1 matches both (any case)");
        check(!nameOk("127.0.0.2", server) && !nameOk("evil.example", server) && !nameOk("localhost", other), "other names and addresses don't match");
        check(Tls.matches("*.example.org", "pacs.example.org") && !Tls.matches("*.example.org", "a.pacs.example.org")
                && !Tls.matches("*.example.org", "example.org") && !Tls.matches("*.org", "example.org"), "wildcards cover one label only, and never a whole domain like *.org");

        // ---- the mock PACS over TLS (pynetdicom), as the PACS screens use it
        Library.init(new File(work, "lib-files"), new File(work, "lib-cache"));
        String[] pr = DicomWeb.probe(p);
        check(pr[0] != null && pr[1].contains("securely over TLS"), "connection test over TLS: " + pr[1]);
        List<DimseLink.Hit> hits = DimseLink.search(p, "TEST", null, null, null, 50);
        check(hits.size() == 1, "study search (C-FIND) over TLS finds the study");
        String uid = hits.isEmpty() ? "" : hits.get(0).uid;
        Downloader dl = new Downloader(p, uid);
        String err = dl.run(new Downloader.Listener() { public void progress(int d, int t, long b) { } });
        check(err == null && dl.stats[0] == nSrc, "download by C-GET over TLS: " + dl.stats[0] + " of " + nSrc + " images" + (err == null ? "" : " (" + err + ")"));
        Store.Profile mv = profile("dicoms://MOCKPACS@127.0.0.1:" + pacsPort + "?retrieve=move&rxport=" + myPort, "client", true);
        dl = new Downloader(mv, uid);
        err = dl.run(new Downloader.Listener() { public void progress(int d, int t, long b) { } });
        check(err == null && dl.stats[2] == nSrc, "download by C-MOVE: the PACS sends the images back over TLS to this app (" + dl.stats[2] + " already in the library)" + (err == null ? "" : ": " + err));
        List<File> files = new ArrayList<>();
        for (File f : src.listFiles()) if (f.getName().endsWith(".dcm") && files.size() < 3) files.add(f);
        Stow.Result sr = DimseLink.send(p, files, new Stow.Control(), null);
        int storedN = stored.listFiles() == null ? 0 : stored.listFiles().length;
        check(sr.sent == files.size() && sr.failed == 0 && storedN == files.size(), "sending (C-STORE) over TLS: " + sr.sent + " sent, the PACS holds " + storedN);

        // ---- what goes wrong, in plain words
        Store.Profile noKey = profile(p.url, "client", true); noKey.tlsKey = ""; noKey.tlsPass = "";
        String m = probeMsg(noKey);
        check(m.contains("certificate"), "no client certificate: " + m);
        Store.Profile noCa = profile(p.url, "client", false);
        m = probeMsg(noCa);
        check(m.contains("isn't trusted") && m.contains("CA certificate"), "no hospital CA: " + m);
        Store.Profile stranger = profile(p.url, "stranger", true);
        m = probeMsg(stranger);
        check(m.contains("refused this app's certificate") || m.contains("closed the connection"), "a client certificate from another CA: " + m);
        Store.Profile plain = profile("dicom://MOCKPACS@127.0.0.1:" + pacsPort, "client", true);
        m = probeMsg(plain);
        check(!m.startsWith("Connected"), "plain dicom:// to the TLS port fails: " + m);
        Store.Profile moveNoKey = profile(mv.url, "client", true); moveNoKey.tlsKey = ""; moveNoKey.tlsPass = "";
        dl = new Downloader(moveNoKey, uid);
        err = dl.run(new Downloader.Listener() { public void progress(int d, int t, long b) { } });
        check(err != null && err.contains("C-GET"), "C-MOVE over TLS without a client certificate explains why: " + err);

        // ---- this app's own TLS listener (used for C-MOVE), against its own client
        Store.Profile serverSide = profile("dicoms://INSULA@localhost:" + myPort, "server", true);
        final List<File> got = Collections.synchronizedList(new ArrayList<File>());
        File rx = new File(work, "tls-rx"); rx.mkdirs();
        Dimse.Scp scp = new Dimse.Scp("INSULA", myPort, rx, new Dimse.Sink() { public boolean store(File f) { got.add(f); return true; } }, null);
        scp.tls = Tls.serverFactory(serverSide);
        startWhenFree(scp);
        try {
            Store.Profile me = profile("dicoms://INSULA@localhost:" + myPort, "client", true);
            check(DimseLink.probe(me)[1].contains("securely over TLS"), "this app's TLS receiver answers C-ECHO from a trusted client");
            Dimse.Sent s = Dimse.store(DimseLink.cfg(me).node, files, null, null);
            Thread.sleep(300);
            check(s.sent == files.size() && got.size() == files.size(), "this app's TLS receiver stores images: " + got.size() + " of " + files.size());
            m = probeMsg(profile(me.url, "stranger", true));
            check(!m.startsWith("Connected"), "it refuses a client certificate from another CA: " + m);
            Store.Profile anon = profile(me.url, "client", true); anon.tlsKey = ""; anon.tlsPass = "";
            m = probeMsg(anon);
            check(!m.startsWith("Connected"), "it refuses a client without a certificate: " + m);
        } finally { scp.stop(); }

        Store.Profile wrongSide = profile("dicoms://INSULA@127.0.0.1:" + myPort, "other", true);
        Dimse.Scp named = new Dimse.Scp("INSULA", myPort, rx, new Dimse.Sink() { public boolean store(File f) { return true; } }, null);
        named.tls = Tls.serverFactory(wrongSide);   // certificate for pacs.example.org, reached as 127.0.0.1
        startWhenFree(named);
        try {
            m = probeMsg(profile("dicoms://INSULA@127.0.0.1:" + myPort, "client", true));
            check(m.contains("pacs.example.org") && m.contains("doesn't match"), "a server certificate for another name: " + m);
        } finally { named.stop(); }

        Dimse.Scp plainScp = new Dimse.Scp("INSULA", myPort, rx, new Dimse.Sink() { public boolean store(File f) { return true; } }, null);
        startWhenFree(plainScp);
        try {
            m = probeMsg(profile("dicoms://INSULA@127.0.0.1:" + myPort, "client", true));
            check(!m.startsWith("Connected") && (m.contains("TLS") || m.contains("secure")), "dicoms:// to a plain DICOM port: " + m);
        } finally { plainScp.stop(); }

        // ---- addresses
        check(DimseLink.cfg(profile("dicoms://PACS@pacs.example.org", "client", true)).node.port == Tls.DICOM_TLS_PORT, "dicoms:// without a port uses 2762, the DICOM TLS port");
        check(DimseLink.cfg(profile("dicom://PACS@pacs.example.org", "client", true)).node.port == 104, "dicom:// without a port still uses 104");
        Dimse.Node v6 = DimseLink.cfg(profile("dicoms://PACS@[::1]:11113", "client", true)).node;
        check(v6.host.equals("::1") && v6.port == 11113 && v6.tls != null, "an IPv6 address with a port: " + v6);

        System.out.println(fails == 0 ? "   all DICOM TLS checks passed" : "   " + fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** A profile with the test CA (if ca) and the named PKCS#12 certificate. */
    static Store.Profile profile(String url, String key, boolean ca) throws Exception {
        Store.Profile p = new Store.Profile();
        p.name = "TLS test"; p.url = url; p.auth = "none";
        if (ca) p.tlsCa = new String(Library.readFile(new File(certs, "ca.pem")), "ISO-8859-1");
        p.tlsKey = B64.encode(Library.readFile(new File(certs, key + ".p12")));
        p.tlsPass = "p12pass";
        return p;
    }

    static boolean nameOk(String host, X509Certificate c) { try { Tls.checkHost(host, c); return true; } catch (Exception e) { return false; } }

    /** Java closes a listening socket only once its accept thread wakes, so the port a receiver just stopped on
     *  can stay taken for a moment. Retry for up to 3 s before calling the port busy. */
    static void startWhenFree(Dimse.Scp scp) throws Exception {
        for (int i = 0; ; i++) {
            try { scp.start(); return; }
            catch (Dimse.DimseException e) { if (i >= 30) throw e; Thread.sleep(100); }
        }
    }

    static String probeMsg(Store.Profile p) { String[] r = DimseLink.probe(p); return String.valueOf(r[1]); }
}
