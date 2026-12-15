/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

/**
 * What the shared core needs from the app it runs in (Android or desktop): settings storage, baseline JPEG
 * decoding, secret encryption, and platform images for thumbnails. Each app installs its own at startup.
 */
public abstract class Platform {
    private static volatile Platform current;

    public static Platform get() {
        Platform p = current;
        if (p != null) return p;
        // Command-line tools and tests can name an implementation with -Dinsula.platform=<class name>.
        String cls = System.getProperty("insula.platform");
        if (cls != null) {
            synchronized (Platform.class) {
                if (current == null) {
                    try { current = (Platform) Class.forName(cls).getDeclaredConstructor().newInstance(); }
                    catch (Exception e) { throw new IllegalStateException("Can't create platform " + cls + ": " + e); }
                }
                return current;
            }
        }
        throw new IllegalStateException("Platform not initialised");
    }

    public static void set(Platform p) { current = p; }

    /** A named settings store: "insula" for preferences, "insula_store" for albums, profiles, and history. */
    public abstract KV prefs(String name);

    /** Decodes an 8-bit baseline JPEG to ARGB pixels; wh receives {width, height}. Returns null if it can't. */
    public abstract int[] decodeJpeg(byte[] data, int[] wh);

    /** Protects a secret (PACS password or token) for storage on this device. */
    public abstract String encrypt(String plain);

    public abstract String decrypt(String stored);

    /** Wraps ARGB pixels in the platform's image type (Android Bitmap, desktop BufferedImage). */
    public abstract Object makeImage(int[] argb, int w, int h);

    /**
     * Decodes a compressed video stream (MPEG-2, H.264, HEVC) into RGB frames (0xRRGGBB per pixel, w × h each), using
     * a decoder the platform has. Default: none (null). The computer uses ffmpeg when it's installed.
     */
    public int[][] decodeVideo(byte[] stream, String format, int w, int h, int maxFrames) throws Exception { return null; }

    /** A short note on how to enable video decoding on this platform, or null. */
    public String videoHelp() { return null; }
}
