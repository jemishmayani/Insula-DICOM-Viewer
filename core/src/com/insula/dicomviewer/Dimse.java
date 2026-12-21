/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Classic DICOM networking (PS3.7 DIMSE over the PS3.8 upper layer), for PACS that don't offer DICOMweb:
 * C-ECHO (verify), C-FIND (study search), C-MOVE (retrieve to an AE, usually this one), C-GET (retrieve over the same
 * connection, no firewall opening needed), C-STORE (send), and a Storage SCP that receives images (from C-MOVE or
 * from a modality). Plain TCP, or TLS 1.2/1.3 when the node has a TLS socket factory (DICOM over TLS, PS3.15 Annex B;
 * see Tls). Everything here is blocking and meant to run off the UI thread.
 */
public final class Dimse {
    private Dimse() { }

    public static final String VERIFICATION = "1.2.840.10008.1.1";
    public static final String FIND_STUDY = "1.2.840.10008.5.1.4.1.2.2.1", MOVE_STUDY = "1.2.840.10008.5.1.4.1.2.2.2", GET_STUDY = "1.2.840.10008.5.1.4.1.2.2.3";
    static final String APP_CONTEXT = "1.2.840.10008.3.1.1.1";
    static final String IMPLICIT = "1.2.840.10008.1.2", EXPLICIT = "1.2.840.10008.1.2.1";
    static final String IMPL_CLASS = "1.2.826.0.1.3680043.10.1171.1";   // Insula implementation class UID
    static final String IMPL_VERSION = "INSULA";
    /** Transfer syntaxes Insula can read, in the order offered when receiving. */
    static final String[] READABLE = {EXPLICIT, IMPLICIT, "1.2.840.10008.1.2.4.70", "1.2.840.10008.1.2.4.57", "1.2.840.10008.1.2.4.50",
            "1.2.840.10008.1.2.4.51", "1.2.840.10008.1.2.4.90", "1.2.840.10008.1.2.4.91", "1.2.840.10008.1.2.4.80", "1.2.840.10008.1.2.4.81",
            "1.2.840.10008.1.2.4.201", "1.2.840.10008.1.2.4.202", "1.2.840.10008.1.2.4.203", "1.2.840.10008.1.2.5", "1.2.840.10008.1.2.2",
            "1.2.840.10008.1.2.1.99", "1.2.840.10008.1.2.4.100", "1.2.840.10008.1.2.4.101", "1.2.840.10008.1.2.4.102", "1.2.840.10008.1.2.4.103",
            "1.2.840.10008.1.2.4.104", "1.2.840.10008.1.2.4.105", "1.2.840.10008.1.2.4.106"};
    /** Storage SOP classes offered for C-GET (the role-selected ones the SCP may send back). */
    static final String[] STORAGE = {"1.2.840.10008.5.1.4.1.1.2", "1.2.840.10008.5.1.4.1.1.2.1", "1.2.840.10008.5.1.4.1.1.4", "1.2.840.10008.5.1.4.1.1.4.1",
            "1.2.840.10008.5.1.4.1.1.1", "1.2.840.10008.5.1.4.1.1.1.1", "1.2.840.10008.5.1.4.1.1.1.2", "1.2.840.10008.5.1.4.1.1.6.1",
            "1.2.840.10008.5.1.4.1.1.3.1", "1.2.840.10008.5.1.4.1.1.12.1", "1.2.840.10008.5.1.4.1.1.12.2", "1.2.840.10008.5.1.4.1.1.20",
            "1.2.840.10008.5.1.4.1.1.128", "1.2.840.10008.5.1.4.1.1.7", "1.2.840.10008.5.1.4.1.1.88.11", "1.2.840.10008.5.1.4.1.1.88.22",
            "1.2.840.10008.5.1.4.1.1.88.33", "1.2.840.10008.5.1.4.1.1.88.67", "1.2.840.10008.5.1.4.1.1.104.1", "1.2.840.10008.5.1.4.1.1.1.2.1",
            "1.2.840.10008.5.1.4.1.1.481.1", "1.2.840.10008.5.1.4.1.1.130", "1.2.840.10008.5.1.4.1.1.13.1.3", "1.2.840.10008.5.1.4.1.1.11.1",
            // objects the viewer also shows or summarises: segmentation, key images, RT, enhanced XA/XRF, multi-frame
            // screen captures, video, photographs, enhanced ultrasound, CDA documents, 3D SR, legacy enhanced CT
            "1.2.840.10008.5.1.4.1.1.66.4", "1.2.840.10008.5.1.4.1.1.88.59", "1.2.840.10008.5.1.4.1.1.481.2", "1.2.840.10008.5.1.4.1.1.481.3",
            "1.2.840.10008.5.1.4.1.1.481.5", "1.2.840.10008.5.1.4.1.1.12.1.1", "1.2.840.10008.5.1.4.1.1.12.2.1", "1.2.840.10008.5.1.4.1.1.7.1",
            "1.2.840.10008.5.1.4.1.1.7.2", "1.2.840.10008.5.1.4.1.1.7.3", "1.2.840.10008.5.1.4.1.1.7.4", "1.2.840.10008.5.1.4.1.1.77.1.1.1",
            "1.2.840.10008.5.1.4.1.1.77.1.4", "1.2.840.10008.5.1.4.1.1.77.1.4.1", "1.2.840.10008.5.1.4.1.1.6.2", "1.2.840.10008.5.1.4.1.1.104.2",
            "1.2.840.10008.5.1.4.1.1.88.34", "1.2.840.10008.5.1.4.1.1.2.2"};
    /** Transfer syntaxes offered for each storage class in C-GET. */
    static final String[] GET_TS = {EXPLICIT, IMPLICIT, "1.2.840.10008.1.2.4.70", "1.2.840.10008.1.2.4.57", "1.2.840.10008.1.2.4.50", "1.2.840.10008.1.2.4.51",
            "1.2.840.10008.1.2.4.90", "1.2.840.10008.1.2.4.91", "1.2.840.10008.1.2.4.80", "1.2.840.10008.1.2.4.81", "1.2.840.10008.1.2.4.201",
            "1.2.840.10008.1.2.4.202", "1.2.840.10008.1.2.4.203", "1.2.840.10008.1.2.5", "1.2.840.10008.1.2.1.99", "1.2.840.10008.1.2.4.100",
            "1.2.840.10008.1.2.4.101", "1.2.840.10008.1.2.4.102", "1.2.840.10008.1.2.4.103", "1.2.840.10008.1.2.4.104", "1.2.840.10008.1.2.4.105",
            "1.2.840.10008.1.2.4.106"};

    // Command fields
    static final int C_STORE_RQ = 0x0001, C_STORE_RSP = 0x8001, C_GET_RQ = 0x0010, C_GET_RSP = 0x8010, C_FIND_RQ = 0x0020, C_FIND_RSP = 0x8020,
            C_MOVE_RQ = 0x0021, C_MOVE_RSP = 0x8021, C_ECHO_RQ = 0x0030, C_ECHO_RSP = 0x8030, C_CANCEL_RQ = 0x0FFF;

