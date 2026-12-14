/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.FileOutputStream;

/** Writes an AES-256 ZIP (compressible, tiny, and random entries) for tests/python/check_aes_zip.py to open with pyzipper. */
public class AesZipTest {
    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]);
        dir.mkdirs();
        byte[] big = new byte[300000];
        for (int i = 0; i < big.length; i++) big[i] = (byte) (i % 251 * (i % 7));
        byte[] rnd = new byte[5000];
        new java.util.Random(3).nextBytes(rnd);
        try (FileOutputStream f = new FileOutputStream(new File(dir, "big.bin"))) { f.write(big); }
        try (FileOutputStream f = new FileOutputStream(new File(dir, "rand.bin"))) { f.write(rnd); }
        AesZip z = new AesZip(new FileOutputStream(new File(dir, "test.zip")), "s3cret pw".toCharArray());
        z.put("IMG00001.dcm", big);
        z.put("IMG00002.dcm", "hello".getBytes("UTF-8"));
        z.put("rand.bin", rnd);
        z.close();
        System.out.println("   wrote " + new File(dir, "test.zip").length() + " bytes");
    }
}
