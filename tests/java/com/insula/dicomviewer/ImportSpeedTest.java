/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Parallel import from disk (Library.importFile, as the computer app imports): ~2,000 files, some of them twice and
 * one not DICOM, imported by 8 threads; every image must arrive exactly once, byte-identical, and the start-up scan
 * (also parallel) must find the same library.
 */
public class ImportSpeedTest {
    static int fails = 0;
    static void check(String n, boolean ok, String d) { System.out.println((ok ? "PASS " : "FAIL ") + n + "  " + d); if (!ok) fails++; }

    public static void main(String[] args) throws Exception {
        File work = new File(System.getProperty("work", "tests/.work"), "import-speed");
        deleteTree(work);
        File lib = new File(work, "lib"), src = new File(work, "src");
        src.mkdirs();
        // Seed: the demo study (96 CT slices), written to a temporary library, then copied with new SOP UIDs.
        Library.init(new File(work, "seed"), new File(work, "seedcache"));
        DemoStudy.create(null);
        File[] seed = Library.dir.listFiles();
        List<File> files = new ArrayList<>();
        int copies = 20;
        for (int c = 0; c < copies; c++) {
            for (File f : seed) {
                byte[] d = Library.readFile(f);
                Dicom.DataSet ds = Dicom.parse(d);
                String sop = ds.str(0x00080018), series = ds.str(0x0020000E);
                byte[] out = c == 0 ? d : replace(replace(d, sop, unique(sop, c)), series, unique(series, c));
                File o = new File(src, c + "_" + f.getName());
                try (FileOutputStream fo = new FileOutputStream(o)) { fo.write(out); }
                files.add(o);
            }
        }
        int distinct = files.size();
        for (int i = 0; i < 40; i++) files.add(files.get(i * 7));   // duplicates of files already in the list
        File junk = new File(src, "readme.txt");
        try (FileOutputStream fo = new FileOutputStream(junk)) { fo.write("not a DICOM file".getBytes(StandardCharsets.UTF_8)); }
        files.add(junk);

        Library.studies.clear(); Library.seriesMap.clear(); Library.studyMap.clear(); Library.bySop.clear();
        Library.init(lib, new File(work, "cache"));
        int[] st = new int[3];
        long t0 = System.nanoTime();
        AtomicInteger next = new AtomicInteger();
        Thread[] ts = new Thread[8];
        for (int t = 0; t < ts.length; t++) {
            ts[t] = new Thread(() -> {
                int i;
                while ((i = next.getAndIncrement()) < files.size()) {
                    try { Library.importFile(files.get(i), st, null); } catch (Exception e) { Library.bump(st, 1); }
                }
            });
            ts[t].start();
        }
        for (Thread t : ts) t.join();
        double secs = (System.nanoTime() - t0) / 1e9;
        check("every image imported once", st[0] == distinct, st[0] + " of " + distinct + String.format(" in %.2f s (%.0f files/s)", secs, files.size() / secs));
        check("duplicates recognised", st[2] == 40, st[2] + " duplicates");
        check("non-DICOM file skipped", st[1] == 1, st[1] + " skipped");
        int inLib = 0;
        for (Library.Study s : Library.studies) for (Library.Series se : s.series) inLib += se.images.size();
        check("library lists each image once", inLib == distinct && Library.bySop.size() == distinct, inLib + " listed");
        boolean same = true;
        for (int i = 0; i < distinct; i += 97) {
            Dicom.DataSet ds = Dicom.parse(Library.readFile(files.get(i)));
            Library.ImageInfo info = Library.bySop.get(ds.str(0x00080018));
            same &= info != null && Arrays.equals(Library.readFile(info.file), Library.readFile(files.get(i)));
        }
        check("copied files are byte-identical", same, "");
        check("images decode after import", Library.load(Library.studies.get(0).series.get(0).slices().get(0)) != null, "");

        Library.studies.clear(); Library.seriesMap.clear(); Library.studyMap.clear(); Library.bySop.clear();
        t0 = System.nanoTime();
        Library.scan(null);
        secs = (System.nanoTime() - t0) / 1e9;
        check("start-up scan finds the same library", Library.bySop.size() == distinct, Library.bySop.size() + String.format(" images in %.2f s", secs));
        // For comparison: the previous way (each file read whole, then written, one at a time).
        Library.studies.clear(); Library.seriesMap.clear(); Library.studyMap.clear(); Library.bySop.clear();
        Library.init(new File(work, "lib-old"), new File(work, "cache-old"));
        int[] so = new int[3];
        t0 = System.nanoTime();
        for (File f : files) try (java.io.InputStream in = new java.io.BufferedInputStream(new java.io.FileInputStream(f), 1 << 16)) { Library.importStream(in, so, null); }
        double old = (System.nanoTime() - t0) / 1e9;
        System.out.println(String.format("INFO previous method: %.2f s for the same files (%.0f files/s)", old, files.size() / old));
        System.out.println(fails == 0 ? "All import checks passed." : fails + " import check(s) failed.");
        System.exit(fails == 0 ? 0 : 1);
    }

    static void deleteTree(File f) { File[] k = f.listFiles(); if (k != null) for (File c : k) deleteTree(c); f.delete(); }

    static final java.util.Map<String, String> MAP = new java.util.HashMap<>();

    /** A new UID of the same length (so the file stays valid), the same for the same UID and copy number. */
    static String unique(String uid, int c) {
        return MAP.computeIfAbsent(c + "/" + uid, k -> {
            String n = String.valueOf(MAP.size() + 1);
            StringBuilder sb = new StringBuilder("2.25.9");
            while (sb.length() + n.length() < uid.length()) sb.append('0');
            return sb.append(n).toString();
        });
    }

    static byte[] replace(byte[] d, String a, String b) {
        byte[] x = a.getBytes(StandardCharsets.US_ASCII), y = b.getBytes(StandardCharsets.US_ASCII);
        byte[] o = d.clone();
        outer:
        for (int i = 0; i + x.length <= o.length; i++) {
            for (int k = 0; k < x.length; k++) if (o[i + k] != x[k]) continue outer;
            System.arraycopy(y, 0, o, i, y.length);
            i += x.length - 1;
        }
        return o;
    }
}
