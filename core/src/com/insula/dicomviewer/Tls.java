/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.URLConnection;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Hospital certificates for a PACS profile, shared by DICOMweb (https://) and classic DICOM over TLS (dicoms://):
 *  - the hospital's own CA certificate (PEM or DER), trusted in addition to the device's built-in authorities, so
 *    servers with certificates from an internal CA (or a self-signed one) can be checked instead of refused;
 *  - a client certificate with its private key (PKCS#12 / .p12 / .pfx), for servers that ask the app to prove who it
 *    is (mutual TLS, as the DICOM TLS profiles of PS3.15 Annex B expect).
 * Server names are always checked against the certificate. Only TLS 1.2 and 1.3 are used for DICOM.
 */
final class Tls {
    private Tls() { }

    /** IANA's port for DICOM over TLS ("dicom-tls"), used when a dicoms:// address has no port. */
    static final int DICOM_TLS_PORT = 2762;

    static boolean configured(Store.Profile p) { return p != null && (!p.tlsCa.isEmpty() || !p.tlsKey.isEmpty()); }

    // ---------------------------------------------------------------- certificates and keys

    /** Reads one or more certificates from PEM text, or from DER bytes. */
    static List<X509Certificate> certs(byte[] data) throws Exception {
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        List<X509Certificate> out = new ArrayList<>();
        String text = new String(data, "ISO-8859-1");
        if (text.contains("-----BEGIN")) {
            int i = 0;
            while (true) {
                int b = text.indexOf("-----BEGIN CERTIFICATE-----", i);
                if (b < 0) break;
                int e = text.indexOf("-----END CERTIFICATE-----", b);
                if (e < 0) break;
                String body = text.substring(b + 27, e).replaceAll("\\s", "");
                out.add((X509Certificate) cf.generateCertificate(new ByteArrayInputStream(B64.decode(body))));
                i = e + 25;
            }
        } else {
            Collection<? extends java.security.cert.Certificate> all = cf.generateCertificates(new ByteArrayInputStream(data));
            for (java.security.cert.Certificate c : all) out.add((X509Certificate) c);
        }
        if (out.isEmpty()) throw new Exception("No certificate found in this file. Use the hospital's CA certificate as a .pem, .crt or .cer file.");
        return out;
    }

    static List<X509Certificate> certs(String pem) throws Exception { return certs(pem.getBytes("ISO-8859-1")); }

    /** The certificates as PEM text, for storing in a profile. */
    static String pem(List<X509Certificate> l) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (X509Certificate c : l) {
            String b = B64.encode(c.getEncoded());
            sb.append("-----BEGIN CERTIFICATE-----\n");
            for (int i = 0; i < b.length(); i += 64) sb.append(b, i, Math.min(b.length(), i + 64)).append('\n');
            sb.append("-----END CERTIFICATE-----\n");
        }
        return sb.toString();
    }

    /** Loads a PKCS#12 file and checks that it holds a private key with its certificate. */
    static KeyStore keyStore(byte[] p12, String pass) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try { ks.load(new ByteArrayInputStream(p12), pass.toCharArray()); }
        catch (IOException e) {
            String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
            if (m.contains("password") || m.contains("mac") || e.getCause() instanceof java.security.UnrecoverableKeyException)
                throw new Exception("The password for the client certificate is wrong.");
            throw new Exception("This isn't a readable client certificate. Use a .p12 or .pfx file that contains the private key.");
        }
        Enumeration<String> al = ks.aliases();
        while (al.hasMoreElements()) if (ks.isKeyEntry(al.nextElement())) return ks;
        throw new Exception("The file has no private key. Ask IT for the client certificate as a .p12 or .pfx file with its key.");
    }

    static X509Certificate keyCert(KeyStore ks) throws Exception {
        Enumeration<String> al = ks.aliases();
        while (al.hasMoreElements()) { String a = al.nextElement(); if (ks.isKeyEntry(a)) return (X509Certificate) ks.getCertificate(a); }
        return null;
    }

    static String fingerprint(X509Certificate c) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(c.getEncoded());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) { if (i > 0) sb.append(':'); sb.append(String.format(Locale.ROOT, "%02X", d[i] & 0xff)); }
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    static String cn(javax.security.auth.x500.X500Principal p) {
        String n = p.getName();
        for (String part : n.split(",")) { part = part.trim(); if (part.startsWith("CN=")) return part.substring(3); }
        return n;
    }

    /** One line for the profile screen: whose certificate, who issued it, until when. */
    static String describe(X509Certificate c) {
        String until = new SimpleDateFormat("d MMM yyyy", Locale.ROOT).format(c.getNotAfter());
        String who = cn(c.getSubjectX500Principal()), by = cn(c.getIssuerX500Principal());
        String s = who + (who.equals(by) ? " (self-signed)" : ", issued by " + by) + ", valid until " + until;
        if (c.getNotAfter().before(new Date())) s += " (EXPIRED)";
        return s;
    }

    /** Summary of the stored CA certificates, or "" if none. */
    static String describeCa(Store.Profile p) {
        if (p.tlsCa.isEmpty()) return "";
        try {
            List<X509Certificate> l = certs(p.tlsCa);
            return describe(l.get(0)) + (l.size() > 1 ? " (+" + (l.size() - 1) + " more)" : "");
        } catch (Exception e) { return "Unreadable certificate"; }
    }

    static String describeKey(Store.Profile p) {
        if (p.tlsKey.isEmpty()) return "";
        try { return describe(keyCert(keyStore(B64.decode(p.tlsKey), p.tlsPass))); }
        catch (Exception e) { return e.getMessage(); }
    }

    // ---------------------------------------------------------------- contexts

    /** Built contexts per profile settings, so each request doesn't parse certificates again. */
    static final Map<String, SSLContext> cache = new HashMap<>();

    static synchronized SSLContext context(Store.Profile p) throws Exception {
        String key = p.tlsCa + "\u0000" + p.tlsKey + "\u0000" + p.tlsPass;
        SSLContext c = cache.get(key);
        if (c != null) return c;
        KeyManager[] km = null;
        if (!p.tlsKey.isEmpty()) {
            KeyStore ks = keyStore(B64.decode(p.tlsKey), p.tlsPass);
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, p.tlsPass.toCharArray());
            km = kmf.getKeyManagers();
        }
        c = SSLContext.getInstance("TLS");
        c.init(km, new TrustManager[]{trust(p.tlsCa.isEmpty() ? null : certs(p.tlsCa))}, null);
        if (cache.size() > 20) cache.clear();
        cache.put(key, c);
        return c;
    }

    /** Trusts the device's built-in authorities, and also the hospital's own certificates if given. */
    static X509TrustManager trust(List<X509Certificate> extra) throws Exception {
        TrustManagerFactory sys = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        sys.init((KeyStore) null);
        final X509TrustManager system = first(sys.getTrustManagers());
        if (extra == null) return system;
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        for (int i = 0; i < extra.size(); i++) ks.setCertificateEntry("hospital-" + i, extra.get(i));
        TrustManagerFactory own = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        own.init(ks);
        final X509TrustManager hospital = first(own.getTrustManagers());
        return new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                try { hospital.checkClientTrusted(chain, auth); } catch (CertificateException e) { system.checkClientTrusted(chain, auth); }
            }
            public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                try { hospital.checkServerTrusted(chain, auth); } catch (CertificateException e) { system.checkServerTrusted(chain, auth); }
            }
            public X509Certificate[] getAcceptedIssuers() {
                X509Certificate[] a = hospital.getAcceptedIssuers(), b = system.getAcceptedIssuers();
                X509Certificate[] r = new X509Certificate[a.length + b.length];
                System.arraycopy(a, 0, r, 0, a.length);
                System.arraycopy(b, 0, r, a.length, b.length);
                return r;
            }
        };
    }

    static X509TrustManager first(TrustManager[] t) {
        for (TrustManager m : t) if (m instanceof X509TrustManager) return (X509TrustManager) m;
        throw new IllegalStateException("No X.509 trust manager");
    }

    /** For https:// requests: uses the profile's certificates when it has any (otherwise the platform default). */
    static void apply(URLConnection c, Store.Profile p) throws Exception {
        if (c instanceof HttpsURLConnection && configured(p)) ((HttpsURLConnection) c).setSSLSocketFactory(context(p).getSocketFactory());
    }

    // ---------------------------------------------------------------- DICOM over TLS

    static SSLSocketFactory socketFactory(Store.Profile p) throws Exception { return context(p).getSocketFactory(); }

    /**
     * A TLS listener for this app's receiver (C-MOVE over TLS): the profile's client certificate is the server's, and
     * the PACS must show a certificate the profile trusts.
     */
    static SSLServerSocketFactory serverFactory(Store.Profile p) throws Exception {
        if (p.tlsKey.isEmpty()) throw new Dimse.DimseException("With dicoms:// and C-MOVE, the PACS sends the images back to this app over TLS, so the profile needs a client certificate (or use C-GET: remove retrieve=move).");
        return context(p).getServerSocketFactory();
    }

    static void protocols(SSLSocket s) {
        List<String> ok = new ArrayList<>();
        for (String v : s.getSupportedProtocols()) if (v.equals("TLSv1.2") || v.equals("TLSv1.3")) ok.add(v);
        if (!ok.isEmpty()) s.setEnabledProtocols(ok.toArray(new String[0]));
    }

    static void protocols(SSLServerSocket s) {
        List<String> ok = new ArrayList<>();
        for (String v : s.getSupportedProtocols()) if (v.equals("TLSv1.2") || v.equals("TLSv1.3")) ok.add(v);
        if (!ok.isEmpty()) s.setEnabledProtocols(ok.toArray(new String[0]));
    }

    /** Starts TLS on a connected socket, checks the server's name, and returns the secure socket. */
    static SSLSocket wrap(Socket plain, String host, int port, SSLSocketFactory f) throws IOException {
        SSLSocket s = (SSLSocket) f.createSocket(plain, host, port, true);
        protocols(s);
        try {
            int timeout = s.getSoTimeout();
            s.setSoTimeout(timeout <= 0 ? 15000 : Math.min(timeout, 15000));   // a plain DICOM port never answers the set-up
            s.startHandshake();
            s.setSoTimeout(timeout);
            checkHost(host, (X509Certificate) s.getSession().getPeerCertificates()[0]);
            return s;
        } catch (IOException e) {
            try { s.close(); } catch (Exception ignored) { }
            throw new Dimse.DimseException(explain(e, host));
        }
    }

    /** For a connection that closed right after a successful secure set-up. */
    static String explainAfter(IOException e, String host) {
        for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof SSLException) return explain((SSLException) t, host);
        return "The server closed the secure connection. It may need a client certificate that it trusts: add the one the hospital's IT team gave you to the profile.";
    }

    /** Plain-language reasons for a failed secure connection. */
    static String explain(IOException e, String host) {
        String m = String.valueOf(e.getMessage());
        String all = m;
        for (Throwable t = e.getCause(); t != null; t = t.getCause()) all += " " + t.getMessage();
        String low = all.toLowerCase(Locale.ROOT);
        if (e instanceof Dimse.DimseException) return m;
        if (e instanceof java.net.SocketTimeoutException)
            return "No secure answer from " + host + ". It may not speak DICOM over TLS on this port (for plain DICOM, write the address with dicom://).";
        if (low.contains("doesn't match") && low.contains("name")) return m;
        if (low.contains("no subject alternative") || low.contains("hostname") && (low.contains("wrong") || low.contains("verif") || low.contains("match")))
            return "The server's certificate is for a different name than " + host + ". Use the server name from the certificate in the profile's address.";
        if (low.contains("pkix") || low.contains("certpath") || low.contains("unable to find valid certification") || low.contains("trust anchor") || low.contains("not trusted"))
            return "The server's certificate isn't trusted. If the hospital uses its own certificate authority, add its CA certificate to the profile (ask IT for it).";
        if (low.contains("expired") || low.contains("notafter")) return "The server's certificate has expired. Ask the hospital's IT team to renew it.";
        if (low.contains("bad_certificate") || low.contains("certificate_required") || low.contains("bad certificate") || low.contains("certificate required") || low.contains("unknown_ca") || low.contains("unknown ca"))
            return "The server refused this app's certificate. It probably needs a client certificate that it trusts: add the one IT gave you to the profile.";
        if (low.contains("protocol_version") || low.contains("no appropriate protocol") || low.contains("protocol version"))
            return "The server only offers old TLS versions. Insula needs TLS 1.2 or newer.";
        if (low.contains("handshake_failure") || low.contains("handshake failure"))
            return "The secure connection was refused during set-up. The server may need a client certificate, or it doesn't speak TLS on this port.";
        if (e instanceof SSLException || low.contains("ssl") || low.contains("tls") || low.contains("unrecognized"))
            return "The secure connection to " + host + " failed (" + m + "). Check that this port expects DICOM over TLS.";
        if (e instanceof java.net.SocketException || e instanceof java.io.EOFException)
            return "The server closed the connection during the secure set-up. It may not speak TLS on this port, or it refused this app's certificate.";
        return "The secure connection to " + host + " failed (" + m + ").";
    }

    // ---------------------------------------------------------------- server names

    /**
     * Checks that a certificate is for host (RFC 6125): DNS names and IP addresses in the subject alternative names,
     * with a wildcard only as the whole left-most label; the common name only when the certificate has no DNS or IP names.
     */
    static void checkHost(String host, X509Certificate cert) throws SSLPeerUnverifiedException {
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        boolean ip = isIp(h);
        List<String> dns = new ArrayList<>(), ips = new ArrayList<>();
        try {
            Collection<List<?>> sans = cert.getSubjectAlternativeNames();
            if (sans != null) for (List<?> s : sans) {
                int type = (Integer) s.get(0);
                if (type == 2) dns.add(String.valueOf(s.get(1)).toLowerCase(Locale.ROOT));
                else if (type == 7) ips.add(String.valueOf(s.get(1)).toLowerCase(Locale.ROOT));
            }
        } catch (Exception ignored) { }
        if (ip) {
            for (String a : ips) if (sameIp(a, h)) return;
            if (dns.isEmpty() && ips.isEmpty() && h.equals(cn(cert.getSubjectX500Principal()).toLowerCase(Locale.ROOT))) return;
        } else {
            for (String d : dns) if (matches(d, h)) return;
            if (dns.isEmpty() && ips.isEmpty() && matches(cn(cert.getSubjectX500Principal()).toLowerCase(Locale.ROOT), h)) return;
        }
        List<String> names = new ArrayList<>(dns);
        names.addAll(ips);
        if (names.isEmpty()) names.add(cn(cert.getSubjectX500Principal()));
        StringBuilder sb = new StringBuilder();
        for (String n : names) { if (sb.length() > 0) sb.append(", "); sb.append(n); }
        throw new SSLPeerUnverifiedException("The server's certificate is for " + sb + ", which doesn't match the name " + host
                + " in the address. Use the server name from the certificate in the profile's address.");
    }

    static boolean matches(String pattern, String host) {
        if (pattern.endsWith(".")) pattern = pattern.substring(0, pattern.length() - 1);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (!pattern.startsWith("*.")) return pattern.equals(host);
        String rest = pattern.substring(1);   // ".example.org"
        if (rest.indexOf('.', 1) < 0) return false;   // no "*.org"
        if (!host.endsWith(rest)) return false;
        String label = host.substring(0, host.length() - rest.length());
        return !label.isEmpty() && label.indexOf('.') < 0;
    }

    static boolean isIp(String h) {
        if (h.indexOf(':') >= 0) return true;
        return h.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    static boolean sameIp(String a, String b) {
        try { return java.util.Arrays.equals(java.net.InetAddress.getByName(a).getAddress(), java.net.InetAddress.getByName(b).getAddress()); }
        catch (Exception e) { return a.equals(b); }
    }
}
