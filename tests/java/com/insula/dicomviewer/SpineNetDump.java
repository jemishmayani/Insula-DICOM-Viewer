/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.FileOutputStream;

/** Writes what SpineNet computes for a prepared scan, for spine_net.py check to compare: SpineNetDump <case base> <output>. */
public class SpineNetDump {
    public static void main(String[] a) throws Exception {
        SpineNet.Grid g = SpinePrep.net(a[0]);
        SpineNet.Out o = null;
        for (int i = 0; i < 3; i++) { long t = System.nanoTime(); o = SpineNet.run(g); System.out.println("run " + (System.nanoTime() - t) / 1000000 + " ms, " + o.nx + "x" + o.ny + "x" + o.nz); }
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(4 * (5 + o.heat.length + SpineNet.CLASSES * o.level.nx * o.level.ny * o.level.nz)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putInt(o.x0).putInt(o.y0).putInt(o.nx).putInt(o.ny).putInt(o.nz);
        for (float f : o.heat) b.putFloat(f);
        for (int c = 0; c < SpineNet.CLASSES; c++) for (int k = 0; k < o.level.nz; k++) for (int j = 0; j < o.level.ny; j++) for (int i = 0; i < o.level.nx; i++) b.putFloat(o.level.d[c][k][o.level.at(j) + i]);
        try (FileOutputStream f = new FileOutputStream(a[1])) { f.write(b.array()); }
        System.exit(0);
    }
}
