// Insula DICOM Viewer
// Copyright (C) 2026 Jemish Mayani
// SPDX-License-Identifier: GPL-3.0-or-later
package com.insula.dicomviewer;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Opens every screen of the phone app on a virtual phone with made-up files, checks what the screens show against the
 * known answers, and takes pictures. Built into a test copy of the app by tests/device/build.sh; never part of a release.
 */
public class DeviceCheck extends Instrumentation {
    int failed;
    File shots;

    @Override public void onCreate(Bundle b) { super.onCreate(b); start(); }

    void check(String what, boolean ok, String detail) { if (!ok) failed++; Log.i("InsulaCheck", (ok ? "PASS " : "FAIL ") + what + "  " + detail); }

    interface Do { void run() throws Exception; }
    /** Runs on the screen's thread and passes on what went wrong there. */
    void ui(final Do d) throws Exception {
        final Exception[] e = {null};
        runOnMainSync(new Runnable() { public void run() { try { d.run(); } catch (Exception x) { e[0] = x; } } });
        if (e[0] != null) throw e[0];
    }
    interface Yes { boolean yes() throws Exception; }
    boolean until(int seconds, final Yes y) throws Exception {
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < end) {
            final boolean[] r = {false};
            ui(new Do() { public void run() throws Exception { r[0] = y.yes(); } });
            if (r[0]) return true;
            Thread.sleep(200);
        }
        return false;
    }
    void shot(String name) {
        try {
            Thread.sleep(900);
            Bitmap b = getUiAutomation().takeScreenshot();
            if (b == null) return;
            FileOutputStream o = new FileOutputStream(new File(shots, name + ".png"));
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
            o.close();
        } catch (Exception e) { Log.i("InsulaCheck", "no picture of " + name + ": " + e); }
    }
    Activity open(Class<?> c, String... extras) {
        Intent i = new Intent(getTargetContext(), c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        for (int k = 0; k + 1 < extras.length; k += 2) i.putExtra(extras[k], extras[k + 1]);
        return startActivitySync(i);
    }

    @Override public void onStart() {
        super.onStart();
        shots = new File(getTargetContext().getExternalFilesDir(null), "shots");
        shots.mkdirs();
        try {
            Ui.prefs(getTargetContext()).edit().putBoolean("disclaimer", true).putBoolean("secure", false).putBoolean("viewer_tips_v2", true)
                    .putBoolean("vrt_beta_seen", true).putBoolean("vrt_help_v1", true).putBoolean("mpr_tip", false).putString("seen_version", "").commit();
            Library.ensureScanned(null);
            make();
        } catch (Throwable t) { check("made-up studies", false, String.valueOf(t)); }
        Do[] all = {new Do() { public void run() throws Exception { library(); } }, new Do() { public void run() throws Exception { angiogram(); } },
                new Do() { public void run() throws Exception { ultrasound(); } }, new Do() { public void run() throws Exception { xray(); } },
                new Do() { public void run() throws Exception { petct(); } }, new Do() { public void run() throws Exception { levels(); } },
                new Do() { public void run() throws Exception { mpr(); } }, new Do() { public void run() throws Exception { vrt(); } },
                new Do() { public void run() throws Exception { screens(); } }};
        String[] names = {"library", "angiogram", "ultrasound", "x-ray", "PET/CT", "levels", "MPR", "3D", "other screens"};
        for (int k = 0; k < all.length; k++) {
            Log.i("InsulaCheck", "-- " + names[k]);
            try { all[k].run(); } catch (Throwable t) { check(names[k] + ": ran to the end", false, Log.getStackTraceString(t)); }
        }
        Log.i("InsulaCheck", failed == 0 ? "DEVICE CHECK PASSED" : "DEVICE CHECK FAILED: " + failed);
        finish(Activity.RESULT_OK, new Bundle());
    }

    // ---------------- made-up studies ----------------
    void add(List<byte[]> l) throws Exception { int[] st = new int[3]; for (byte[] b : l) Library.importBytes(b, st); }

    void make() throws Exception {
        List<byte[]> l = new ArrayList<byte[]>();
        for (int k = 0; k < 6; k++) {   // an angiographic run, detector pixel size only
            int[] px = new int[256 * 256];
            for (int y = 0; y < 256; y++) for (int x = 0; x < 256; x++) px[y * 256 + x] = 2600 + (int) (300 * Math.sin(x / 19.0) * Math.cos(y / 23.0)) - (k > 1 && Math.abs(x - 128 - 30 * Math.sin(y / 30.0)) < 4 ? 700 : 0);
            l.add(Phantoms.image("XA", "1.2.840.10008.5.1.4.1.1.12.1", 1, k + 1, 256, 256).s(0x0008103E, "LO", "Made-up run").s(0x00181164, "DS", "0.2\\0.2").words(px).file(Phantoms.EXPL));
        }
        int[] us = new int[480 * 480];
        for (int y = 0; y < 480; y++) for (int x = 0; x < 480; x++) us[y * 480 + x] = y < 260 ? (int) (60 + 60 * Math.sin(x / 9.0) * Math.sin(y / 11.0)) : y > 280 ? (Math.abs(380 - 80 * Math.abs(Math.sin(x / 40.0)) - y) < 6 ? 230 : 8) : 0;
        l.add(Phantoms.image("US", "1.2.840.10008.5.1.4.1.1.6.1", 2, 1, 480, 480).s(0x00281050, "DS", "128").s(0x00281051, "DS", "256").seq(0x00186011,
                Phantoms.region(0, 0, 479, 259, 1, 3, 3, 0.01, 0.01), Phantoms.region(0, 280, 479, 479, 3, 4, 7, 0.005, 0.5)).words(us).file(Phantoms.EXPL));
        int[] cr = new int[300 * 300];
        for (int y = 0; y < 300; y++) for (int x = 0; x < 300; x++) cr[y * 300 + x] = (int) (1500 - 900 * Math.exp(-Math.pow((x - 90) / 45.0, 2) - Math.pow((y - 150) / 80.0, 2)) - 900 * Math.exp(-Math.pow((x - 205) / 42.0, 2) - Math.pow((y - 150) / 80.0, 2)));
        l.add(Phantoms.image("CR", "1.2.840.10008.5.1.4.1.1.1", 3, 1, 300, 300).s(0x00200020, "CS", "L\\F").words(cr).file(Phantoms.EXPL));
        for (int k = 0; k < 40; k++) {   // CT and PET of one patient, in one frame of reference; an unrelated CT
            int[] ct = new int[128 * 128], pt = new int[64 * 64];
            for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) ct[y * 128 + x] = body(x * 3 - 192, y * 3 - 192, k * 4 - 80);
            for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) { double d = Math.hypot(Math.hypot(x * 6 - 192 - 40, y * 6 - 192), k * 4 - 80); pt[y * 64 + x] = (int) (d < 25 ? 30000 : body(x * 6 - 192, y * 6 - 192, k * 4 - 80) > 500 ? 2500 : 0); }
            l.add(two(Phantoms.placed(Phantoms.image("CT", Phantoms.CT, 4, k + 1, 128, 128), -192, -192, k * 4 - 80, Phantoms.AX, 3, "1.77.4.9"), 1, "CT").s(0x00281052, "DS", "-1000").s(0x00281053, "DS", "1").words(ct).file(Phantoms.EXPL));
            l.add(two(Phantoms.petHeader(Phantoms.placed(Phantoms.image("PT", Phantoms.PT, 4, k + 101, 64, 64), -192, -192, k * 4 - 80, Phantoms.AX, 6, "1.77.4.9"), "BQML"), 2, "PET").s(0x00281052, "DS", "0").s(0x00281053, "DS", "2").words(pt).file(Phantoms.EXPL));
            l.add(two(Phantoms.placed(Phantoms.image("CT", Phantoms.CT, 4, k + 201, 128, 128), -192, -192, k * 4 - 80, Phantoms.AX, 3, "1.77.4.8"), 3, "Other session").s(0x00281052, "DS", "-1000").s(0x00281053, "DS", "1").words(ct).file(Phantoms.EXPL));
        }
        double a = Math.toRadians(25);
        double[] t = {1, 0, 0, 0, Math.cos(a), Math.sin(a)}, n = Library.cross(t);
        for (int k = 0; k < 41; k++) l.add(two(Phantoms.placed(Phantoms.image("MR", Phantoms.MR, 5, k + 1, 50, 50), -98, -98, k * 3 - 60, Phantoms.AX, 4, "1.77.5.9"), 1, "Straight").words(Phantoms.flat(2500, k * 10)).file(Phantoms.EXPL));
        for (int k = 0; k < 21; k++) l.add(two(Phantoms.placed(Phantoms.image("MR", Phantoms.MR, 5, k + 101, 50, 50), -98 + n[0] * (k * 4 - 40), -98 * t[4] + n[1] * (k * 4 - 40), -98 * t[5] + n[2] * (k * 4 - 40), t, 4, "1.77.5.9"), 2, "Tilted").words(Phantoms.flat(2500, k * 10)).file(Phantoms.EXPL));
        add(l);
        check("made-up studies are in the library", Library.studies.size() >= 5, Library.studies.size() + " studies");
    }
    static int body(double x, double y, double z) { double r = Math.hypot(x / 150, y / 100); return r > 1 ? 0 : Math.hypot(x, y - 60) < 18 ? 1700 : Math.hypot(x - 40, y) < 25 && Math.abs(z) < 25 ? 1120 : 1040; }
    static Phantoms.D two(Phantoms.D d, int series, String desc) {
        return d.s(0x0020000E, "UI", d.str(0x0020000D) + ".1" + (series == 1 ? "" : "." + series)).s(0x00200011, "IS", String.valueOf(series)).s(0x0008103E, "LO", desc);
    }

    // ---------------- screens ----------------
    ViewerActivity viewer(String study, String series) throws Exception {
        final ViewerActivity v = (ViewerActivity) (series == null ? open(ViewerActivity.class, "study", study) : open(ViewerActivity.class, "study", study, "seriesUid", series));
        check("the viewer shows " + (series == null ? study : series), until(20, new Yes() { public boolean yes() { return v.views[0].img != null; } }), "");
        return v;
    }
    void close(final Activity a) throws Exception { ui(new Do() { public void run() { a.finish(); } }); waitForIdleSync(); }
    Ann line(int type, float... p) { Ann a = new Ann(type, p); a.done = true; return a; }

    void library() throws Exception {
        final MainActivity m = (MainActivity) open(MainActivity.class);
        check("the library lists the studies", until(20, new Yes() { public boolean yes() { return m.shown.size() >= 5; } }), m.shown.size() + "");
        shot("01-library");
        ui(new Do() { public void run() { m.setTab(1); } }); Thread.sleep(600);
        ui(new Do() { public void run() { m.setTab(2); } }); Thread.sleep(600);
        ui(new Do() { public void run() { m.setTab(0); m.toggleSearch(); m.search.setText("ph3"); } });
        check("search finds one patient", until(5, new Yes() { public boolean yes() { return m.shown.size() == 1; } }), m.shown.size() + "");
        ui(new Do() { public void run() { m.toggleSearch(); } });
        final File[] zip = {null};
        List<File> f = new ArrayList<File>();
        for (Library.ImageInfo i : Library.series("1.77.4.1").images) f.add(i.file);
        zip[0] = new File(Library.exportDir, "check.zip");
        int n = Anonymizer.writeZip(f, zip[0], new boolean[1], null);
        int entries = 0;
        java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip[0]);
        for (java.util.Enumeration<? extends java.util.zip.ZipEntry> e = zf.entries(); e.hasMoreElements(); ) if (e.nextElement().getName().endsWith(".dcm")) entries++;
        zf.close();
        check("an anonymized ZIP of a series", n == 40 && entries == 40, n + " files, " + entries + " in the ZIP");
        close(m);
    }

    void angiogram() throws Exception {
        final ViewerActivity v = viewer("1.77.1", null);
        ui(new Do() { public void run() { if (!DsaBar.on(v.views[0])) v.dsaBar.toggle(); v.views[0].setIndex(4); } });
        until(10, new Yes() { public boolean yes() { return DsaBar.on(v.views[0]) && v.views[0].index == 4 && !v.views[0].loading && v.views[0].img != null; } });
        final String[] s = {""};
        ui(new Do() { public void run() { Ann a = line(Ann.T_LENGTH, 40, 60, 140, 60); v.views[0].annotations().add(a); v.views[0].invalidate(); s[0] = v.views[0].describe(a); } });
        check("a length on a subtracted angiogram says it is at the detector", s[0].contains("20.0 mm (at detector)"), s[0]);
        shot("02-angiogram-subtracted");
        close(v);
    }

    void ultrasound() throws Exception {
        final ViewerActivity v = viewer("1.77.2", null);
        final String[] s = {"", ""};
        ui(new Do() { public void run() {
            Ann a = line(Ann.T_LENGTH, 60, 100, 260, 100), b = line(Ann.T_LENGTH, 60, 380, 140, 300);
            v.views[0].annotations().add(a); v.views[0].annotations().add(b); v.views[0].invalidate();
            s[0] = v.views[0].describe(a); s[1] = v.views[0].describe(b);
        } });
        check("ultrasound picture in mm, Doppler trace in seconds and cm/s", s[0].contains("20.0 mm") && s[1].contains("0.40 s") && s[1].contains("40.0 cm/s") && !s[1].contains("mm"), s[0] + " | " + s[1]);
        shot("03-ultrasound");
        close(v);
    }

    void xray() throws Exception {
        final ViewerActivity v = viewer("1.77.3", null);
        final String[] po = v.views[0].img.patientOrient;
        check("the X-ray knows its sides", po != null && DicomView.letters(1, 0, null, po).equals("L"), "");
        shot("04-xray-sides");
        close(v);
    }

    void petct() throws Exception {
        final ViewerActivity v = viewer("1.77.4", "1.77.4.1");
        ui(new Do() { public void run() throws Exception { v.views[0].setIndex(20); v.views[0].fusion = new Fusion(new SliceProvider.SeriesProvider(Library.series("1.77.4.1.2"))); v.views[0].render(); v.views[0].invalidate(); } });
        until(10, new Yes() { public boolean yes() { return v.views[0].index == 20 && !v.views[0].loading; } });
        final String[] s = {""};
        ui(new Do() { public void run() { s[0] = v.views[0].valueAt(77.5f, 64.5f); } });
        check("the probe reads HU and SUV", s[0].contains("HU") && s[0].contains("SUV"), s[0]);
        shot("05-fused");
        ui(new Do() { public void run() { v.load(0, Library.series("1.77.4.1.3")); } });
        until(10, new Yes() { public boolean yes() { return v.views[0].img != null && !v.views[0].loading; } });
        check("the PET colour goes when another session's scan is opened", v.views[0].fusion == null, "");
        // MPR beside the original, turning the phone, and coming back from the background
        ui(new Do() { public void run() { v.load(0, Library.series("1.77.4.1.2")); v.mprInViewer(0, -1); } });
        check("MPR in the viewer", until(40, new Yes() { public boolean yes() { return v.views[2].prov instanceof PlaneProvider && v.views[2].img != null; } }), "");
        ui(new Do() { public void run() { PlaneProvider p = (PlaneProvider) v.views[1].prov; v.views[1].setIndex(p.indexFor(new double[]{40, 0, 0})); } });
        Thread.sleep(500);
        ui(new Do() { public void run() { double mx = 0; RawImage r = v.views[1].img; for (int y = 0; y < r.h; y++) for (int x = 0; x < r.w; x++) mx = Math.max(mx, r.value(x, y)); s[0] = Math.round(mx) + " Bq/ml, SUV factor " + (r.suv > 0); } });
        check("a PET reformat keeps 60,000 Bq/ml and SUV", s[0].startsWith("60000") && s[0].endsWith("true"), s[0]);
        shot("06-mpr-in-viewer");
        ui(new Do() { public void run() { v.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE); } });
        Thread.sleep(2000);
        check("turning the phone keeps the images", v.views[0].img != null && !v.isDestroyed(), "");
        shot("07-landscape");
        ui(new Do() { public void run() { v.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT); } });
        Thread.sleep(1500);
        close(v);
    }

    void levels() throws Exception {
        final ViewerActivity v = viewer("1.77.5", "1.77.5.1.2");
        ui(new Do() { public void run() { v.applyLayout(1); v.load(1, Library.series("1.77.5.1")); v.link = true; v.setActive(0); v.views[0].setIndex(0); } });
        Thread.sleep(500);
        ui(new Do() { public void run() { v.views[0].setIndex(10); v.syncFrom(v.views[0]); } });
        Thread.sleep(1500);
        final double[] z = {0, 0};
        ui(new Do() { public void run() { z[0] = Compare.middle(v.views[0].prov, v.views[0].index)[2]; z[1] = v.views[1].prov.position(v.views[1].index)[2]; } });
        check("linked scrolling between tilted stacks stays on one level", Math.abs(z[0] - z[1]) <= 2, z[0] + " and " + z[1] + " mm");
        shot("08-linked-levels");
        close(v);
    }

    void mpr() throws Exception {
        final MprActivity m = (MprActivity) open(MprActivity.class, "series", "1.77.4.1");
        check("Advanced MPR opens", until(40, new Yes() { public boolean yes() { return m.views[0] != null && m.views[0].img != null && m.views[2] != null && m.views[2].img != null; } }), "");
        shot("09-advanced-mpr");
        final int before = Library.series("1.77.4.1").study.series.size();
        ui(new Do() { public void run() { m.saveSeries(1, 20, 0); } });
        check("a reformat is saved as a series", until(60, new Yes() { public boolean yes() { return Library.series("1.77.4.1").study.series.size() > before; } }), "");
        Thread.sleep(1500);
        close(m);
    }

    void vrt() throws Exception {
        final VrtActivity v = (VrtActivity) open(VrtActivity.class, "series", "1.77.4.1");
        check("3D opens", until(90, new Yes() { public boolean yes() { return v.vol != null && !v.busyNow; } }), v.gpu ? "by the graphics chip" : "by the processor");
        Thread.sleep(4000);
        shot("10-3d");
        ui(new Do() { public void run() { v.tissuesPanel(); } }); shot("11-3d-tissues");
        ui(new Do() { public void run() { v.sheet.close(); v.sessions(); } });
        Thread.sleep(1200);
        android.view.accessibility.AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        check("the first 3D session can be saved", root != null && !root.findAccessibilityNodeInfosByText("Save this session").isEmpty(), "");
        shot("18-3d-sessions");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        Thread.sleep(500);
        close(v);
    }

    void screens() throws Exception {
        Class<?>[] c = {SettingsActivity.class, GuideActivity.class, AboutActivity.class, WelcomeActivity.class, PacsActivity.class};
        for (int k = 0; k < c.length; k++) {
            Activity a = open(c[k]);
            Thread.sleep(500);
            check(c[k].getSimpleName() + " opens", a != null && !a.isFinishing(), "");
            shot((12 + k) + "-" + c[k].getSimpleName());
            close(a);
        }
        Activity t = open(TagActivity.class, "path", Library.series("1.77.3.1").first().file.getAbsolutePath());
        shot("17-tags");
        close(t);
        // deleting
        final Library.Study s = Library.study("1.77.3");
        final File f = s.series.get(0).images.get(0).file;
        Library.deleteStudy(s);
        check("a deleted study and its file are gone", Library.study("1.77.3") == null && !f.exists(), "");
    }
}
