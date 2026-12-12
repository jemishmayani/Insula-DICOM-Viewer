/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.concurrent.atomic.AtomicReference;

import javax.imageio.ImageIO;
import javax.swing.*;

/**
 * Starts the desktop app on a (virtual) screen and drives it: library, demo study, viewer with a measurement and
 * windowing, compare, MPR with oblique planes and a saved reformat, 3D VRT, settings, guide, PACS, and About.
 * Fails on any uncaught exception. Screenshots go to the folder given as the first argument.
 *   xvfb-run java -cp InsulaDICOMViewer.jar:classes com.insula.dicomviewer.DeskSmokeTest out/
 */
public final class DeskSmokeTest {
    static final AtomicReference<Throwable> failure = new AtomicReference<>();
    static File out;
    static Robot robot;
    static int step;

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("  ok  " + what); }
    static void on(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); }
    static void idle(long ms) throws Exception { Thread.sleep(ms); SwingUtilities.invokeAndWait(() -> { }); }

    static void shot(String name) throws Exception {
        idle(600);
        BufferedImage b = robot.createScreenCapture(new Rectangle(Toolkit.getDefaultToolkit().getScreenSize()));
        ImageIO.write(b, "png", new File(out, String.format("%02d_%s.png", ++step, name)));
    }

    static void closeDialogs() throws Exception { for (Window w : Window.getWindows()) if (w instanceof JDialog && w.isShowing()) on(w::dispose); idle(200); }

    static <T extends Window> T waitFor(Class<T> c, int seconds) throws Exception {
        for (int i = 0; i < seconds * 4; i++) {
            for (Window w : Window.getWindows()) if (c.isInstance(w) && w.isShowing()) return c.cast(w);
            Thread.sleep(250);
        }
        throw new AssertionError("No " + c.getSimpleName() + " window appeared");
    }

    static void drag(Component c, int x0, int y0, int x1, int y1, int mask) throws Exception {
        Point p = c.getLocationOnScreen();
        robot.mouseMove(p.x + x0, p.y + y0);
        Thread.sleep(80);
        robot.mousePress(mask);
        Thread.sleep(80);
        for (int i = 1; i <= 20; i++) { robot.mouseMove(p.x + x0 + (x1 - x0) * i / 20, p.y + y0 + (y1 - y0) * i / 20); Thread.sleep(20); }
        robot.mouseRelease(mask);
        idle(300);
    }

    public static void main(String[] a) throws Exception {
        out = new File(a.length > 0 ? a[0] : "desktop/out/smoke");
        out.mkdirs();
        File data = new File(out, "data");
        deleteTree(data);
        System.setProperty("insula.data", data.getAbsolutePath());
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { failure.compareAndSet(null, e); e.printStackTrace(); });
        robot = new Robot();
        DeskPlatform pl = new DeskPlatform();
        Platform.set(pl);
        pl.prefs("insula").edit().putBoolean("disclaimer", true).putBoolean("desk_viewer_tips", true).putBoolean("desk_mpr_hint", true)
                .putBoolean("desk_vrt_help", true).putBoolean("vrt_beta_seen", true).putInt("mpr_layout", DeskMpr.LAYOUT_FOUR).commit();
        int code = 0;
        try {
            run();
            if (failure.get() != null) throw new AssertionError("Uncaught exception: " + failure.get());
            System.out.println("DESKTOP SMOKE TEST PASSED");
        } catch (Throwable t) {
            t.printStackTrace();
            System.out.println("DESKTOP SMOKE TEST FAILED: " + t);
            code = 1;
        }
        System.exit(code);
    }

    static void run() throws Exception {
        System.out.println("Library");
        DeskMain.main(new String[0]);
        for (int i = 0; i < 40 && (DeskLibrary.instance == null || !Library.scanned); i++) Thread.sleep(250);
        check(DeskLibrary.instance != null && DeskLibrary.instance.isShowing(), "library window opens");
        idle(500);
        check(DeskLibrary.instance.studyModel.isEmpty(), "new library is empty");
        shot("library_empty");

        System.out.println("Demo study and viewer");
        SwingUtilities.invokeLater(() -> DeskLibrary.instance.demo());
        DeskViewer v = waitFor(DeskViewer.class, 120);
        idle(1500);
        closeDialogs();
        check(DeskLibrary.instance.studyModel.size() == 2, "demo adds a prior and a current study");
        on(() -> { v.setExtendedState(JFrame.NORMAL); v.setBounds(0, 0, 1500, 950); });
        idle(800);
        DeskView d = v.av();
        check(d.img != null && d.count() == 48, "viewer shows the 48-slice series");
        on(() -> d.setIndex(24));
        idle(300);
        on(() -> v.selectTool(DeskView.T_LENGTH));
        int w = d.getWidth(), h = d.getHeight();
        drag(d, w / 2 - 120, h / 2 - 40, w / 2 + 100, h / 2 + 30, InputEvent.BUTTON1_DOWN_MASK);
        check(d.annotations().size() == 1 && Measure.describe(d.img, d.annotations().get(0)).contains("mm"), "length measurement in mm");
        double wc = d.wc;
        drag(d, 120, 120, 170, 160, InputEvent.BUTTON3_DOWN_MASK);
        check(d.wc != wc, "right-drag changes the window");
        int before = d.index;
        Point p = d.getLocationOnScreen();
        robot.mouseMove(p.x + w / 2, p.y + h / 2);
        robot.mouseWheel(3);
        idle(400);
        check(d.index == before + 3, "mouse wheel scrolls three images");
        shot("viewer_measure");
        on(() -> v.startCompare(Library.study(DemoStudy.studyUid(0))));
        idle(1500);
        check(v.visibleCount() == 2 && DeskViewer.seriesOf(v.views[1]).study.uid.equals(DemoStudy.studyUid(0)), "compare shows the prior study");
        on(() -> v.views[0].setIndex(10));
        idle(300);
        check(v.views[1].index == 10, "linked viewports scroll together");
        shot("viewer_compare");
        File pdf = new File(Library.exportDir, "smoke.pdf");
        DeskPdf doc = new DeskPdf();
        DeskPdf.Page pg = new DeskPdf.Page();
        pg.lines.add("Smoke test");
        pg.image = d.snapshot(true);
        doc.pages.add(pg);
        doc.write(pdf);
        check(pdf.length() > 1000 && new String(java.nio.file.Files.readAllBytes(pdf.toPath()), "ISO-8859-1").startsWith("%PDF-1.4"), "key-image PDF is written");

        System.out.println("MPR");
        SwingUtilities.invokeLater(() -> v.mpr(v.activeSeries(), -1, -1, 0));
        DeskMpr m = waitFor(DeskMpr.class, 120);
        idle(1000);
        closeDialogs();
        on(() -> m.setBounds(0, 0, 1500, 950));
        idle(4000);
        check(m.views[0].img != null && m.views[1].img != null && m.views[2].img != null, "three planes render");
        check(m.r3img != null, "3D view renders");
        on(() -> m.rotateOthers(0, 0.35));
        idle(500);
        check(m.headers[1].text.contains("oblique"), "rotating a plane makes it oblique");
        shot("mpr");
        int seriesBefore = v.study.series.size();
        on(() -> m.saveSeries(0, 5, 0));
        for (int i = 0; i < 120 && v.study.series.size() == seriesBefore; i++) Thread.sleep(250);
        idle(500);
        check(v.study.series.size() == seriesBefore + 1, "saving a reformat adds a series to the study");
        closeDialogs();
        on(m::dispose);

        System.out.println("3D VRT");
        SwingUtilities.invokeLater(() -> v.vrt(v.activeSeries(), "bone"));
        DeskVrt t = waitFor(DeskVrt.class, 30);
        on(() -> t.setBounds(0, 0, 1500, 950));
        for (int i = 0; i < 480 && (t.vol == null || t.stage.shown == null); i++) Thread.sleep(250);
        idle(1500);
        closeDialogs();
        check(t.vol != null && t.stage.shown != null, "3D volume is built and rendered");
        on(t::tissuesPanel);
        idle(2500);
        shot("vrt");
        on(t::dispose);

        System.out.println("Dialogs");
        on(v::dispose);
        SwingUtilities.invokeLater(() -> DeskSettings.open(DeskLibrary.instance));
        idle(1200);
        shot("settings");
        closeDialogs();
        SwingUtilities.invokeLater(() -> DeskGuide.open(DeskLibrary.instance));
        idle(1200);
        shot("guide");
        closeDialogs();
        SwingUtilities.invokeLater(() -> DeskPacs.open(DeskLibrary.instance));
        idle(1200);
        closeDialogs();
        check(DeskPacs.instance != null && DeskPacs.instance.isShowing(), "PACS window opens");
        on(DeskPacs.instance::dispose);
        SwingUtilities.invokeLater(() -> DeskAbout.open(DeskLibrary.instance));
        idle(1200);
        shot("about");
        closeDialogs();
        on(() -> DeskLibrary.instance.refresh());
        shot("library");
    }

    static void deleteTree(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File c : k) deleteTree(c);
        f.delete();
    }
}
