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
        ownerOnly(data);
        ownerOnly(cache);
        if (portable) {
            // the copy of Insula on a patient's disc or in a portable folder keeps nothing on the computer it runs on
            Runtime.getRuntime().addShutdownHook(new Thread(() -> Library.deleteTree(data)));
        }
    }

    /** True when Insula runs from a disc, a read-only folder or a folder marked portable, so data goes to a temporary folder. */
    static boolean portable;

    /** Library DICOM files and settings (transfer history with patient names) are for the user's eyes only. */
    static void ownerOnly(File f) {
        try {
            java.nio.file.Files.setPosixFilePermissions(f.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString(f.isDirectory() ? "rwx------" : "rw-------"));
        } catch (Exception ignored) { /* Windows: the user's profile folder already limits access */ }
    }

    /** The folder holding the running JAR, or null. */
    static File appDir() {
        try {
            File j = new File(DeskPlatform.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return j.isFile() ? j.getParentFile() : null;
        } catch (Exception e) { return null; }
    }

    static File portableDir() {
        File app = appDir();
        if (app == null) return null;
        boolean marked = new File(app, "insula-portable").exists() || new File(app.getParentFile() == null ? app : app.getParentFile(), "insula-portable").exists();
        boolean readOnly = !java.nio.file.Files.isWritable(app.toPath());
        if (!marked && !readOnly) return null;
        try { return java.nio.file.Files.createTempDirectory("insula-portable-").toFile(); } catch (Exception e) { return null; }
    }

    static String os() { return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT); }
    static boolean isMac() { return os().contains("mac"); }
    static boolean isLinux() { return os().contains("linux"); }
    static boolean isWindows() { return os().contains("win"); }

    static File dataDir() {
        String o = System.getProperty("insula.data");
        if (o != null && !o.isEmpty()) return new File(o);
        File p = portableDir();
        if (p != null) { portable = true; System.setProperty("insula.data", p.getPath()); return p; }
        String home = System.getProperty("user.home");
        if (isWindows()) {
            // the library stays on this computer (Local), not in the roaming profile that syncs to servers; a library
            // that already lives in Roaming is kept where it is
            String a = System.getenv("APPDATA"), l = System.getenv("LOCALAPPDATA");
            File roaming = new File(a != null ? a : home, "Insula");
            if (roaming.isDirectory() || l == null) return roaming;
            return new File(l, "Insula");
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
            // a damaged key is kept aside (never overwritten), so it can still be recovered by hand
            if (f.exists()) f.renameTo(new File(data, "secret.key.damaged-" + System.currentTimeMillis()));
            k = new byte[32];
            new SecureRandom().nextBytes(k);
            File tmp = new File(data, "secret.key.tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            try { o.write(k); o.getFD().sync(); } finally { o.close(); }
            ownerOnly(tmp);
            tmp.setReadable(false, false); tmp.setReadable(true, true);
            tmp.setWritable(false, false); tmp.setWritable(true, true);
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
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
        } catch (Exception e) { return null; }   // null tells the caller it wasn't saved (kept for this session only)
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

    /** ffmpeg on the PATH or in the usual places (Homebrew, Program Files, WinGet), or null. */
    static String ffmpeg() {
        if (ffmpegLooked) return ffmpeg;
        String exe = isWindows() ? "ffmpeg.exe" : "ffmpeg";
        List<String> dirs = new ArrayList<>();
        String path = System.getenv("PATH");
        if (path != null) for (String d : path.split(File.pathSeparator)) dirs.add(d);
        dirs.add("/opt/homebrew/bin"); dirs.add("/usr/local/bin"); dirs.add("/usr/bin");
        // not C:\\ffmpeg: any user of a shared Windows computer can create that folder and put a program there
        if (System.getenv("ProgramFiles") != null) dirs.add(System.getenv("ProgramFiles") + "\\ffmpeg\\bin");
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
