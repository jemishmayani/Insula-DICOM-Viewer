/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.lang.reflect.Field;
import java.util.*;

/**
 * The start-up index: every field of every image read from the index equals what reading the file gives, changed
 * files are read again, and a damaged index is ignored. args: comma-separated folders of sample files.
 */
public class IndexTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    static void clear() { Library.studies.clear(); Library.seriesMap.clear(); Library.studyMap.clear(); Library.bySop.clear(); }

    static String describe(Library.ImageInfo i) throws Exception {
        StringBuilder b = new StringBuilder();
        for (Field f : Library.ImageInfo.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            Object v = f.get(i);
            if (v instanceof Library.Geo[]) { for (Library.Geo g : (Library.Geo[]) v) b.append(geo(g)); }
            else if (v instanceof int[]) b.append(Arrays.toString((int[]) v));
            else if (v instanceof double[]) b.append(Arrays.toString((double[]) v));
            else if (v instanceof Object[]) b.append(Arrays.deepToString((Object[]) v));
            else b.append(v);
            b.append('|');
        }
        return b.toString();
    }

    static String geo(Library.Geo g) throws Exception {
        if (g == null) return "null";
        StringBuilder b = new StringBuilder("{");
        for (Field f : Library.Geo.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            Object v = f.get(g);
            b.append(v instanceof Object[] ? Arrays.deepToString((Object[]) v) : v instanceof double[] ? Arrays.toString((double[]) v) : v instanceof float[] ? Arrays.toString((float[]) v) : String.valueOf(v)).append(',');
        }
        return b.append('}').toString();
    }

    static Map<String, String> snapshot() throws Exception {
        Map<String, String> m = new TreeMap<>();
        for (Library.ImageInfo i : new ArrayList<>(Library.bySop.values())) m.put(i.sopUid, describe(i));
        return m;
    }

    public static void main(String[] a) throws Exception {
        File work = new File(System.getProperty("work", "tests/.work"), "index");
        Library.init(new File(work, "files"), new File(work, "cache"));
        for (File f : Library.dir.listFiles()) f.delete();
        Library.indexFile().delete();
        int[] st = new int[3];
        for (String d : a[0].split(",")) for (File f : new File(d).listFiles()) if (f.isFile()) Library.importFile(f, st, null);
        clear();
        long t0 = System.nanoTime();
        Library.scan(null);
        long full = (System.nanoTime() - t0) / 1000000;
        Map<String, String> fromFiles = snapshot();
        check(Library.lastScanReread == fromFiles.size() && Library.indexFile().isFile(), "first start reads every file (" + fromFiles.size() + ") and writes the index (" + Library.indexFile().length() / 1024 + " KB)");
        long libBytes = 0;
        for (File f : Library.dir.listFiles()) libBytes += f.length();
        clear();
        t0 = System.nanoTime();
        Library.scan(null);
        long fast = (System.nanoTime() - t0) / 1000000;
        Map<String, String> fromIndex = snapshot();
        check(Library.lastScanReread == 0, "the next start reads no files (" + Library.lastScanReread + " read)");
        int diff = 0;
        for (String k : fromFiles.keySet()) if (!fromFiles.get(k).equals(fromIndex.get(k))) { if (diff++ < 3) System.out.println("     differs: " + k + "\n       file:  " + fromFiles.get(k) + "\n       index: " + fromIndex.get(k)); }
        check(diff == 0 && fromIndex.size() == fromFiles.size(), "every field of all " + fromIndex.size() + " images is identical from the index (" + full + " ms from files, " + fast + " ms from the index; library " + libBytes / 1024 + " KB, index " + Library.indexFile().length() / 1024 + " KB)");
        // A changed file is read again.
        File one = Library.dir.listFiles()[0];
        one.setLastModified(one.lastModified() + 5000);
        clear();
        Library.scan(null);
        check(Library.lastScanReread == 1 && snapshot().equals(fromFiles), "a changed file is read again; nothing else is (" + Library.lastScanReread + " read)");
        // A damaged index is ignored.
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(Library.indexFile())) { o.write(new byte[]{1, 2, 3, 4, 5}); }
        clear();
        Library.scan(null);
        check(Library.lastScanReread == fromFiles.size() && snapshot().equals(fromFiles), "a damaged index is ignored and rebuilt");
        System.out.println(fails == 0 ? "INDEX OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
