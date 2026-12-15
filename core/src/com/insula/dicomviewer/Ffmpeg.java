/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.util.ArrayList;
import java.util.List;

/** Decodes DICOM video (MPEG-2, H.264, HEVC elementary streams) to RGB frames by piping it through an ffmpeg program. */
final class Ffmpeg {
    private Ffmpeg() { }

    static int[][] decode(String ff, final byte[] stream, String format, int w, int h, int maxFrames) throws Exception {
        final Process p = new ProcessBuilder(ff, "-v", "error", "-f", format, "-i", "pipe:0", "-frames:v", String.valueOf(maxFrames),
                "-s", w + "x" + h, "-f", "rawvideo", "-pix_fmt", "rgb24", "pipe:1").start();
        Thread feed = new Thread(new Runnable() { public void run() { try { java.io.OutputStream o = p.getOutputStream(); o.write(stream); o.close(); } catch (Exception ignored) { } } }, "insula-ffmpeg-in");
        feed.setDaemon(true);
        feed.start();
        final StringBuilder err = new StringBuilder();
        Thread errs = new Thread(new Runnable() { public void run() { try { err.append(new String(Library.readAll(p.getErrorStream()), "UTF-8")); } catch (Exception ignored) { } } }, "insula-ffmpeg-err");
        errs.setDaemon(true);
        errs.start();
        List<int[]> frames = new ArrayList<>();
        int fsz = w * h * 3;
        byte[] buf = new byte[fsz];
        java.io.InputStream in = new java.io.BufferedInputStream(p.getInputStream(), 1 << 20);
        try {
            while (frames.size() < maxFrames) {
                int got = 0;
                while (got < fsz) { int r = in.read(buf, got, fsz - got); if (r < 0) break; got += r; }
                if (got < fsz) break;
                int[] px = new int[w * h];
                for (int i = 0, j = 0; i < px.length; i++, j += 3) px[i] = 0xFF000000 | ((buf[j] & 255) << 16) | ((buf[j + 1] & 255) << 8) | (buf[j + 2] & 255);
                frames.add(px);
            }
        } finally { in.close(); }
        p.waitFor();
        errs.join(2000);
        if (frames.isEmpty()) throw new Exception("ffmpeg couldn't decode this video" + (err.length() > 0 ? ": " + err.toString().trim() : "."));
        return frames.toArray(new int[0][]);
    }
}
