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
        // the same set anonymized (Export to CD or USB › Remove patient names and IDs)
        File anon = new File(a[1] + "-anon");
        anon.mkdirs();
        int na = DicomDir.write(files, anon, "Insula test", null, true);
        List<File> written = new ArrayList<>();
        collect(new File(anon, "DICOM"), written);
        int named = 0;
        for (File f : written) {
            Dicom.DataSet ds = Dicom.parse(Library.readFile(f));
            String pn = ds.str(0x00100010);
            if (!pn.isEmpty() && !pn.startsWith("ANONYMOUS")) named++;   // one pseudonym per patient: ANONYMOUS, ANONYMOUS^2 ...
        }
        byte[] dir = Library.readFile(new File(anon, "DICOMDIR"));
        boolean dirClean = true;
        for (File f : files) {
            Dicom.DataSet src = Dicom.parse(Library.readFile(f));
            String pn = src.str(0x00100010);
            String d = new String(dir, "ISO-8859-1");
            if (pn.length() >= 4 && d.contains(pn)) dirClean = false;
            String study = src.str(0x0020000D).trim();   // study UIDs are replaced too (DICOM PS3.15 Annex E)
            if (study.length() > 8 && d.contains(study)) dirClean = false;
        }
        boolean ok = na == n && written.size() == n && named == 0 && dirClean;
        System.out.println("   " + (ok ? "PASS" : "FAIL") + " anonymized file-set: " + na + " files, " + named + " still named, DICOMDIR " + (dirClean ? "without" : "WITH") + " patient names or original study UIDs");
        if (!ok) System.exit(1);
    }

    static void collect(File d, List<File> out) {
        File[] l = d.listFiles();
        if (l == null) return;
        for (File f : l) if (f.isDirectory()) collect(f, out); else out.add(f);
    }
}
