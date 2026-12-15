/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Platform services for the desktop test suite (selected with -Dinsula.platform). */
public class TestPlatform extends Platform {
    final File dir = new File(System.getProperty("work", "tests/.work"), "prefs");
    final Map<String, KV> stores = new HashMap<>();

    public synchronized KV prefs(String name) {
        KV k = stores.get(name);
        if (k == null) { k = new FileKV(new File(dir, name + ".json")); stores.put(name, k); }
        return k;
    }

    public int[] decodeJpeg(byte[] data, int[] wh) {
        if (Boolean.getBoolean("insula.test.noPlatformJpeg")) return null;
        try {
            java.awt.image.BufferedImage im = javax.imageio.ImageIO.read(new ByteArrayInputStream(data));
            if (im == null) return null;
            wh[0] = im.getWidth(); wh[1] = im.getHeight();
            return im.getRGB(0, 0, wh[0], wh[1], null, 0, wh[0]);
        } catch (Exception e) { return null; }
    }

    // Tests check that secrets round-trip and aren't stored as plain text; real apps use the Android Keystore or a key file.
    public String encrypt(String plain) { return plain == null || plain.isEmpty() ? "" : "t:" + B64.encode(plain.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
    public String decrypt(String s) { return s == null || !s.startsWith("t:") ? "" : new String(B64.decode(s.substring(2)), java.nio.charset.StandardCharsets.UTF_8); }

    public Object makeImage(int[] argb, int w, int h) { return argb; }

    /** Video through the system's ffmpeg when -Dffmpeg=path is given (VideoTest). */
    @Override public int[][] decodeVideo(byte[] stream, String format, int w, int h, int maxFrames) throws Exception {
        String ff = System.getProperty("ffmpeg");
        return ff == null ? null : Ffmpeg.decode(ff, stream, format, w, h, maxFrames);
    }
}
