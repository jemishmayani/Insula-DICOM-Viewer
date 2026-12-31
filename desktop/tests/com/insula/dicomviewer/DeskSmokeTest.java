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

    /** Drags through a list of points with the left button (for freehand shapes). */
    static void trace(Component c, int[][] pts) throws Exception {
        Point p = c.getLocationOnScreen();
        robot.mouseMove(p.x + pts[0][0], p.y + pts[0][1]);
        Thread.sleep(80);
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        for (int[] q : pts) { robot.mouseMove(p.x + q[0], p.y + q[1]); Thread.sleep(25); }
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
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
        // The toolbar switches to icons only when its labels don't fit; at no window width may it keep flipping
        // between the two (it did on a Windows screen in 1.19.0 builds).
        java.util.List<DeskUi.Btn> tools = new java.util.ArrayList<>();
        on(() -> DeskUi.collectTools(v.getContentPane(), tools));
        int flipping = -1;
        boolean sawCompact = false, sawFull = false;
        for (int width = 700; width <= 1600 && flipping < 0; width += 15) {
            final int ww = width;
            on(() -> { v.setExtendedState(JFrame.NORMAL); v.setBounds(0, 0, ww, 900); });
            idle(150);
            boolean[] first = new boolean[1];
            on(() -> first[0] = tools.get(0).compact);
            for (int i = 0; i < 12; i++) {
                Thread.sleep(25);
                boolean[] now = new boolean[1];
                on(() -> now[0] = tools.get(0).compact);
                if (now[0] != first[0]) { flipping = width; break; }
            }
            if (first[0]) sawCompact = true; else sawFull = true;
        }
        check(!tools.isEmpty() && flipping < 0 && sawCompact && sawFull, "toolbar settles at every window width (icons only when narrow, labels when wide)"
                + (flipping >= 0 ? ": flips at " + flipping + " px" : ""));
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
        System.out.println("Viewer layout and tools");
        // Drag a viewport header onto the other: the two series swap.
        Library.Series cur = DeskViewer.seriesOf(v.views[0]), prior = DeskViewer.seriesOf(v.views[1]);
        on(() -> { v.glass.move(v.headers[0], new Point(4, 4), cur, 0); v.glass.drop(v.views[1], new Point(60, 60)); });
        idle(500);
        check(DeskViewer.seriesOf(v.views[0]) == prior && DeskViewer.seriesOf(v.views[1]) == cur, "dragging a viewport header onto another swaps them");
        // Drag a series card onto a viewport.
        on(() -> { v.glass.move(v.strip, new Point(20, 20), cur, -1); v.glass.drop(v.views[0], new Point(60, 60)); });
        idle(500);
        check(DeskViewer.seriesOf(v.views[0]) == cur, "dragging a series card onto a viewport shows it there");
        on(() -> v.applyGrid(3, 3));
        idle(600);
        check(v.visibleCount() == 9 && v.grid.getComponentCount() == 9, "layout picker gives a 3 × 3 grid");
        shot("viewer_grid");
        on(() -> v.applyGrid(1, 2));
        idle(400);
        // Triangulation: the same series in both viewports, unlinked, at different slices.
        on(() -> { v.setLink(false); v.load(1, cur); v.views[0].setIndex(20); v.views[1].setIndex(40); v.setActive(0); });
        idle(600);
        on(() -> v.selectTool(DeskView.T_TRI));
        DeskView ta = v.views[0];
        drag(ta, ta.getWidth() / 2 + 40, ta.getHeight() / 2 - 20, ta.getWidth() / 2 + 41, ta.getHeight() / 2 - 20, InputEvent.BUTTON1_DOWN_MASK);
        check(v.views[1].index == 20 && ta.triMark != null && v.views[1].triMark != null
                && Math.abs(v.views[1].triMark[0] - ta.triMark[0]) < 0.6 && Math.abs(v.views[1].triMark[1] - ta.triMark[1]) < 0.6,
                "triangulation moves the other viewport to the same point");
        shot("viewer_tri");
        // New measuring tools on a fresh slice.
        on(() -> { v.selectTool(DeskView.T_CIRCLE); ta.setIndex(30); });
        idle(400);
        int cw = ta.getWidth(), chh = ta.getHeight();
        int n0 = ta.annotations().size();
        drag(ta, cw / 2, chh / 2, cw / 2 + 50, chh / 2, InputEvent.BUTTON1_DOWN_MASK);
        on(() -> v.selectTool(DeskView.T_FREEHAND));
        int[][] loop = new int[24][];
        for (int i = 0; i < 24; i++) loop[i] = new int[]{(int) (cw / 2 - 120 + 40 * Math.cos(i * Math.PI / 12)), (int) (chh / 2 + 60 + 40 * Math.sin(i * Math.PI / 12))};
        trace(ta, loop);
        on(() -> v.selectTool(DeskView.T_PATH));
        trace(ta, new int[][]{{cw / 2 - 150, chh / 2 - 120}, {cw / 2 - 100, chh / 2 - 140}, {cw / 2 - 40, chh / 2 - 120}, {cw / 2, chh / 2 - 150}});
        java.util.List<Ann> made = ta.annotations();
        boolean circle = false, free = false, path = false;
        for (Ann an : made) {
            String dsc = Measure.describe(ta.img, an);
            if (an.type == DeskView.T_CIRCLE && dsc.contains("Area") && dsc.contains("Mean")) circle = true;
            if (an.type == DeskView.T_FREEHAND && dsc.contains("Area") && dsc.contains("Mean")) free = true;
            if (an.type == DeskView.T_PATH && dsc.contains("mm")) path = true;
        }
        check(made.size() == n0 + 3 && circle && free && path, "circle, freehand, and curve-length tools measure");
        on(() -> v.selectTool(DeskView.T_SCROLL));
        shot("viewer_tools");
        File pdf = new File(Library.exportDir, "smoke.pdf");
        DeskPdf doc = new DeskPdf();
        DeskPdf.Page pg = new DeskPdf.Page();
        pg.lines.add("Smoke test");
        pg.image = d.snapshot(true);
        doc.pages.add(pg);
        doc.write(pdf);
        check(pdf.length() > 1000 && new String(java.nio.file.Files.readAllBytes(pdf.toPath()), "ISO-8859-1").startsWith("%PDF-1.4"), "key-image PDF is written");
        doc = new DeskPdf();
        pg = new DeskPdf.Page();
        pg.lines.add("\u092a\u091f\u0947\u0932, \u0906\u0936\u093e   ID 7");
        doc.pages.add(pg);
        doc.write(pdf);
        String pdfText = new String(java.nio.file.Files.readAllBytes(pdf.toPath()), "ISO-8859-1");
        check(pdfText.contains("/Im1 Do") && !pdfText.contains("???"), "a name in Hindi is drawn in the PDF, not turned into question marks");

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
        // GPU: on a runtime with Java 22+ and an OpenGL driver (Mesa in CI), 3D should run on it; otherwise say why.
        System.out.println("  GPU: " + (t.gpuName != null ? t.gpuName : DeskGpu.status()));
        if (System.getenv("INSULA_EXPECT_GPU") != null) check(t.gpuName != null, "3D renders on the GPU");
        on(t::tissuesPanel);
        idle(2500);
        shot("vrt");
        on(t::dispose);

        System.out.println("Background tasks");
        final DeskUi.Busy[] job = new DeskUi.Busy[1];
        on(() -> { job[0] = new DeskUi.Busy(DeskLibrary.instance, "Smoke test task 40%"); job[0].setVisible(true); });
        idle(300);
        on(() -> job[0].minimize());
        idle(400);
        boolean pill = false;
        for (Component k : DeskLibrary.instance.getLayeredPane().getComponentsInLayer(JLayeredPane.PALETTE_LAYER)) pill |= k instanceof DeskUi.Busy.Pill;
        on(() -> DeskLibrary.instance.showTransfers());
        idle(500);
        check(!job[0].isVisible() && pill && DeskLibrary.instance.runRows.size() == 1, "a minimised task shows as a pill and on the Transfers page");
        shot("transfers_running");
        on(() -> job[0].close());
        idle(400);
        on(() -> DeskLibrary.instance.setPage(0));

        System.out.println("DSA");
        on(v::dispose);
        Library.ImageInfo xa = Library.importBytes(dsaPhantom(), new int[3]);
        check(xa != null && xa.maskFrames != null && xa.frameTimes != null, "angiography run imported with its mask and frame times");
        SwingUtilities.invokeLater(() -> { DeskLibrary.instance.refresh(); DeskViewer.open(Library.study(xa.studyUid), xa.seriesUid); });
        DeskViewer av = null;
        for (int i = 0; i < 120 && av == null; i++) { Thread.sleep(250); DeskViewer o = DeskViewer.OPEN.get(xa.studyUid); if (o != null && o.isShowing()) av = o; }
        final DeskViewer x = av;
        check(x != null, "angiography viewer opens");
        idle(1200);
        closeDialogs();
        on(() -> { x.setExtendedState(JFrame.NORMAL); x.setBounds(0, 0, 1500, 950); });
        DeskView xd = x.av();
        check(xd.prov instanceof Dsa.Provider && x.dsaUi.row.isVisible(), "run is shown subtracted, as the file recommends");
        on(() -> xd.setIndex(10));
        for (int i = 0; i < 40 && (xd.img == null || xd.loading); i++) Thread.sleep(100);
        idle(300);
        check(xd.img != null && xd.wc == 0 && xd.img.min < -100, "subtracted frame shows the vessels on a zero background");
        check(x.delay(xd) == 250 && Math.abs(Dsa.frameDelay(xd.prov, 3) - 66.7) < 1e-6, "loop plays at the recorded, variable frame rate");
        on(() -> xd.setIndex(18));
        idle(500);
        on(() -> x.dsaUi.autoShift());
        Dsa.Run run = ((Dsa.Provider) xd.prov).dsa.run(18);
        for (int i = 0; i < 50 && run.shiftX == 0; i++) Thread.sleep(100);
        idle(800);
        check(Math.abs(run.shiftX - 2.5) < 0.3 && Math.abs(run.shiftY + 1.5) < 0.3, "automatic pixel shift undoes the movement");
        idle(4500);   // let the toast fade
        shot("dsa");
        on(() -> x.setBounds(0, 0, 1050, 800));
        idle(800);
        check(x.dsaUi.row.getHeight() > 40, "DSA controls wrap onto two lines in a narrow window");
        shot("dsa_narrow");
        on(() -> x.dsaUi.toggle());
        idle(500);
        check(xd.prov instanceof SliceProvider.SeriesProvider, "native images on request");
        on(x::dispose);

        System.out.println("Dialogs");
        SwingUtilities.invokeLater(() -> DeskSettings.open(DeskLibrary.instance));
        idle(1200);
        shot("settings");
        // settings stay open while other windows are used from them
        SwingUtilities.invokeLater(() -> DeskSettings.open(DeskLibrary.instance, "Help"));
        idle(500);
        SwingUtilities.invokeLater(() -> DeskGuide.open(DeskSettings.instance));
        idle(1000);
        check(DeskSettings.instance != null && DeskSettings.instance.isShowing(), "settings stay open when the guide opens from them");
        shot("settings_guide");
        closeDialogs();
        idle(300);
        SwingUtilities.invokeLater(() -> DeskSettings.open(DeskLibrary.instance, "About"));
        idle(1000);
        shot("settings_about");
        closeDialogs();
        idle(300);
        SwingUtilities.invokeLater(() -> DeskDisc.open(DeskLibrary.instance, new java.util.ArrayList<>(Library.studies)));
        idle(1500);
        shot("export_disc");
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

    /** A synthetic angiography run, as tests/python/make_dsa_phantom.py makes for the core test. */
    static byte[] dsaPhantom() throws Exception {
        int n = 256, frames = 24;
        short[] px = new short[n * n * frames];
        for (int f = 0; f < frames; f++)
            for (int y = 0; y < n; y++)
                for (int xx = 0; xx < n; xx++) {
                    double X = xx, Y = y;
                    if (f >= 14) { X -= 2.5; Y += 1.5; }
                    double a = 0.6 + 0.4 * Math.sin(X / 9) * Math.cos(Y / 13);
                    a += 0.8 * sig((X - 80) / 0.8) * sig((110 - X) / 0.8) + 0.5 * sig((60 - Math.hypot(X - 180, Y - 70)) / 0.8);
                    if (f >= 6) {
                        double fill = Math.min(1, (f - 5) / 3.0), d1 = Math.abs(Y - (128 + 30 * Math.sin(X / 40))), d2 = Math.abs(X - (200 + 10 * Math.cos(Y / 30)));
                        a += 0.15 * fill * (Math.exp(-Math.pow(d1 / 2.5, 2)) + Math.exp(-Math.pow(d2 / 2.0, 2)));
                    }
                    px[f * n * n + y * n + xx] = (short) Math.round(3000 * Math.exp(-a));
                }
        DicomWriter w = new DicomWriter();
        String sop = DicomWriter.newUid(), cls = "1.2.840.10008.5.1.4.1.1.12.1";
        w.str(0x00080016, "UI", cls); w.str(0x00080018, "UI", sop);
        w.str(0x00080060, "CS", "XA"); w.str(0x00081030, "LO", "DSA phantom"); w.str(0x0008103E, "LO", "Synthetic run");
        w.str(0x00100010, "PN", "PHANTOM^DSA"); w.str(0x00100020, "LO", "DSA-SMOKE");
        w.str(0x0020000D, "UI", DicomWriter.newUid()); w.str(0x0020000E, "UI", DicomWriter.newUid());
        w.str(0x00200011, "IS", "1"); w.str(0x00200013, "IS", "1");
        w.str(0x00280008, "IS", String.valueOf(frames));
        StringBuilder ftv = new StringBuilder("0");
        for (int f = 1; f < frames; f++) ftv.append('\\').append(f < 10 ? "66.7" : "250");
        w.str(0x00181065, "DS", ftv.toString());
        w.us(0x00280002, 1); w.str(0x00280004, "CS", "MONOCHROME2"); w.us(0x00280010, n); w.us(0x00280011, n);
        w.us(0x00280100, 16); w.us(0x00280101, 12); w.us(0x00280102, 11); w.us(0x00280103, 0);
        w.str(0x00281040, "CS", "LIN"); w.str(0x00281090, "CS", "SUB");
        java.io.ByteArrayOutputStream item = new java.io.ByteArrayOutputStream();
        byte[] op = DicomWriter.strEl(0x00286101, "CS", "AVG_SUB");
        byte[] mf = DicomWriter.element(0x00286110, "US", new byte[]{1, 0, 2, 0, 3, 0});
        item.write(new byte[]{(byte) 0xFE, (byte) 0xFF, 0x00, (byte) 0xE0});
        int len = op.length + mf.length;
        item.write(new byte[]{(byte) len, (byte) (len >> 8), (byte) (len >> 16), (byte) (len >> 24)});
        item.write(op); item.write(mf);
        w.bytes(0x00286100, "SQ", item.toByteArray());
        w.pixels16(px);
        return w.toBytes(cls, sop);
    }

    static double sig(double v) { return 1 / (1 + Math.exp(-v)); }

    static void deleteTree(File f) {
        File[] k = f.listFiles();
        if (k != null) for (File c : k) deleteTree(c);
        f.delete();
    }
}
