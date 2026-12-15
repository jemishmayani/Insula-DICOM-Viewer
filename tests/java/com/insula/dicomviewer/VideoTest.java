/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;

/** DICOM video (H.264, MPEG-2) decoded through ffmpeg (-Dffmpeg=path), on files from make_video_dicom.py (args[0]). */
public class VideoTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    public static void main(String[] a) throws Exception {
        for (String name : new String[]{"h264", "mpeg2video", "hevc"}) {
            if (!new File(a[0], name + ".dcm").isFile()) { System.out.println("   SKIP " + name + " (no sample)"); continue; }
            Dicom.DataSet ds = Dicom.parse(Library.readFile(new File(a[0], name + ".dcm")));
            boolean ok = true;
            int worst = 0;
            for (int k : new int[]{0, 7, 15}) {
                RawImage r = PixelDecoder.decode(ds, k);
                // Square centre at x = 4k + 8, y = 32: bright; at x = 4k + 40 (if inside): background.
                int in = r.pix[32 * r.w + 4 * k + 8] & 255, out = r.pix[32 * r.w + Math.min(r.w - 1, 4 * k + 40)] & 255;
                if (!(r.rgb && r.w == 96 && r.h == 64 && in > 220 && out < 70)) ok = false;
                worst = Math.max(worst, Math.abs(in - 255));
            }
            check(ok, name + ": frames 1, 8 and 16 decode with the square in the right place (largest error " + worst + " of 255)");
        }
        System.out.println(fails == 0 ? "VIDEO OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
