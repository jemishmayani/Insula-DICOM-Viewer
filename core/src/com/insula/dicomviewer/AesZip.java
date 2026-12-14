/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Writes a password-protected ZIP with AES-256 encryption (the WinZip AE-2 format), which Windows 11 File Explorer,
 * 7-Zip, WinZip, WinRAR, macOS Archive Utility (recent versions) and The Unarchiver open. Each entry gets its own salt;
 * keys come from PBKDF2-HMAC-SHA1 (1000 rounds, as the format defines), data is deflated, encrypted with AES-CTR, and
 * authenticated with HMAC-SHA1. Entry names are stored in the clear (the format doesn't hide them), so exports use
 * neutral names (IMG00001.dcm).
 */
public final class AesZip implements java.io.Closeable {
    final OutputStream out;
    final char[] password;
    final SecureRandom rnd = new SecureRandom();
    final List<byte[]> central = new ArrayList<>();
    long offset;

    public AesZip(OutputStream out, char[] password) {
        if (password == null || password.length == 0) throw new IllegalArgumentException("A password is needed.");
        this.out = out;
        this.password = password.clone();
    }

    public void put(String name, byte[] data) throws Exception {
        byte[] nm = name.getBytes(StandardCharsets.UTF_8);
        // Deflate (raw).
        Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream bo = new ByteArrayOutputStream(Math.max(64, data.length / 2));
        byte[] buf = new byte[65536];
        while (!d.finished()) { int n = d.deflate(buf); bo.write(buf, 0, n); }
        d.end();
        byte[] comp = bo.toByteArray();
        int method = 8;
        if (comp.length >= data.length) { comp = data; method = 0; }
        // Keys.
        byte[] salt = new byte[16];
        rnd.nextBytes(salt);
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");
        byte[] km = f.generateSecret(new PBEKeySpec(password, salt, 1000, (32 + 32 + 2) * 8)).getEncoded();
        byte[] aesKey = java.util.Arrays.copyOfRange(km, 0, 32), macKey = java.util.Arrays.copyOfRange(km, 32, 64), verify = java.util.Arrays.copyOfRange(km, 64, 66);
        // AES-CTR with a little-endian counter starting at 1.
        Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"));
        byte[] enc = new byte[comp.length], ctr = new byte[16], ks = new byte[16];
        long counter = 0;
        for (int i = 0; i < comp.length; i += 16) {
            counter++;
            for (int b = 0; b < 8; b++) ctr[b] = (byte) (counter >>> (8 * b));
            ecb.doFinal(ctr, 0, 16, ks, 0);
            for (int j = 0; j < 16 && i + j < comp.length; j++) enc[i + j] = (byte) (comp[i + j] ^ ks[j]);
        }
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(macKey, "HmacSHA1"));
        byte[] auth = java.util.Arrays.copyOf(mac.doFinal(enc), 10);
        long csize = 16 + 2 + enc.length + 10;
        byte[] extra = {0x01, (byte) 0x99, 7, 0, 2, 0, 'A', 'E', 3, (byte) method, 0};
        int[] dt = dosTime();
        // Local header.
        ByteArrayOutputStream h = new ByteArrayOutputStream();
        le32(h, 0x04034b50); le16(h, 51); le16(h, 0x0001 | 0x0800); le16(h, 99); le16(h, dt[0]); le16(h, dt[1]);
        le32(h, 0); le32(h, csize); le32(h, data.length); le16(h, nm.length); le16(h, extra.length);
        h.write(nm); h.write(extra);
        byte[] lh = h.toByteArray();
        out.write(lh); out.write(salt); out.write(verify); out.write(enc); out.write(auth);
        // Central directory record.
        ByteArrayOutputStream c = new ByteArrayOutputStream();
        le32(c, 0x02014b50); le16(c, 51); le16(c, 51); le16(c, 0x0001 | 0x0800); le16(c, 99); le16(c, dt[0]); le16(c, dt[1]);
        le32(c, 0); le32(c, csize); le32(c, data.length); le16(c, nm.length); le16(c, extra.length); le16(c, 0);
        le16(c, 0); le16(c, 0); le32(c, 0); le32(c, offset);
        c.write(nm); c.write(extra);
        central.add(c.toByteArray());
        offset += lh.length + csize;
        if (offset > 0xFFFFFFFFL - (1L << 20)) throw new IOException("Encrypted ZIP over 4 GB: export fewer images at a time.");
    }

    @Override public void close() throws IOException {
        long start = offset, size = 0;
        for (byte[] c : central) { out.write(c); size += c.length; }
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        le32(e, 0x06054b50); le16(e, 0); le16(e, 0); le16(e, central.size()); le16(e, central.size());
        le32(e, size); le32(e, start); le16(e, 0);
        out.write(e.toByteArray());
        out.close();
        java.util.Arrays.fill(password, '\0');
    }

    static int[] dosTime() {
        java.util.Calendar k = java.util.Calendar.getInstance();
        int time = (k.get(java.util.Calendar.HOUR_OF_DAY) << 11) | (k.get(java.util.Calendar.MINUTE) << 5) | (k.get(java.util.Calendar.SECOND) / 2);
        int date = ((k.get(java.util.Calendar.YEAR) - 1980) << 9) | ((k.get(java.util.Calendar.MONTH) + 1) << 5) | k.get(java.util.Calendar.DAY_OF_MONTH);
        return new int[]{time, date};
    }

    static void le16(ByteArrayOutputStream o, int v) { o.write(v & 255); o.write((v >>> 8) & 255); }
    static void le32(ByteArrayOutputStream o, long v) { for (int i = 0; i < 4; i++) o.write((int) (v >>> (8 * i)) & 255); }
}