    /** Where to connect: host, port, the PACS's AE title (called), and ours (calling). */
    public static final class Node {
        public String host, calledAe, callingAe = "INSULA";
        public int port = 104, timeoutMs = 20000;
        /** TLS for this connection (dicoms://), or null for plain TCP. */
        public javax.net.ssl.SSLSocketFactory tls;
        public Node(String host, int port, String calledAe, String callingAe) { this.host = host; this.port = port; this.calledAe = calledAe; if (callingAe != null && !callingAe.isEmpty()) this.callingAe = callingAe; }
        public String toString() { return calledAe + "@" + host + ":" + port + (tls != null ? " (TLS)" : ""); }
    }

    public interface Progress { void update(int done, int total, String msg); }

    /** Cancel and pause for long operations (checked between images). */
    public static final class Control { public volatile boolean cancel, paused; }

    /** A failure the user can act on (wrong AE title, refused, unknown status), with a plain message. */
    public static final class DimseException extends IOException { public DimseException(String m) { super(m); } }

    // =====================================================================================================
    // Association (PS3.8)
    // =====================================================================================================
    static final class PC {
        final int id; final String abs; final String[] ts; boolean scpRole;
        int result = -1; String acceptedTs;
        PC(int id, String abs, String... ts) { this.id = id; this.abs = abs; this.ts = ts; }
    }

    /** One message: its command set (implicit VR LE, parsed) and data set bytes (in the context's transfer syntax), or null. */
    static final class Msg {
        int pc; Map<Integer, byte[]> cmd; byte[] data;
        int field() { return us(cmd.get(0x00000100)); }
        int status() { return us(cmd.get(0x00000900)); }
        boolean hasData() { return us(cmd.get(0x00000800)) != 0x0101; }
    }

    static final class Assoc implements java.io.Closeable {
        final Socket sock; final DataInputStream in; final OutputStream out;
        final List<PC> pcs = new ArrayList<>();
        int peerMax = 16384, msgId = 1;
        static final int OUR_MAX = 65536;
        /** Retrieves wait patiently: a PACS may send no pending answers while it moves a big study (they're optional). */
        Control patient;
        /** The largest data set held in memory (a long ultrasound cine or tomosynthesis object is refused, not fatal). */
        static final long MAX_DATA = Math.min(1L << 30, Runtime.getRuntime().maxMemory() / 3);

        Assoc(Socket s) throws IOException { sock = s; in = new DataInputStream(new java.io.BufferedInputStream(s.getInputStream(), 65536)); out = new java.io.BufferedOutputStream(s.getOutputStream(), 65536); }

