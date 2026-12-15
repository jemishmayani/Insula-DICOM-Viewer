/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.util.*;

/**
 * Classic DICOM networking against tests/python/mock_dimse.py (pynetdicom): args = PACS port, Insula receive port,
 * folder of the PACS's files, folder the PACS stores into, work folder.
 */
public class DimseTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    public static void main(String[] a) throws Exception {
        int pacsPort = Integer.parseInt(a[0]), myPort = Integer.parseInt(a[1]);
        File src = new File(a[2]), stored = new File(a[3]), work = new File(a[4]);
        work.mkdirs();
        Dimse.Node pacs = new Dimse.Node("127.0.0.1", pacsPort, "MOCKPACS", "INSULA");
        int nSrc = 0;
        for (File f : src.listFiles()) if (f.getName().endsWith(".dcm")) nSrc++;

        long ms = Dimse.echo(pacs);
        check(ms >= 0, "C-ECHO answered (" + ms + " ms)");
        try { Dimse.echo(new Dimse.Node("127.0.0.1", pacsPort, "WRONGAE", "INSULA")); check(false, "wrong called AE refused"); }
        catch (Dimse.DimseException e) { check(e.getMessage().contains("called AE title"), "wrong called AE refused with a clear message: " + e.getMessage()); }
        try { Dimse.echo(new Dimse.Node("127.0.0.1", 1, "X", "INSULA")); check(false, "closed port reported"); }
        catch (Dimse.DimseException e) { check(e.getMessage().contains("Nothing is listening"), "closed port reported: " + e.getMessage()); }

        Map<Integer, String> q = new HashMap<>();
        q.put(0x00100020, "MIX1");
        List<Map<Integer, String>> found = Dimse.findStudies(pacs, q, 100, null);
        check(found.size() == 1, "C-FIND by patient ID finds 1 study");
        String uid = found.isEmpty() ? "" : found.get(0).get(0x0020000D);
        if (!found.isEmpty()) System.out.println("   " + found.get(0));
        check(!found.isEmpty() && String.valueOf(nSrc).equals(found.get(0).get(0x00201208)) && found.get(0).get(0x00100010).contains("TEST"), "the result carries the name, UID, and " + nSrc + " images");
        q.put(0x00100020, "NOBODY");
        check(Dimse.findStudies(pacs, q, 100, null).isEmpty(), "no match: empty result, no error");

        // C-GET
        final List<File> got = new ArrayList<>();
        File tmp = new File(work, "rx"); tmp.mkdirs();
        Dimse.Retrieve r = Dimse.get(pacs, uid, tmp, new Dimse.Sink() { public boolean store(File f) { got.add(f); return true; } }, null, null);
        check(r.completed == nSrc && got.size() == nSrc && r.failed == 0, "C-GET received " + got.size() + " of " + nSrc + " images (" + r.message + ")");
        boolean parse = true;
        for (File f : got) { try { Dicom.DataSet ds = Dicom.parse(Library.readFile(f)); if (ds.str(0x0020000D).isEmpty() || PixelDecoder.decode(ds, 0) == null) parse = false; } catch (Exception e) { parse = false; } }
        check(parse, "every received file is a valid Part 10 file whose pixels decode");

        // Storage SCP + C-MOVE
        final List<File> moved = Collections.synchronizedList(new ArrayList<File>());
        File rx2 = new File(work, "rx2"); rx2.mkdirs();
        Dimse.Scp scp = new Dimse.Scp("INSULA", myPort, rx2, new Dimse.Sink() { public boolean store(File f) { moved.add(f); return true; } }, null);
        scp.start();
        Dimse.Retrieve m = Dimse.move(pacs, uid, "INSULA", null, null);
        Thread.sleep(300);
        check(m.completed == nSrc && moved.size() == nSrc, "C-MOVE to this computer's receiver: " + moved.size() + " of " + nSrc + " images (" + m.message + ")");
        try { Dimse.move(pacs, uid, "UNKNOWNAE", null, null); check(false, "unknown destination reported"); }
        catch (Dimse.DimseException e) { check(e.getMessage().contains("destination"), "unknown move destination: " + e.getMessage()); }
        // Our receiver answers C-ECHO too
        check(Dimse.echo(new Dimse.Node("127.0.0.1", myPort, "INSULA", "TESTSCU")) >= 0, "this computer's receiver answers C-ECHO");
        scp.stop();

        // C-STORE
        List<File> send = new ArrayList<>(got);
        Dimse.Sent s = Dimse.store(pacs, send, null, null);
        int storedN = stored.listFiles() == null ? 0 : stored.listFiles().length;
        check(s.sent == send.size() && s.failed == 0 && storedN == send.size(), "C-STORE sent " + s.sent + " of " + send.size() + "; the PACS holds " + storedN);

        // Explicit → implicit conversion keeps the data set readable
        File first = null;
        for (File f : src.listFiles()) if (f.getName().endsWith(".dcm")) { first = f; break; }
        byte[] f0 = Library.readFile(first);
        Dicom.DataSet d0 = Dicom.parse(f0);
        byte[] imp = Dimse.dataSetBytes(f0, d0, Dimse.IMPLICIT);
        check(Dimse.EXPLICIT.equals(d0.transferSyntax), "sample is explicit VR");
        {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            bo.write(Dimse.part10(d0.str(0x00080016), d0.str(0x00080018), Dimse.IMPLICIT, "x"));
            bo.write(imp);
            Dicom.DataSet d1 = Dicom.parse(bo.toByteArray());
            check(d1.str(0x00100010).equals(d0.str(0x00100010)) && d1.str(0x0020000D).equals(d0.str(0x0020000D)), "explicit → implicit VR re-encoding keeps the values");
        }
        // The same through a PACS profile (dicom://), as the PACS screens use it
        Library.init(new File(work, "lib-files"), new File(work, "lib-cache"));
        Store.Profile prof = new Store.Profile();
        prof.name = "Mock"; prof.url = "dicom://MOCKPACS@127.0.0.1:" + pacsPort;
        String[] pr = DicomWeb.probe(prof);
        check(pr[0] != null && pr[1].startsWith("Connected"), "profile connection test: " + pr[1]);
        List<DimseLink.Hit> hits = DimseLink.search(prof, "TEST", null, null, null, 50);
        check(hits.size() == 1 && hits.get(0).name.equals("TEST MIXED"), "profile search by name (TEST*) finds the study");
        Downloader dl = new Downloader(prof, uid);
        String err = dl.run(new Downloader.Listener() { public void progress(int d, int t, long b) { } });
        Library.Study st = null;
        for (Library.Study x : Library.studies) if (x.uid.equals(uid)) st = x;
        int imgs = 0;
        if (st != null) for (Library.Series se : st.series) imgs += se.images.size();
        check(err == null && imgs == nSrc, "profile download (C-GET) puts all " + imgs + " images in the library" + (err == null ? "" : ": " + err));
        prof.url = "dicom://MOCKPACS@127.0.0.1:" + pacsPort + "?retrieve=move&rxport=" + myPort;
        Library.Study gone = st;
        dl = new Downloader(prof, uid);
        err = dl.run(new Downloader.Listener() { public void progress(int d, int t, long b) { } });
        check(err == null && dl.stats[2] == nSrc, "profile download by C-MOVE (receiver started for it): " + dl.stats[2] + " already in the library" + (err == null ? "" : ": " + err));
        System.out.println(fails == 0 ? "DIMSE OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
