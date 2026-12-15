/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.*;

/** Writes a CD/USB file-set (DICOMDIR) from args[0]'s files into args[1], for tests/python/check_dicomdir.py. */
public class DicomDirTest {
    public static void main(String[] a) throws Exception {
        List<File> files = new ArrayList<>();
        for (String d : a[0].split(",")) for (File f : new File(d).listFiles()) if (f.getName().endsWith(".dcm")) files.add(f);
        Collections.sort(files);
        File out = new File(a[1]);
        out.mkdirs();
        int n = DicomDir.write(files, out, "Insula test", null);
        System.out.println("   wrote " + n + " files and DICOMDIR (" + new File(out, "DICOMDIR").length() + " bytes)");
    }
}