        static Assoc open(Node n, List<PC> want) throws IOException {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress(n.host, n.port), Math.min(n.timeoutMs, 15000));
            } catch (java.net.ConnectException e) {
                throw new DimseException("Nothing is listening at " + n.host + " port " + n.port + ". Check the address and port, and that the PACS is running.");
            } catch (java.net.SocketTimeoutException e) {
                throw new DimseException("No answer from " + n.host + " port " + n.port + " (timed out). A firewall may be blocking it.");
            } catch (java.net.UnknownHostException e) {
                throw new DimseException("Unknown computer name: " + n.host + ".");
            }
            s.setSoTimeout(n.timeoutMs);
            s.setTcpNoDelay(true);
            if (n.tls != null) s = Tls.wrap(s, n.host, n.port, n.tls);
            Assoc a = new Assoc(s);
            a.pcs.addAll(want);
            try { a.request(n); }
            catch (DimseException e) { throw e; }
            catch (IOException e) {
                a.close();
                // Over TLS 1.3 a server that refuses this app's certificate closes the connection only after the set-up.
                if (n.tls != null) throw new DimseException(Tls.explainAfter(e, n.host));
                if (e instanceof java.net.SocketTimeoutException) throw e;
                throw new DimseException("The PACS closed the connection without answering (" + e.getMessage() + "). If it expects DICOM over TLS, write the address with dicoms://.");
            }
            return a;
        }

        void request(Node n) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            u16be(b, 1); u16be(b, 0);
            b.write(ae(n.calledAe)); b.write(ae(n.callingAe));
            b.write(new byte[32]);
            item(b, 0x10, ascii(APP_CONTEXT));
            for (PC p : pcs) {
                ByteArrayOutputStream pc = new ByteArrayOutputStream();
                pc.write(p.id); pc.write(0); pc.write(0); pc.write(0);
                item(pc, 0x30, ascii(p.abs));
                for (String t : p.ts) item(pc, 0x40, ascii(t));
                item(b, 0x20, pc.toByteArray());
            }
            ByteArrayOutputStream ui = new ByteArrayOutputStream();
            ByteArrayOutputStream ml = new ByteArrayOutputStream(); u32be(ml, OUR_MAX); item(ui, 0x51, ml.toByteArray());
            item(ui, 0x52, ascii(IMPL_CLASS));
            for (PC p : pcs) if (p.scpRole) {
                ByteArrayOutputStream r = new ByteArrayOutputStream();
                byte[] uid = ascii(p.abs);
                u16be(r, uid.length); r.write(uid); r.write(0); r.write(1);   // SCU role no, SCP role yes
                item(ui, 0x54, r.toByteArray());
            }
            item(ui, 0x55, IMPL_VERSION.getBytes(StandardCharsets.US_ASCII));
            item(b, 0x50, ui.toByteArray());
            pdu(1, b.toByteArray());
            // Answer
            int[] type = new int[1];
            byte[] body = readPdu(type);
            if (type[0] == 3) {
                int result = body[1] & 255, source = body[2] & 255, reason = body[3] & 255;
                String why = source == 1 && reason == 3 ? "the PACS doesn't know our AE title (" + n.callingAe + "). Add it on the PACS, or change ours in the PACS settings."
                        : source == 1 && reason == 7 ? "the called AE title (" + n.calledAe + ") is wrong for this PACS."
                        : source == 1 && reason == 2 ? "the PACS doesn't support this kind of connection."
                        : source == 3 && reason == 1 ? "the PACS is busy (temporary congestion). Try again shortly." : "reason " + source + "/" + reason;
                close();
                throw new DimseException("The PACS refused the connection" + (result == 2 ? " for now" : "") + ": " + why);
            }
            if (type[0] == 7) { close(); throw new DimseException("The PACS aborted the connection (check the AE titles)."); }
            if (type[0] != 2) { close(); throw new DimseException("Unexpected answer from the PACS (PDU type " + type[0] + ")."); }
            int p = 68;
            while (p + 4 <= body.length) {
                int it = body[p] & 255, len = ((body[p + 2] & 255) << 8) | (body[p + 3] & 255);
                int s = p + 4;
                if (it == 0x21) {
                    int id = body[s] & 255, res = body[s + 2] & 255;
                    String ts = null;
                    int q = s + 4;
                    while (q + 4 <= s + len) {
                        int sl = ((body[q + 2] & 255) << 8) | (body[q + 3] & 255);
                        if ((body[q] & 255) == 0x40) ts = str(body, q + 4, sl);
                        q += 4 + sl;
                    }
                    for (PC pc : pcs) if (pc.id == id) { pc.result = res; pc.acceptedTs = ts; }
                } else if (it == 0x50) {
                    int q = s;
                    while (q + 4 <= s + len) {
                        int sl = ((body[q + 2] & 255) << 8) | (body[q + 3] & 255);
                        if ((body[q] & 255) == 0x51 && sl == 4) { long m = be32(body, q + 4); if (m > 0) peerMax = (int) Math.min(m, 1 << 20); }
                        q += 4 + sl;
                    }
                }
                p = s + len;
            }
        }

        PC accepted(String abs) {
            for (PC p : pcs) if (p.abs.equals(abs) && p.result == 0) return p;
            return null;
        }

        void pdu(int type, byte[] body) throws IOException {
            out.write(type); out.write(0);
            out.write((body.length >>> 24) & 255); out.write((body.length >>> 16) & 255); out.write((body.length >>> 8) & 255); out.write(body.length & 255);
            out.write(body);
            out.flush();
        }

        byte[] readPdu(int[] type) throws IOException {
            int t;
            long waitStart = System.currentTimeMillis();
            while (true) {
                try { t = in.read(); break; }
                catch (java.net.SocketTimeoutException e) {
                    // during a retrieve, silence is normal for a while; stop at 30 minutes or when the user cancels
                    if (patient != null && !patient.cancel && System.currentTimeMillis() - waitStart < 30 * 60 * 1000L) continue;
                    throw new DimseException("The PACS stopped answering (timed out).");
                }
            }
            if (t < 0) throw new DimseException("The PACS closed the connection.");
            in.read();
            int len = in.readInt();
            // we ask for PDUs of 64 KB; up to 16 MB is tolerated from peers that ignore that, anything larger is damage
            if (len < 0 || len > (16 << 20)) throw new DimseException("Damaged answer from the PACS (PDU length " + len + ").");
            byte[] b = new byte[len];
            in.readFully(b);
            type[0] = t;
            return b;
        }

        /** Sends one message: command, then the data set (if any), split into PDVs that fit the peer's PDU size. */
        void send(int pcId, byte[] cmd, byte[] data) throws IOException {
            fragments(pcId, cmd, true);
            if (data != null) fragments(pcId, data, false);
        }

        void fragments(int pcId, byte[] b, boolean command) throws IOException {
            int max = Math.max(256, peerMax - 6 - 6);
            int off = 0;
            do {
                int n = Math.min(max, b.length - off);
                boolean last = off + n >= b.length;
                ByteArrayOutputStream pdv = new ByteArrayOutputStream(n + 12);
                u32be(pdv, n + 2);
                pdv.write(pcId);
                pdv.write((command ? 1 : 0) | (last ? 2 : 0));
                pdv.write(b, off, n);
                pdu(4, pdv.toByteArray());
                off += n;
            } while (off < b.length);
        }

        /** Reads one whole message (command and, when present, its data set). Answers a release request with RP and returns null. */
        Msg receive() throws IOException {
            Msg m = new Msg();
            ByteArrayOutputStream cmd = new ByteArrayOutputStream(), data = null;
            boolean cmdDone = false;
            while (true) {
                int[] type = new int[1];
                byte[] body = readPdu(type);
                if (type[0] == 5) { pdu(6, new byte[4]); return null; }
                if (type[0] == 7) throw new DimseException("The PACS aborted the connection.");
                if (type[0] == 6) return null;
                if (type[0] != 4) throw new DimseException("Unexpected message from the PACS (PDU type " + type[0] + ").");
                int p = 0;
                while (p + 6 <= body.length) {
                    int len = (int) be32(body, p);
                    if (len < 2 || (long) p + 4 + len > body.length) throw new DimseException("Damaged message from the PACS (PDV length " + len + ").");
                    m.pc = body[p + 4] & 255;
                    int hdr = body[p + 5] & 255;
                    boolean isCmd = (hdr & 1) != 0, last = (hdr & 2) != 0;
                    if (isCmd) { cmd.write(body, p + 6, len - 2); if (last) cmdDone = true; }
                    else {
                        if (data == null) data = new ByteArrayOutputStream();
                        if ((long) data.size() + len > MAX_DATA) throw new DimseException("An object from the PACS is larger than " + (MAX_DATA >> 20) + " MB, too large to receive on this device.");
                        data.write(body, p + 6, len - 2);
                        if (last) { m.cmd = parseCmd(cmd.toByteArray()); m.data = data.toByteArray(); return m; } }
                    p += 4 + len;
                }
                if (cmdDone && data == null) {
                    m.cmd = parseCmd(cmd.toByteArray());
                    if (!m.hasData()) return m;
                }
            }
        }

        void release() {
            try {
                pdu(5, new byte[4]);
                int[] t = new int[1];
                sock.setSoTimeout(3000);
                for (int i = 0; i < 4; i++) { readPdu(t); if (t[0] == 6) break; }
            } catch (Exception ignored) { }
            close();
        }

        public void close() { try { sock.close(); } catch (Exception ignored) { } }
    }

    // =====================================================================================================
    // Encoding helpers
    // =====================================================================================================
    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
    static byte[] ae(String s) {
        byte[] b = new byte[16];
        java.util.Arrays.fill(b, (byte) ' ');
        byte[] v = (s == null ? "" : s.trim()).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(v, 0, b, 0, Math.min(16, v.length));
        return b;
    }
    static void item(ByteArrayOutputStream b, int type, byte[] v) { b.write(type); b.write(0); u16be(b, v.length); b.write(v, 0, v.length); }
    static void u16be(ByteArrayOutputStream b, int v) { b.write((v >>> 8) & 255); b.write(v & 255); }
    static void u32be(ByteArrayOutputStream b, long v) { b.write((int) (v >>> 24) & 255); b.write((int) (v >>> 16) & 255); b.write((int) (v >>> 8) & 255); b.write((int) v & 255); }
    static long be32(byte[] b, int o) { return ((b[o] & 255L) << 24) | ((b[o + 1] & 255L) << 16) | ((b[o + 2] & 255L) << 8) | (b[o + 3] & 255L); }
    static String str(byte[] b, int o, int n) { return new String(b, o, n, StandardCharsets.US_ASCII).replace("\0", "").trim(); }
    static int us(byte[] v) { return v == null || v.length < 2 ? 0 : (v[0] & 255) | ((v[1] & 255) << 8); }

    /** An implicit-VR little-endian element. Strings are padded to even length (UIDs with a NUL, others with a space). */
    static void el(ByteArrayOutputStream b, int tag, byte[] v) {
        b.write((tag >>> 16) & 255); b.write((tag >>> 24) & 255); b.write(tag & 255); b.write((tag >>> 8) & 255);
        int n = v.length;
        b.write(n & 255); b.write((n >>> 8) & 255); b.write((n >>> 16) & 255); b.write((n >>> 24) & 255);
        b.write(v, 0, n);
    }
    static byte[] uid(String s) { byte[] v = ascii(s); if (v.length % 2 == 1) { v = java.util.Arrays.copyOf(v, v.length + 1); } return v; }
    static byte[] text(String s) { byte[] v = s.getBytes(StandardCharsets.ISO_8859_1); if (v.length % 2 == 1) { v = java.util.Arrays.copyOf(v, v.length + 1); v[v.length - 1] = ' '; } return v; }
    static byte[] u16le(int v) { return new byte[]{(byte) v, (byte) (v >>> 8)}; }

    /** A command set from tag → value, with Command Group Length first. */
    static byte[] command(TreeMap<Integer, byte[]> els) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (Map.Entry<Integer, byte[]> e : els.entrySet()) el(body, e.getKey(), e.getValue());
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int len = body.size();
        el(b, 0x00000000, new byte[]{(byte) len, (byte) (len >>> 8), (byte) (len >>> 16), (byte) (len >>> 24)});
        b.write(body.toByteArray(), 0, len);
        return b.toByteArray();
    }

    static Map<Integer, byte[]> parseCmd(byte[] b) {
        Map<Integer, byte[]> m = new LinkedHashMap<>();
        int p = 0;
        while (p + 8 <= b.length) {
            int g = (b[p] & 255) | ((b[p + 1] & 255) << 8), e = (b[p + 2] & 255) | ((b[p + 3] & 255) << 8);
            int len = (b[p + 4] & 255) | ((b[p + 5] & 255) << 8) | ((b[p + 6] & 255) << 16) | ((b[p + 7] & 255) << 24);
            if (len < 0 || p + 8 + len > b.length) break;
            m.put((g << 16) | e, java.util.Arrays.copyOfRange(b, p + 8, p + 8 + len));
            p += 8 + len;
        }
        return m;
    }

    static String cmdStr(Map<Integer, byte[]> m, int tag) { byte[] v = m.get(tag); return v == null ? "" : str(v, 0, v.length); }

    /**
     * Reads the top-level elements of a small data set (a C-FIND identifier) as text, in implicit or explicit VR
     * little endian. Sequences are skipped.
     */
    static Map<Integer, String> readIdentifier(byte[] b, boolean explicit) {
        Map<Integer, String> m = new TreeMap<>();
        int p = 0;
        while (p + 8 <= b.length) {
            int g = (b[p] & 255) | ((b[p + 1] & 255) << 8), e = (b[p + 2] & 255) | ((b[p + 3] & 255) << 8);
            int tag = (g << 16) | e, len, hdr;
            String vr = null;
            if (explicit) {
                vr = new String(b, p + 4, 2, StandardCharsets.US_ASCII);
                if (Dicom.Parser.longVR(vr)) { len = (int) ((b[p + 8] & 255L) | ((b[p + 9] & 255L) << 8) | ((b[p + 10] & 255L) << 16) | ((b[p + 11] & 255L) << 24)); hdr = 12; }
                else { len = (b[p + 6] & 255) | ((b[p + 7] & 255) << 8); hdr = 8; }
            } else { len = (b[p + 4] & 255) | ((b[p + 5] & 255) << 8) | ((b[p + 6] & 255) << 16) | ((b[p + 7] & 255) << 24); hdr = 8; }
            if (len == -1) {   // undefined-length sequence: skip to its delimiter
                int q = p + hdr;
                int depth = 1;
                while (q + 8 <= b.length && depth > 0) {
                    int gg = (b[q] & 255) | ((b[q + 1] & 255) << 8), ee = (b[q + 2] & 255) | ((b[q + 3] & 255) << 8);
                    int l2 = (b[q + 4] & 255) | ((b[q + 5] & 255) << 8) | ((b[q + 6] & 255) << 16) | ((b[q + 7] & 255) << 24);
                    if (gg == 0xFFFE && ee == 0xE0DD) depth--;
                    q += 8 + (gg == 0xFFFE ? 0 : Math.max(0, l2));
                }
                p = q;
                continue;
            }
            if (len < 0 || p + hdr + len > b.length) break;
            if (!"SQ".equals(vr) && g != 0xFFFE) m.put(tag, new String(b, p + hdr, len, StandardCharsets.ISO_8859_1).replace("\0", "").trim());
            p += hdr + len;
        }
        return m;
    }

    static int next(Assoc a) { return a.msgId = (a.msgId % 65535) + 1; }

    static String statusText(int s) {
        if (s == 0) return "Success";
        if (s == 0xA700 || (s & 0xFF00) == 0xA700) return "The PACS is out of resources (" + hex(s) + ")";
        if (s == 0xA701 || s == 0xA702) return "The PACS couldn't send the images (" + hex(s) + ")";
        if (s == 0xA801) return "The PACS doesn't know the destination AE title. Add this computer (AE title, address, port) on the PACS";
        if (s == 0xA900) return "The query didn't match what the PACS expects (" + hex(s) + ")";
        if ((s & 0xF000) == 0xC000) return "The PACS couldn't process the request (" + hex(s) + ")";
        if (s == 0xFE00) return "Cancelled";
        if (s == 0xB000) return "Some images failed (" + hex(s) + ")";
        if (s == 0x0122) return "The PACS doesn't support this kind of image";
        if (s == 0x0124) return "Not allowed by the PACS";
        return "Status " + hex(s);
    }
    static String hex(int s) { return String.format(Locale.ROOT, "0x%04X", s); }

    // =====================================================================================================
    // C-ECHO
    // =====================================================================================================
    /** Verifies the connection; returns the round-trip time in milliseconds. */
    public static long echo(Node n) throws IOException {
        long t0 = System.currentTimeMillis();
        List<PC> want = new ArrayList<>();
        want.add(new PC(1, VERIFICATION, IMPLICIT));
        Assoc a = Assoc.open(n, want);
        try {
            PC pc = a.accepted(VERIFICATION);
            if (pc == null) throw new DimseException("The PACS accepted the connection but not the verification service (C-ECHO).");
            TreeMap<Integer, byte[]> c = new TreeMap<>();
            c.put(0x00000002, uid(VERIFICATION)); c.put(0x00000100, u16le(C_ECHO_RQ)); c.put(0x00000110, u16le(next(a))); c.put(0x00000800, u16le(0x0101));
            a.send(pc.id, command(c), null);
            Msg r = a.receive();
            if (r == null || r.field() != C_ECHO_RSP) throw new DimseException("No verification answer from the PACS.");
            if (r.status() != 0) throw new DimseException("Verification failed: " + statusText(r.status()));
        } finally { a.release(); }
        return System.currentTimeMillis() - t0;
    }

    // =====================================================================================================
    // C-FIND (study root, STUDY level)
    // =====================================================================================================
    public static final int[] STUDY_KEYS = {0x00080020, 0x00080030, 0x00080050, 0x00080061, 0x00081030, 0x00100010, 0x00100020, 0x00100030, 0x00100040, 0x0020000D, 0x00201206, 0x00201208};

    /**
     * Finds studies. match holds query values (tag → value, DICOM wildcards and date ranges allowed); every key in
     * STUDY_KEYS is returned. At most limit results (the rest are cancelled).
     */
    public static List<Map<Integer, String>> findStudies(Node n, Map<Integer, String> match, int limit, Control ctl) throws IOException {
        List<PC> want = new ArrayList<>();
        want.add(new PC(1, FIND_STUDY, EXPLICIT, IMPLICIT));
        Assoc a = Assoc.open(n, want);
        List<Map<Integer, String>> out = new ArrayList<>();
        try {
            PC pc = a.accepted(FIND_STUDY);
            if (pc == null) throw new DimseException("The PACS doesn't allow study searches (Study Root C-FIND) from this AE title.");
            boolean explicit = EXPLICIT.equals(pc.acceptedTs);
            TreeMap<Integer, String> keys = new TreeMap<>();
            for (int k : STUDY_KEYS) keys.put(k, "");
            keys.put(0x00080052, "STUDY");
            keys.put(0x00080005, "ISO_IR 192");
            if (match != null) keys.putAll(match);
            byte[] ident = identifier(keys, explicit);
            int id = next(a);
            TreeMap<Integer, byte[]> c = new TreeMap<>();
            c.put(0x00000002, uid(FIND_STUDY)); c.put(0x00000100, u16le(C_FIND_RQ)); c.put(0x00000110, u16le(id)); c.put(0x00000700, u16le(0)); c.put(0x00000800, u16le(0x0000));
            a.send(pc.id, command(c), ident);
            boolean cancelled = false;
            while (true) {
                Msg r = a.receive();
                if (r == null) break;
                int st = r.status();
                if (st == 0xFF00 || st == 0xFF01) {
                    if (r.data != null && out.size() < limit) out.add(readIdentifier(r.data, explicit));
                    if (!cancelled && (out.size() >= limit || (ctl != null && ctl.cancel))) {
                        TreeMap<Integer, byte[]> cc = new TreeMap<>();
                        cc.put(0x00000100, u16le(C_CANCEL_RQ)); cc.put(0x00000120, u16le(id)); cc.put(0x00000800, u16le(0x0101));
                        a.send(pc.id, command(cc), null);
                        cancelled = true;
                    }
                    continue;
                }
                if (st != 0 && st != 0xFE00) throw new DimseException("Search failed: " + statusText(st));
                break;
            }
        } finally { a.release(); }
        return out;
    }

    /** Encodes query keys (in tag order) as a data set; text in UTF-8 (Specific Character Set ISO_IR 192). */
    static byte[] identifier(TreeMap<Integer, String> keys, boolean explicit) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (Map.Entry<Integer, String> e : keys.entrySet()) {
            int tag = e.getKey();
            String vr = vrOf(tag);
            byte[] v = e.getValue().getBytes(StandardCharsets.UTF_8);
            if (v.length % 2 == 1) { v = java.util.Arrays.copyOf(v, v.length + 1); v[v.length - 1] = (byte) (vr.equals("UI") ? 0 : ' '); }
            if (!explicit) { el(b, tag, v); continue; }
            b.write((tag >>> 16) & 255); b.write((tag >>> 24) & 255); b.write(tag & 255); b.write((tag >>> 8) & 255);
            b.write(vr.charAt(0)); b.write(vr.charAt(1));
            b.write(v.length & 255); b.write((v.length >>> 8) & 255);
            b.write(v, 0, v.length);
        }
        return b.toByteArray();
    }

    static String vrOf(int tag) {
        switch (tag) {
            case 0x00080005: return "CS";
            case 0x00080020: case 0x00100030: return "DA";
            case 0x00080030: return "TM";
            case 0x00080050: return "SH";
            case 0x00080052: case 0x00080061: case 0x00100040: return "CS";
            case 0x00081030: return "LO";
            case 0x00100010: return "PN";
            case 0x00100020: return "LO";
            case 0x0020000D: case 0x0020000E: case 0x00080018: return "UI";
            case 0x00201206: case 0x00201208: return "IS";
            default: return "LO";
        }
    }

    // =====================================================================================================
    // C-MOVE and C-GET
    // =====================================================================================================
    public static final class Retrieve { public int completed, failed, warning, remaining; public String message = ""; }

    /** Asks the PACS to send a study to destAe (usually this app's Storage SCP, which must be running and known to the PACS). */
    public static Retrieve move(Node n, String studyUid, String destAe, Progress prog, Control ctl) throws IOException {
        List<PC> want = new ArrayList<>();
        want.add(new PC(1, MOVE_STUDY, EXPLICIT, IMPLICIT));
        Assoc a = Assoc.open(n, want);
        a.patient = ctl != null ? ctl : new Control();
        Retrieve res = new Retrieve();
        try {
            PC pc = a.accepted(MOVE_STUDY);
            if (pc == null) throw new DimseException("The PACS doesn't allow retrieving (Study Root C-MOVE) from this AE title.");
            TreeMap<Integer, String> keys = new TreeMap<>();
            keys.put(0x00080052, "STUDY"); keys.put(0x0020000D, studyUid);
            int id = next(a);
            TreeMap<Integer, byte[]> c = new TreeMap<>();
            c.put(0x00000002, uid(MOVE_STUDY)); c.put(0x00000100, u16le(C_MOVE_RQ)); c.put(0x00000110, u16le(id)); c.put(0x00000600, text(pad16(destAe)));
            c.put(0x00000700, u16le(0)); c.put(0x00000800, u16le(0x0000));
            a.send(pc.id, command(c), identifier(keys, EXPLICIT.equals(pc.acceptedTs)));
            boolean cancelSent = false;
            while (true) {
                Msg r = a.receive();
                if (r == null) break;
                counts(r, res);
                int st = r.status();
                if (st == 0xFF00) {
                    if (prog != null) prog.update(res.completed + res.failed, res.completed + res.failed + res.remaining, "Retrieving");
                    if (ctl != null && ctl.cancel && !cancelSent) {
                        TreeMap<Integer, byte[]> cc = new TreeMap<>();
                        cc.put(0x00000100, u16le(C_CANCEL_RQ)); cc.put(0x00000120, u16le(id)); cc.put(0x00000800, u16le(0x0101));
                        a.send(pc.id, command(cc), null);
                        cancelSent = true;
                    }
                    continue;
                }
                res.message = statusText(st);
                if (st != 0 && st != 0xB000 && st != 0xFE00) throw new DimseException("Retrieve failed: " + res.message);
                break;
            }
        } finally { a.release(); }
        return res;
    }

    static void counts(Msg r, Retrieve res) {
        if (r.cmd.containsKey(0x00001020)) res.remaining = us(r.cmd.get(0x00001020));
        if (r.cmd.containsKey(0x00001021)) res.completed = us(r.cmd.get(0x00001021));
        if (r.cmd.containsKey(0x00001022)) res.failed = us(r.cmd.get(0x00001022));
        if (r.cmd.containsKey(0x00001023)) res.warning = us(r.cmd.get(0x00001023));
    }

    static String pad16(String s) { return s == null ? "" : s.trim(); }

    /** Receives files; returns false to refuse one (it is then reported as failed). */
    public interface Sink { boolean store(File f) throws Exception; }

    /**
     * Retrieves a study over the same connection (C-GET): the PACS sends each image back to us as a C-STORE. No
     * firewall opening or AE registration for this computer is needed, but not every PACS supports it.
     */
    public static Retrieve get(Node n, String studyUid, File tmpDir, Sink sink, Progress prog, Control ctl) throws IOException {
        List<PC> want = new ArrayList<>();
        want.add(new PC(1, GET_STUDY, EXPLICIT, IMPLICIT));
        int id = 3;
        for (String sop : STORAGE) {
            PC p = new PC(id, sop, GET_TS);
            p.scpRole = true;
            want.add(p);
            id += 2;
        }
        Assoc a = Assoc.open(n, want);
        a.patient = ctl != null ? ctl : new Control();
        Retrieve res = new Retrieve();
        try {
            PC pc = a.accepted(GET_STUDY);
            if (pc == null) throw new DimseException("The PACS doesn't support retrieving over the same connection (C-GET). Use C-MOVE instead.");
            TreeMap<Integer, String> keys = new TreeMap<>();
            keys.put(0x00080052, "STUDY"); keys.put(0x0020000D, studyUid);
            int mid = next(a);
            TreeMap<Integer, byte[]> c = new TreeMap<>();
            c.put(0x00000002, uid(GET_STUDY)); c.put(0x00000100, u16le(C_GET_RQ)); c.put(0x00000110, u16le(mid)); c.put(0x00000700, u16le(0)); c.put(0x00000800, u16le(0x0000));
            a.send(pc.id, command(c), identifier(keys, EXPLICIT.equals(pc.acceptedTs)));
            boolean cancelSent = false;
            while (true) {
                Msg r = a.receive();
                if (r == null) break;
                if (r.field() == C_STORE_RQ) { onStore(a, r, tmpDir, sink, res); if (prog != null) prog.update(res.completed, res.completed + res.remaining, "Receiving"); continue; }
                counts(r, res);
                int st = r.status();
                if (st == 0xFF00) {
                    if (ctl != null && ctl.cancel && !cancelSent) {
                        TreeMap<Integer, byte[]> cc = new TreeMap<>();
                        cc.put(0x00000100, u16le(C_CANCEL_RQ)); cc.put(0x00000120, u16le(mid)); cc.put(0x00000800, u16le(0x0101));
                        a.send(pc.id, command(cc), null);
                        cancelSent = true;
                    }
                    continue;
                }
                res.message = statusText(st);
                if (st != 0 && st != 0xB000 && st != 0xFE00) throw new DimseException("Retrieve failed: " + res.message);
                break;
            }
        } finally { a.release(); }
        return res;
    }

    /** Handles an incoming C-STORE: writes a Part 10 file, hands it to the sink, answers with a status. */
    static void onStore(Assoc a, Msg r, File tmpDir, Sink sink, Retrieve res) throws IOException {
        String sop = cmdStr(r.cmd, 0x00000002), inst = cmdStr(r.cmd, 0x00001000);
        String ts = null;
        for (PC p : a.pcs) if (p.id == r.pc) ts = p.acceptedTs;
        int status = 0;
        try {
            File f = File.createTempFile("insula-rx", ".dcm", tmpDir);
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(part10(sop, inst, ts == null ? IMPLICIT : ts, a.sock.getInetAddress().getHostAddress())); o.write(r.data == null ? new byte[0] : r.data); }
            if (!sink.store(f)) status = 0xC000;
        } catch (Exception e) { status = 0xA700; }
        if (res != null) { if (status == 0) res.completed++; else res.failed++; }
        TreeMap<Integer, byte[]> c = new TreeMap<>();
        c.put(0x00000002, uid(sop)); c.put(0x00000100, u16le(C_STORE_RSP)); c.put(0x00000120, cmdRaw(r.cmd, 0x00000110)); c.put(0x00000800, u16le(0x0101));
        c.put(0x00000900, u16le(status)); c.put(0x00001000, uid(inst));
        a.send(r.pc, command(c), null);
    }

    static byte[] cmdRaw(Map<Integer, byte[]> m, int tag) { byte[] v = m.get(tag); return v == null ? u16le(0) : v; }

    /** Preamble, DICM, and the file meta group for a received data set. */
    static byte[] part10(String sop, String inst, String ts, String source) {
        ByteArrayOutputStream g = new ByteArrayOutputStream();
        metaEl(g, 0x00020001, "OB", new byte[]{0, 1});
        metaEl(g, 0x00020002, "UI", uid(sop));
        metaEl(g, 0x00020003, "UI", uid(inst));
        metaEl(g, 0x00020010, "UI", uid(ts));
        metaEl(g, 0x00020012, "UI", uid(IMPL_CLASS));
        metaEl(g, 0x00020013, "SH", text(IMPL_VERSION));
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(new byte[128], 0, 128);
        b.write('D'); b.write('I'); b.write('C'); b.write('M');
        int len = g.size();
        metaEl(b, 0x00020000, "UL", new byte[]{(byte) len, (byte) (len >>> 8), (byte) (len >>> 16), (byte) (len >>> 24)});
        b.write(g.toByteArray(), 0, len);
        return b.toByteArray();
    }

    static void metaEl(ByteArrayOutputStream b, int tag, String vr, byte[] v) {
        b.write((tag >>> 16) & 255); b.write((tag >>> 24) & 255); b.write(tag & 255); b.write((tag >>> 8) & 255);
        b.write(vr.charAt(0)); b.write(vr.charAt(1));
        if (vr.equals("OB")) { b.write(0); b.write(0); b.write(v.length & 255); b.write((v.length >>> 8) & 255); b.write((v.length >>> 16) & 255); b.write((v.length >>> 24) & 255); }
        else { b.write(v.length & 255); b.write((v.length >>> 8) & 255); }
        b.write(v, 0, v.length);
    }

    // =====================================================================================================
    // C-STORE SCU
    // =====================================================================================================
    public static final class Sent { public int sent, failed; public final List<File> failedFiles = new ArrayList<>(); public String message = ""; }

    /** Sends files. Each SOP class / transfer syntax pair in the files is proposed as-is (no transcoding). */
    public static Sent store(Node n, List<File> files, Progress prog, Control ctl) throws IOException {
        Sent out = new Sent();
        // Read headers to learn SOP class, instance and transfer syntax.
        LinkedHashMap<String, PC> wanted = new LinkedHashMap<>();
        List<Object[]> items = new ArrayList<>();
        int id = 1;
        for (File f : files) {
            try {
                byte[] head = Library.readFile(f);
                Dicom.DataSet ds = Dicom.parse(head);
                String sop = ds.str(0x00020002).isEmpty() ? ds.str(0x00080016) : ds.str(0x00020002);
                String inst = ds.str(0x00020003).isEmpty() ? ds.str(0x00080018) : ds.str(0x00020003);
                String ts = ds.transferSyntax;
                if (sop.isEmpty() || inst.isEmpty() || ds.deflated) { out.failed++; out.failedFiles.add(f); continue; }
                String key = sop + "|" + ts;
                if (!wanted.containsKey(key)) {
                    if (id > 255) { out.failed++; out.failedFiles.add(f); continue; }
                    wanted.put(key, ts.equals(EXPLICIT) || ts.equals(IMPLICIT) ? new PC(id, sop, EXPLICIT, IMPLICIT) : new PC(id, sop, ts));
                    id += 2;
                }
                items.add(new Object[]{f, sop, inst, ts, key});
            } catch (Exception e) { out.failed++; out.failedFiles.add(f); }
        }
        if (items.isEmpty()) { out.message = "Nothing to send."; return out; }
        Assoc a = Assoc.open(n, new ArrayList<>(wanted.values()));
        try {
            int done = 0;
            for (Object[] it : items) {
                while (ctl != null && ctl.paused && !ctl.cancel) { try { Thread.sleep(200); } catch (InterruptedException e) { break; } }
                File f = (File) it[0];
                if (ctl != null && ctl.cancel) { out.failed++; out.failedFiles.add(f); continue; }
                PC pc = wanted.get((String) it[4]);
                if (pc == null || pc.result != 0) { out.failed++; out.failedFiles.add(f); if (out.message.isEmpty()) out.message = "The PACS didn't accept some kinds of images (" + it[1] + ")."; continue; }
                byte[] data = Library.readFile(f);
                Dicom.DataSet ds;
                try { ds = Dicom.parse(data); } catch (Exception e) { out.failed++; out.failedFiles.add(f); continue; }
                byte[] body = dataSetBytes(data, ds, pc.acceptedTs);
                if (body == null) { out.failed++; out.failedFiles.add(f); continue; }
                TreeMap<Integer, byte[]> c = new TreeMap<>();
                c.put(0x00000002, uid((String) it[1])); c.put(0x00000100, u16le(C_STORE_RQ)); c.put(0x00000110, u16le(next(a))); c.put(0x00000700, u16le(0));
                c.put(0x00000800, u16le(0x0000)); c.put(0x00001000, uid((String) it[2]));
                a.send(pc.id, command(c), body);
                Msg r = a.receive();
                if (r == null) throw new DimseException("The PACS ended the connection while sending.");
                int st = r.status();
                if (st == 0 || (st & 0xF000) == 0xB000) out.sent++;
                else { out.failed++; out.failedFiles.add(f); if (out.message.isEmpty()) out.message = statusText(st); }
                done++;
                if (prog != null) prog.update(done, items.size(), "Sending");
            }
        } finally { a.release(); }
        return out;
    }

    /** The data set after the file meta group, converted from explicit to implicit VR LE when that's what was accepted. */
    static byte[] dataSetBytes(byte[] file, Dicom.DataSet ds, String acceptedTs) {
        int start = 0;
        if (file.length >= 132 && file[128] == 'D' && file[129] == 'I' && file[130] == 'C' && file[131] == 'M') start = 132;
        int p = start;
        while (p + 8 <= file.length && ((file[p] & 255) | ((file[p + 1] & 255) << 8)) == 0x0002) {
            String vr = new String(file, p + 4, 2, StandardCharsets.US_ASCII);
            int len, hdr;
            if (Dicom.Parser.longVR(vr)) { len = (file[p + 8] & 255) | ((file[p + 9] & 255) << 8) | ((file[p + 10] & 255) << 16) | ((file[p + 11] & 255) << 24); hdr = 12; }
            else { len = (file[p + 6] & 255) | ((file[p + 7] & 255) << 8); hdr = 8; }
            p += hdr + len;
        }
        byte[] body = java.util.Arrays.copyOfRange(file, p, file.length);
        if (acceptedTs == null || acceptedTs.equals(ds.transferSyntax)) return body;
        if (ds.transferSyntax.equals(EXPLICIT) && acceptedTs.equals(IMPLICIT)) return explicitToImplicit(body);
        return null;
    }

    /** Re-encodes an explicit VR little-endian data set as implicit VR (headers only; values and sequences are copied). */
    static byte[] explicitToImplicit(byte[] b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(b.length + 1024);
        convert(b, 0, b.length, o);
        return o.toByteArray();
    }

    static int convert(byte[] b, int p, int end, ByteArrayOutputStream o) {
        while (p + 8 <= end) {
            int g = (b[p] & 255) | ((b[p + 1] & 255) << 8), e = (b[p + 2] & 255) | ((b[p + 3] & 255) << 8);
            if (g == 0xFFFE) {   // item / delimiters
                int len = (b[p + 4] & 255) | ((b[p + 5] & 255) << 8) | ((b[p + 6] & 255) << 16) | ((b[p + 7] & 255) << 24);
                o.write(b, p, 8);
                p += 8;
                if (e == 0xE000) {
                    if (len == -1) { p = convert(b, p, end, o); }
                    else { ByteArrayOutputStream it = new ByteArrayOutputStream(); convert(b, p, p + len, it); patchLen(o, it.size()); o.write(it.toByteArray(), 0, it.size()); p += len; }
                } else if (e == 0xE00D || e == 0xE0DD) return p;
                continue;
            }
            String vr = new String(b, p + 4, 2, StandardCharsets.US_ASCII);
            int len, hdr;
            if (Dicom.Parser.longVR(vr)) { len = (b[p + 8] & 255) | ((b[p + 9] & 255) << 8) | ((b[p + 10] & 255) << 16) | ((b[p + 11] & 255) << 24); hdr = 12; }
            else { len = (b[p + 6] & 255) | ((b[p + 7] & 255) << 8); hdr = 8; }
            o.write(b, p, 4);
            if (vr.equals("SQ")) {
                if (len == -1) { o.write(0xFF); o.write(0xFF); o.write(0xFF); o.write(0xFF); p = convert(b, p + hdr, end, o); }
                else { ByteArrayOutputStream sq = new ByteArrayOutputStream(); convert(b, p + hdr, p + hdr + len, sq); int n = sq.size(); o.write(n & 255); o.write((n >>> 8) & 255); o.write((n >>> 16) & 255); o.write((n >>> 24) & 255); o.write(sq.toByteArray(), 0, n); p += hdr + len; }
                continue;
            }
            if (len == -1) return -1;   // encapsulated pixel data can't be implicit
            o.write(len & 255); o.write((len >>> 8) & 255); o.write((len >>> 16) & 255); o.write((len >>> 24) & 255);
            o.write(b, p + hdr, len);
            p += hdr + len;
        }
        return p;
    }

    /** Rewrites the length of the item header just written (the last 4 bytes) to n. */
    static void patchLen(ByteArrayOutputStream o, int n) {
        byte[] all = o.toByteArray();
        int k = all.length - 4;
        all[k] = (byte) n; all[k + 1] = (byte) (n >>> 8); all[k + 2] = (byte) (n >>> 16); all[k + 3] = (byte) (n >>> 24);
        o.reset();
        o.write(all, 0, all.length);
    }

    // =====================================================================================================
    // Storage SCP (receives C-STORE and answers C-ECHO)
    // =====================================================================================================
    public interface ScpListener { void received(File f, String callingAe); void error(String msg); }

    public static final class Scp {
        final String aeTitle;
        final int port;
        final File tmpDir;
        final Sink sink;
        final ScpListener listener;
        ServerSocket server;
        volatile boolean running;
        public volatile int received;

        /** Receive over TLS (and require the sender's certificate) when set before start(). */
        javax.net.ssl.SSLServerSocketFactory tls;
        /**
         * Senders allowed to store here: calling AE titles (upper case) or IP addresses. Empty: anyone who uses the
         * right called AE title, as classic DICOM does; a list stops other computers on the network adding studies.
         */
        public volatile java.util.Set<String> allowed = java.util.Collections.emptySet();
        /** At most this many senders at once; more are turned away (a flood would otherwise start a thread each). */
        static final int MAX_CONN = 8;
        final java.util.concurrent.atomic.AtomicInteger conns = new java.util.concurrent.atomic.AtomicInteger();

        public Scp(String aeTitle, int port, File tmpDir, Sink sink, ScpListener l) { this.aeTitle = aeTitle; this.port = port; this.tmpDir = tmpDir; this.sink = sink; this.listener = l; }

        public void start() throws IOException {
            if (tls != null) {
                javax.net.ssl.SSLServerSocket ss = (javax.net.ssl.SSLServerSocket) tls.createServerSocket();
                ss.setNeedClientAuth(true);
                Tls.protocols(ss);
                server = ss;
            } else server = new ServerSocket();
            server.setReuseAddress(true);
            try { server.bind(new InetSocketAddress(port)); }
            catch (IOException e) { throw new DimseException("Can't receive on port " + port + " (" + e.getMessage() + "). Another program may be using it; ports below 1024 need administrator rights on Mac and Linux."); }
            running = true;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    while (running) {
                        try {
                            final Socket s = server.accept();
                            if (conns.get() >= MAX_CONN) { try { s.close(); } catch (IOException ignored) { } continue; }
                            conns.incrementAndGet();
                            Thread w = new Thread(new Runnable() { public void run() { try { serve(s); } finally { conns.decrementAndGet(); } } }, "insula-scp-conn");
                            w.setDaemon(true);
                            w.start();
                        } catch (IOException e) { if (running && listener != null) listener.error(e.getMessage()); }
                    }
                }
            }, "insula-scp");
            t.setDaemon(true);
            t.start();
        }

        public void stop() { running = false; try { if (server != null) server.close(); } catch (Exception ignored) { } }
        public boolean isRunning() { return running; }

        void serve(Socket s) {
            Assoc a = null;
            try {
                s.setSoTimeout(60000);
                a = new Assoc(s);
                int[] type = new int[1];
                byte[] rq = a.readPdu(type);
                if (type[0] != 1) { a.close(); return; }
                String called = str(rq, 4, 16), calling = str(rq, 20, 16);
                if (!called.equalsIgnoreCase(aeTitle.trim())) { reject(a, 1, 1, 7); return; }
                java.util.Set<String> ok = allowed;
                String ip = s.getInetAddress() == null ? "" : s.getInetAddress().getHostAddress();
                if (!ok.isEmpty() && !ok.contains(calling.trim().toUpperCase(java.util.Locale.ROOT)) && !ok.contains(ip)) {
                    reject(a, 1, 1, 3);   // calling AE title not recognised
                    if (listener != null) listener.error("Refused " + calling.trim() + " at " + ip + ": not in the list of allowed senders.");
                    return;
                }
                accept(a, rq, called, calling);
                while (true) {
                    Msg m = a.receive();
                    if (m == null) break;
                    if (m.field() == C_ECHO_RQ) {
                        TreeMap<Integer, byte[]> c = new TreeMap<>();
                        c.put(0x00000002, uid(VERIFICATION)); c.put(0x00000100, u16le(C_ECHO_RSP)); c.put(0x00000120, cmdRaw(m.cmd, 0x00000110)); c.put(0x00000800, u16le(0x0101)); c.put(0x00000900, u16le(0));
                        a.send(m.pc, command(c), null);
                    } else if (m.field() == C_STORE_RQ) {
                        final String cal = calling;
                        onStore(a, m, tmpDir, new Sink() {
                            public boolean store(File f) throws Exception { boolean ok = sink.store(f); if (ok) { received++; if (listener != null) listener.received(f, cal); } return ok; }
                        }, null);
                    } else {
                        TreeMap<Integer, byte[]> c = new TreeMap<>();
                        c.put(0x00000100, u16le(m.field() | 0x8000)); c.put(0x00000120, cmdRaw(m.cmd, 0x00000110)); c.put(0x00000800, u16le(0x0101)); c.put(0x00000900, u16le(0x0211));
                        a.send(m.pc, command(c), null);
                    }
                }
            } catch (Exception e) {
                if (listener != null && !(e instanceof java.net.SocketException)) listener.error(e.getMessage());
            } finally { if (a != null) a.close(); }
        }

        void reject(Assoc a, int result, int source, int reason) throws IOException { a.pdu(3, new byte[]{0, (byte) result, (byte) source, (byte) reason}); a.close(); }

        /** Accepts verification and every storage class proposed, with the first transfer syntax Insula can read. */
        void accept(Assoc a, byte[] rq, String called, String calling) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            u16be(b, 1); u16be(b, 0);
            b.write(ae(called), 0, 16); b.write(ae(calling), 0, 16);
            b.write(new byte[32], 0, 32);
            item(b, 0x10, ascii(APP_CONTEXT));
            int p = 68;
            while (p + 4 <= rq.length) {
                int it = rq[p] & 255, len = ((rq[p + 2] & 255) << 8) | (rq[p + 3] & 255), s0 = p + 4;
                if (it == 0x20) {
                    int id = rq[s0] & 255;
                    String abs = null;
                    List<String> tss = new ArrayList<>();
                    int q = s0 + 4;
                    while (q + 4 <= s0 + len) {
                        int sl = ((rq[q + 2] & 255) << 8) | (rq[q + 3] & 255);
                        if ((rq[q] & 255) == 0x30) abs = str(rq, q + 4, sl);
                        else if ((rq[q] & 255) == 0x40) tss.add(str(rq, q + 4, sl));
                        q += 4 + sl;
                    }
                    String pick = null;
                    boolean storage = abs != null && (abs.equals(VERIFICATION) || abs.startsWith("1.2.840.10008.5.1.4.1.1."));
                    if (storage) for (String r : READABLE) if (tss.contains(r)) { pick = r; break; }
                    ByteArrayOutputStream pc = new ByteArrayOutputStream();
                    pc.write(id); pc.write(0); pc.write(pick != null ? 0 : storage ? 4 : 3); pc.write(0);
                    item(pc, 0x40, ascii(pick != null ? pick : IMPLICIT));
                    item(b, 0x21, pc.toByteArray());
                    PC rec = new PC(id, abs == null ? "" : abs);
                    rec.result = pick != null ? 0 : 3;
                    rec.acceptedTs = pick;
                    a.pcs.add(rec);
                } else if (it == 0x50) {
                    int q = s0;
                    while (q + 4 <= s0 + len) {
                        int sl = ((rq[q + 2] & 255) << 8) | (rq[q + 3] & 255);
                        if ((rq[q] & 255) == 0x51 && sl == 4) { long m = be32(rq, q + 4); if (m > 0) a.peerMax = (int) Math.min(m, 1 << 20); }
                        q += 4 + sl;
                    }
                }
                p = s0 + len;
            }
            ByteArrayOutputStream ui = new ByteArrayOutputStream();
            ByteArrayOutputStream ml = new ByteArrayOutputStream(); u32be(ml, Assoc.OUR_MAX); item(ui, 0x51, ml.toByteArray());
            item(ui, 0x52, ascii(IMPL_CLASS));
            item(ui, 0x55, IMPL_VERSION.getBytes(StandardCharsets.US_ASCII));
            item(b, 0x50, ui.toByteArray());
            a.pdu(2, b.toByteArray());
        }
    }

    /** Reads a stream fully (for tests and small transfers). */
    static byte[] readAll(InputStream in) throws IOException { return Library.readAll(in); }
}
