/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Sending to a PACS (STOW-RS) and the messages for PACS errors (401, 403, 405, 406, 500, timeouts, cut-off answers). Needs tests/python/mock_stow.py. */
public class PacsSendTest {
    static int fails = 0;
    static void check(boolean ok, String what) { System.out.println((ok ? "   PASS " : "   FAIL ") + what); if (!ok) fails++; }

    static Store.Profile prof(int port, String auth) {
        Store.Profile p = new Store.Profile();
        p.name = "Mock " + port; p.url = "http://127.0.0.1:" + port + "/dicom-web"; p.auth = auth; p.user = "user"; p.secret = "pass";
        return p;
    }

    static String err(Store.Profile p) {
        try { DicomWeb.json(p, p.base() + "/studies?PatientName=*"); return "no error"; }
        catch (Exception e) { return e.getMessage(); }
    }

    public static void main(String[] a) throws Exception {
        System.clearProperty("http.proxyHost"); System.clearProperty("https.proxyHost");
        File dir = new File(System.getProperty("work", "tests/.work"), "stow");
        dir.mkdirs();
        List<File> files = new ArrayList<>();
        String study = DicomWriter.newUid();
        for (int i = 0; i < 25; i++) {
            DicomWriter w = new DicomWriter();
            String sop = i == 7 || i == 19 ? "1.2.826.0.1.3680043.10.1." + i + ".999" : DicomWriter.newUid();
            w.str(0x00080016, "UI", "1.2.840.10008.5.1.4.1.1.7");
            w.str(0x00080018, "UI", sop);
            w.str(0x00080060, "CS", "OT");
            w.str(0x00100010, "PN", "TEST^SEND");
            w.str(0x0020000D, "UI", study);
            w.str(0x0020000E, "UI", study + ".1");
            w.us(0x00280002, 1); w.str(0x00280004, "CS", "MONOCHROME2");
            w.us(0x00280010, 32); w.us(0x00280011, 32); w.us(0x00280100, 16); w.us(0x00280101, 16); w.us(0x00280102, 15); w.us(0x00280103, 1);
            w.pixels16(new short[32 * 32]);
            File f = new File(dir, "img" + i + ".dcm");
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(w.toBytes("1.2.840.10008.5.1.4.1.1.7", sop)); }
            files.add(f);
        }

        System.out.println("1. Send 25 images in batches of 10; the server refuses 2");
        Stow.BATCH_FILES = 10;
        Stow.Result r = Stow.send(prof(8711, "basic"), files, new Stow.Control(), null);
        System.out.println("   sent " + r.sent + ", failed " + r.failed + ": " + r.message);
        check(r.sent == 23 && r.failed == 2, "23 stored, 2 refused (FailedSOPSequence)");
        String stored = new String(DicomWeb.http(prof(8711, "none"), "http://127.0.0.1:8711/stored", "application/json", null), "UTF-8");
        check(stored.split(",").length == 23, "the server parsed 23 valid DICOM parts");

        System.out.println("2. Wrong password");
        Stow.Result r2 = Stow.send(prof(8711, "none"), files, new Stow.Control(), null);
        System.out.println("   " + r2.message);
        check(r2.sent == 0 && r2.failed == 25 && r2.failedFiles.size() == 25 && r2.message.contains("sign-in"), "stops at the first batch and keeps every file for Retry");

        System.out.println("3. A server without STOW-RS");
        Stow.Result r3 = Stow.send(prof(8714, "none"), files, new Stow.Control(), null);
        System.out.println("   " + r3.message);
        check(r3.sent == 0 && r3.message.contains("doesn't accept images"), "explains that the server can't receive images");

        System.out.println("4. Stop before sending");
        Stow.Control stop = new Stow.Control(); stop.cancel = true;
        Stow.Result r4 = Stow.send(prof(8711, "basic"), files, stop, null);
        check(r4.sent == 0 && r4.failedFiles.size() == 25, "a stopped send keeps every file for Retry");

        System.out.println("5. Search errors");
        String e401 = err(prof(8712, "none")), e403 = err(prof(8713, "none")), e406 = err(prof(8716, "none")), e500 = err(prof(8717, "none"));
        System.out.println("   401: " + e401 + "\n   403: " + e403 + "\n   406: " + e406 + "\n   500: " + e500);
        check(e401.contains("sign-in refused") && e403.contains("sign-in refused"), "401 and 403 explain the sign-in");
        check(e406.contains("data format"), "406 explains the DICOMweb address");
        check(e500.contains("internal error"), "500 explains a server problem");
        DicomWeb.READ_MIN = 2000;
        long t0 = System.currentTimeMillis();
        String eto;
        try { DicomWeb.http(prof(8715, "none"), "http://127.0.0.1:8715/dicom-web/studies", "application/dicom+json", null, 2000); eto = "no error"; }
        catch (Exception e) { eto = e.getMessage(); }
        System.out.println("   timeout after " + (System.currentTimeMillis() - t0) + " ms: " + eto);
        check(eto.contains("didn't answer in time"), "a silent server times out with an explanation");

        System.out.println("6. Cut-off multipart answer");
        byte[] cut = "--xyz\r\nContent-Type: application/dicom\r\n\r\nDICM-partial".getBytes("US-ASCII");
        List<byte[]> parts = null;
        try { parts = DicomWeb.multipart(cut, "multipart/related; boundary=xyz"); } catch (Exception e) { System.out.println("   " + e); }
        check(parts != null, "a body without its closing boundary doesn't crash the parser (" + (parts == null ? "-" : parts.size() + " parts") + ")");

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }
}
