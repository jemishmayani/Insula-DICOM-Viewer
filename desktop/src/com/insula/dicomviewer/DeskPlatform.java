/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Desktop platform services. Data lives in the usual per-user folder for each system:
 * Windows %APPDATA%\Insula, macOS ~/Library/Application Support/Insula, Linux $XDG_DATA_HOME/insula (~/.local/share/insula).
 * Override with -Dinsula.data=&lt;folder&gt; (used by tests and portable installs).
 */
final class DeskPlatform extends Platform {
    final File data, cache;
    final Map<String, KV> stores = new HashMap<>();
    SecretKeySpec key;

    DeskPlatform() {
        data = dataDir();
        cache = cacheDir(data);
        data.mkdirs();
        cache.mkdirs();
    }

    static String os() { return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT); }
    static boolean isMac() { return os().contains("mac"); }
    static boolean isLinux() { return os().contains("linux"); }
    static boolean isWindows() { return os().contains("win"); }

    static File dataDir() {
        String o = System.getProperty("insula.data");
        if (o != null && !o.isEmpty()) return new File(o);
        String home = System.getProperty("user.home");
        if (isWindows()) {
            String a = System.getenv("APPDATA");
            return new File(a != null ? a : home, "Insula");
        }
        if (isMac()) return new File(home, "Library/Application Support/Insula");
        String x = System.getenv("XDG_DATA_HOME");
        return new File(x != null && !x.isEmpty() ? x : home + "/.local/share", "insula");
    }

    static File cacheDir(File data) {
        if (System.getProperty("insula.data") != null) return new File(data, "cache");
        String home = System.getProperty("user.home");
        if (isWindows()) {
            String a = System.getenv("LOCALAPPDATA");
            return a != null ? new File(a, "Insula\\cache") : new File(data, "cache");
        }
        if (isMac()) return new File(home, "Library/Caches/Insula");
        String x = System.getenv("XDG_CACHE_HOME");
        return new File(x != null && !x.isEmpty() ? x : home + "/.cache", "insula");
    }

    public synchronized KV prefs(String name) {
        KV k = stores.get(name);
        if (k == null) { k = new FileKV(new File(data, name + ".json")); stores.put(name, k); }
        return k;
    }

    public int[] decodeJpeg(byte[] bytes, int[] wh) {
        try {
            BufferedImage im = javax.imageio.ImageIO.read(new ByteArrayInputStream(bytes));
            if (im == null) return null;
            wh[0] = im.getWidth(); wh[1] = im.getHeight();
            return im.getRGB(0, 0, wh[0], wh[1], null, 0, wh[0]);
        } catch (Exception e) { return null; }
    }

    /**
     * PACS passwords and tokens are encrypted with AES-GCM using a random key kept in the user's data folder, readable
     * only by the user. This protects them in copied settings files and backups; it can't protect against someone who
     * can already read the user's own files.
     */
    synchronized SecretKeySpec key() throws Exception {
        if (key != null) return key;
        File f = new File(data, "secret.key");
        byte[] k;
        if (f.length() == 32) k = Library.readFile(f);
        else {
            k = new byte[32];
            new SecureRandom().nextBytes(k);
            FileOutputStream o = new FileOutputStream(f);
            try { o.write(k); } finally { o.close(); }
            f.setReadable(false, false); f.setReadable(true, true);
            f.setWritable(false, false); f.setWritable(true, true);
        }
        return key = new SecretKeySpec(k, "AES");
    }

    public String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        try {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return "k1:" + B64.encode(all);
        } catch (Exception e) { return ""; }
    }

    public String decrypt(String s) {
        if (s == null || !s.startsWith("k1:")) return "";
        try {
            byte[] all = B64.decode(s.substring(3));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    // ---------------- video (ffmpeg) ----------------
    static volatile String ffmpeg;
    static volatile boolean ffmpegLooked;

    /** ffmpeg on the PATH or in the usual places (Homebrew, C:\\ffmpeg), or null. */
    static String ffmpeg() {
        if (ffmpegLooked) return ffmpeg;
        String exe = isWindows() ? "ffmpeg.exe" : "ffmpeg";
        List<String> dirs = new ArrayList<>();
        String path = System.getenv("PATH");
        if (path != null) for (String d : path.split(File.pathSeparator)) dirs.add(d);
        dirs.add("/opt/homebrew/bin"); dirs.add("/usr/local/bin"); dirs.add("/usr/bin");
        dirs.add("C:\\ffmpeg\\bin"); dirs.add(System.getenv("ProgramFiles") + "\\ffmpeg\\bin");
        String local = System.getenv("LOCALAPPDATA");
        if (local != null) dirs.add(local + "\\Microsoft\\WinGet\\Links");
        for (String d : dirs) {
            if (d == null) continue;
            File f = new File(d, exe);
            if (f.isFile() && f.canExecute()) { ffmpeg = f.getAbsolutePath(); break; }
        }
        ffmpegLooked = true;
        return ffmpeg;
    }

    @Override public String videoHelp() {
        return "Insula plays DICOM video with ffmpeg, which isn't installed on this computer. Install it (Windows: winget install ffmpeg; Mac: brew install ffmpeg; Linux: your package manager), then open the video again.";
    }

    @Override public int[][] decodeVideo(byte[] stream, String format, int w, int h, int maxFrames) throws Exception {
        String ff = ffmpeg();
        return ff == null ? null : Ffmpeg.decode(ff, stream, format, w, h, maxFrames);
    }

    public Object makeImage(int[] argb, int w, int h) {
        BufferedImage b = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        b.setRGB(0, 0, w, h, argb, 0, w);
        return b;
    }
}
