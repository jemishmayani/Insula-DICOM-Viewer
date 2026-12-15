/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.List;

/**
 * The phone's video input units (VideoUnits): the H.264, HEVC, and MPEG-2 streams of make_video_dicom.py (args[0],
 * 24 frames each) split into one unit per picture after the parameter sets, losing nothing.
 */
public class VideoUnitsTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    public static void main(String[] a) throws Exception {
        String[][] files = {{"h264", "h264"}, {"mpeg2video", "mpeg2video"}, {"hevc", "hevc"}};
        for (String[] f : files) {
            File fl = new File(a[0], f[0] + ".dcm");
            if (!fl.isFile()) { System.out.println("   SKIP " + f[0] + " (no sample)"); continue; }
            Dicom.DataSet ds = Dicom.parse(Library.readFile(fl));
            Dicom.Element pe = ds.get(Dicom.PIXEL_DATA);
            byte[] stream = PixelDecoder.concat(ds.buf, pe.fragments.subList(1, pe.fragments.size()));
            List<byte[]> u = VideoUnits.split(stream, f[1]);
            int cfg = 0, pics = 0, total = 0;
            for (byte[] x : u) { if (VideoUnits.isConfig(x, f[1])) cfg++; else pics++; total += x.length; }
            check(total == stream.length && pics == 24 && (f[1].equals("mpeg2video") || cfg >= 1),
                    f[0] + ": " + cfg + " configuration unit(s), " + pics + " pictures, " + total + " of " + stream.length + " bytes kept");
        }
        System.out.println(fails == 0 ? "VIDEO UNITS OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
