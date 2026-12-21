/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Errors that nobody would otherwise see (the installed app has no console) go to logs/insula.log in the data folder,
 * kept under 1 MB with one older copy. Only the error and where it happened are written, never patient details:
 * exception messages, which can quote a file path or a patient name, are left out.
 */
final class DeskLog {
    private DeskLog() { }
    static final long MAX = 1L << 20;

    static File file() { return new File(((DeskPlatform) Platform.get()).data, "logs/insula.log"); }

    static synchronized void error(String where, Throwable t) {
        try {
            File f = file();
            f.getParentFile().mkdirs();
            if (f.length() > MAX) { File old = new File(f.getPath() + ".1"); old.delete(); f.renameTo(old); }
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date()) + " " + where + " (Insula "
                    + DeskMain.VERSION + ", Java " + System.getProperty("java.version") + ", " + System.getProperty("os.name") + ")");
            for (Throwable c = t; c != null; c = c.getCause()) {
                pw.println("  " + c.getClass().getName());
                StackTraceElement[] st = c.getStackTrace();
                for (int i = 0; i < Math.min(st.length, 25); i++) pw.println("    at " + st[i]);
                if (c.getCause() == c) break;
            }
            pw.flush();
            try (FileOutputStream o = new FileOutputStream(f, true)) { o.write(sw.toString().getBytes(StandardCharsets.UTF_8)); }
        } catch (Throwable ignored) { }
    }

    /** Logs everything no other code catches, on every thread. */
    static void install() {
        Thread.setDefaultUncaughtExceptionHandler((th, e) -> error("uncaught on " + th.getName(), e));
    }
}
