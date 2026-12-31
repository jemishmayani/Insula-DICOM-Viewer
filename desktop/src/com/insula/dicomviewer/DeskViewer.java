/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;
import java.util.List;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/**
 * A study window: a series panel (cards you can click or drag onto a viewport), up to sixteen linked viewports, and a
 * toolbar with the tools in groups, each with a menu of its own (the small arrow next to it).
 */
final class DeskViewer extends JFrame implements DeskView.Listener {
    static final int MAX = 16;
    /** Layouts by number, as rows × columns (kept for older callers). */
    static final int[][] LAYOUTS = {{1, 1}, {2, 1}, {1, 2}, {3, 1}, {1, 3}, {2, 2}};
    static final int[][] PRESET_GRIDS = {{1, 1}, {1, 2}, {2, 1}, {2, 2}, {1, 3}, {3, 1}, {2, 3}, {3, 3}, {3, 4}, {4, 4}};

    /** A mouse tool in a toolbar group. */
    static final class Tl {
        final int id; final String icon, name, key, tip;
        Tl(int id, String icon, String name, String key, String tip) { this.id = id; this.icon = icon; this.name = name; this.key = key; this.tip = tip; }
    }
    static final Tl[] MEASURE = {
            new Tl(DeskView.T_LENGTH, "length", "Length", "L", "Drag from one end to the other"),
            new Tl(DeskView.T_PATH, "curve", "Curve length", "U", "Drag along a curved structure"),
            new Tl(DeskView.T_PTLINE, "ptline", "Point to line", "D", "Draw a line, then click a point: midline shift, Chamberlain"),
            new Tl(DeskView.T_RATIO, "ratio", "Ratio of two lengths", "", "Draw the first line, then the second; shows first ÷ second"),
            new Tl(DeskView.T_ANGLE, "angle", "Angle", "A", "Drag the first arm, then click the end of the second"),
            new Tl(DeskView.T_COBB, "cobb", "Cobb angle", "C", "Draw two lines; the angle between them"),
            new Tl(DeskView.T_ABC, "abc", "Hematoma volume (ABC/2)", "B", "Draw the longest diameter, then the one at right angles"),
    };
    static final Tl[] ROI = {
            new Tl(DeskView.T_ELLIPSE, "ellipse", "Ellipse", "E", "Area, mean, SD, min and max"),
            new Tl(DeskView.T_CIRCLE, "circle", "Circle", "O", "Drag from the centre outwards"),
            new Tl(DeskView.T_RECT, "rect", "Rectangle", "R", "Area, mean, SD, min and max"),
            new Tl(DeskView.T_FREEHAND, "freehand", "Freehand or polygon", "H", "Drag round a region (it closes when you let go), or click corners and double-click to close a polygon"),
            new Tl(DeskView.T_PROBE, "probe", "Pixel value", "V", "The value (HU on CT) under a point"),
    };
    static final Tl[] ANNOTATE = {
            new Tl(DeskView.T_ARROW, "arrow", "Arrow with label", "N", "Drag from the tip"),
            new Tl(DeskView.T_TEXT, "text", "Text", "Shift+N", "Click where the text goes"),
            new Tl(DeskView.T_SELECT, "select", "Select and edit", "M", "Move, resize, label, or delete marks"),
            new Tl(DeskView.T_ERASE, "eraser", "Eraser", "X", "Click a mark to remove it"),
    };
    /** Every drawing tool as {id, icon, tip}, for the MPR window's tool rail. */
    static final Object[][] MEASURE_TOOLS = railTools();

    static Object[][] railTools() {
        List<Object[]> l = new ArrayList<>();
        l.add(new Object[]{DeskView.T_SELECT, "select", "Select and edit (M)"});
        for (Tl[] g : new Tl[][]{MEASURE, ROI}) for (Tl t : g) l.add(new Object[]{t.id, t.icon, t.name + (t.key.isEmpty() ? "" : " (" + t.key + ")")});
        l.add(new Object[]{DeskView.T_ARROW, "arrow", "Arrow with label (N)"});
        l.add(new Object[]{DeskView.T_TEXT, "text", "Text"});
        l.add(new Object[]{DeskView.T_ERASE, "eraser", "Eraser: click a mark (X)"});
        return l.toArray(new Object[0][]);
    }
    static final Map<String, DeskViewer> OPEN = new HashMap<>();

    final Library.Study study;
    final List<Library.Series> seriesList = new ArrayList<>();
    final DeskView[] views = new DeskView[MAX];
    final JPanel[] ports = new JPanel[MAX];
    final DeskUi.Btn[] headers = new DeskUi.Btn[MAX];
    int rows = 1, cols = 1, layout = 0, active = 0, fps = 10, tool = DeskView.T_SCROLL, maximized = -1;
    int lastMeasure = DeskView.T_LENGTH, lastRoi = DeskView.T_ELLIPSE, lastAnnot = DeskView.T_ARROW, zoomTool = DeskView.T_ZOOM;
    /** Rock: play forwards then backwards (good for angiography runs). Clean: no text, scale bar, or reference lines. */
    boolean bounce, clean, spineShown = true;
    /** Apply the default layout (hanging protocol) once the study type is known; not when opened on a chosen series. */
    boolean hang;
    int playDir = 1;
    boolean link = true, loop, crossRefs = true, refEnds, syncWl, showAnn = true, showMeas = true, teacher, syncing, panelShown = true, triTold;
    final double[] align = new double[MAX];
    final boolean[] wlTouched = new boolean[MAX];
    String studyType = StudyType.GENERAL;
    StudyType.Profile profile = StudyType.profile(StudyType.GENERAL, "");
    StudyType.Shortcut activeShortcut;
    DeskView resultView;
    Ann resultAnn;
    List<Ann> resultList;
    String resultRef = "";
    final JPanel grid = new JPanel();
    JPanel quickRow;
    JComponent titleBox;
    DeskUi.Drawer seriesPane;
    PatientCard patientCard;
    final DragGlass glass = new DragGlass();
    /** The series list; it follows the panel's width so cards are never cut off. */
    final JPanel strip = new TrackingPanel();

    static class TrackingPanel extends JPanel implements Scrollable {
        TrackingPanel() { setLayout(new BoxLayout(this, BoxLayout.Y_AXIS)); setOpaque(false); }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle r, int o, int d) { return 40; }
        public int getScrollableBlockIncrement(Rectangle r, int o, int d) { return r.height - 40; }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
    }
    final JPanel presetRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    final JPanel hintBar = new JPanel(new BorderLayout(10, 0)), selBar = new JPanel(new BorderLayout(10, 0));
    final JLabel hintText = DeskUi.label("", 13.5f, DeskUi.TEXT), selText = DeskUi.label("", 14, DeskUi.TEXT), title = DeskUi.title("", 15);
    final Map<String, DeskUi.Btn> quick = new HashMap<>();
    DeskUi.Btn keyBtn, labelBtn;
    final DeskTicker cine = new DeskTicker(this::playTick);
    final Motion.Play play = new Motion.Play();
    /** Playing waits for a slice that's still being read. */
    boolean playWaits;
    final DeskDsa dsaUi = new DeskDsa(this);
    /** Play runs at the speed they were recorded (Frame Time / Frame Time Vector) when the file says. */
    boolean recordedSpeed = true;
    final javax.swing.Timer saveWl = new javax.swing.Timer(700, e -> saveWindows());

    static void open(Library.Study s, String seriesUid) {
        DeskViewer v = OPEN.get(s.uid);
        if (v != null && v.isDisplayable()) {
            if (v.getExtendedState() == ICONIFIED) v.setExtendedState(NORMAL);
            raise(v);
            if (seriesUid != null) { Library.Series se = Library.series(seriesUid); if (se != null && se.parts().size() > 1) se = se.parts().get(0); if (se != null) v.load(v.active, se); }
            return;
        }
        v = new DeskViewer(s, seriesUid);
        OPEN.put(s.uid, v);
        v.setVisible(true);
        raise(v);
    }

    /**
     * Keeps a newly opened viewer in front. The double-click that opened it ends in the library window (the mouse
     * release and the list taking focus), and on Windows that brought the library back over the new viewer.
     */
    static void raise(DeskViewer v) {
        SwingUtilities.invokeLater(() -> { v.toFront(); v.requestFocus(); });
        javax.swing.Timer t = new javax.swing.Timer(350, e -> {
            Window active = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
            if (v.isDisplayable() && (active == null || active == DeskLibrary.instance)) { v.toFront(); v.requestFocus(); }
        });
        t.setRepeats(false);
        t.start();
    }

    /** Closes every window showing the study (viewer, MPR and 3D), so none saves captures back into a deleted study. */
    static void closeFor(Library.Study s) {
        DeskViewer v = OPEN.remove(s.uid);
        if (v != null) v.dispose();
        for (java.awt.Window w : java.awt.Window.getWindows()) {
            Library.Series se = w instanceof DeskMpr ? ((DeskMpr) w).series : w instanceof DeskVrt ? ((DeskVrt) w).series : null;
            if (se != null && se.study == s) w.dispose();
        }
    }

    DeskViewer(Library.Study s, String startSeries) {
        super(s.displayName(false));
        study = s;
        setIconImages(DeskMain.icons());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        for (Library.Series se : Library.displaySeries(study)) if (!se.slices().isEmpty()) seriesList.add(se);
        teacher = DeskActions.prefs().getBoolean("teacher", false);
        hang = startSeries == null;
        fps = DeskActions.prefs().getInt("fps", 10);
        recordedSpeed = DeskActions.prefs().getBoolean("cine_recorded", true);
        bounce = DeskActions.prefs().getBoolean("cine_rock", false);
        crossRefs = DeskActions.prefs().getBoolean("cross_refs", true);
        panelShown = DeskActions.prefs().getBoolean("series_panel", true);
        saveWl.setRepeats(false);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(DeskUi.BG);
        JPanel north = DeskUi.col();
        north.add(topBar());
        hintBar.setBackground(DeskUi.SELECT);
        hintBar.setBorder(new EmptyBorder(6, 16, 6, 8));
        hintBar.add(hintText, BorderLayout.CENTER);
        hintBar.add(DeskUi.ghost("close", "Hide", e -> endShortcut()), BorderLayout.EAST);
        hintBar.setVisible(false);
        north.add(hintBar);
        root.add(north, BorderLayout.NORTH);
        root.add(seriesPanel(), BorderLayout.WEST);
        grid.setBackground(DeskUi.BG);
        grid.setBorder(new EmptyBorder(4, 4, 4, 4));
        root.add(grid, BorderLayout.CENTER);
        JPanel south = DeskUi.col();
        south.setOpaque(true);
        south.setBackground(DeskUi.BAR);
        selBar.setBackground(DeskUi.CARD);
        selBar.setBorder(new EmptyBorder(4, 16, 4, 8));
        selBar.add(selText, BorderLayout.CENTER);
        JPanel sb = DeskUi.row(2);
        labelBtn = DeskUi.ghost("label", "Edit label", e -> editLabel());
        sb.add(labelBtn);
        sb.add(DeskUi.ghost("copy", "Duplicate (Ctrl+D)", e -> av().duplicateSelected()));
        sb.add(DeskUi.ghost("trash", "Delete (Delete)", e -> av().deleteSelected()));
        sb.add(DeskUi.ghost("close", "Deselect (Esc)", e -> { DeskView d = av(); d.selected = null; d.notifySel(); d.repaint(); }));
        selBar.add(sb, BorderLayout.EAST);
        selBar.setVisible(false);
        south.add(selBar);
        presetRow.setOpaque(false);
        presetRow.setBorder(new EmptyBorder(7, 10, 7, 10));
        south.add(dsaUi.row);
        south.add(presetRow);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        setGlassPane(glass);
        for (int k = 0; k < MAX; k++) buildPort(k);
        keys(root);

        Library.Series first = startSeries != null ? Library.series(startSeries) : (seriesList.isEmpty() ? null : seriesList.get(0));
        if (first != null && first.parts().size() > 1) first = first.parts().get(0);
        if (first != null && !first.slices().isEmpty()) load(0, first);
        buildStrip();
        applyLayout(0);
        selectTool(DeskView.T_SCROLL);
        setActive(0);
        updateTitle();
        setPanel(panelShown);
        Library.ImageInfo fi = first != null ? first.first() : null;
        if (fi != null && fi.frameTime > 0) showFps((int) Math.round(1000 / fi.frameTime));   // the run's own speed, without changing your default
        detectStudyType(first);
        List<Library.Series> docs = DocSummary.nonImage(study);
        if (!docs.isEmpty()) SwingUtilities.invokeLater(() -> {
            if (seriesList.isEmpty()) DeskActions.showDocs(this, docs);
            else DeskUi.toast(this, "This study also has " + docs.size() + (docs.size() == 1 ? " report or document" : " reports or documents") + ": More › Reports and documents.");
        });

        Rectangle b = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1440, b.width - 40), Math.min(920, b.height - 40));
        setLocationRelativeTo(null);
        setMinimumSize(new Dimension(900, 600));
        if (b.width < 1600) setExtendedState(MAXIMIZED_BOTH);
        addWindowListener(new WindowAdapter() {
            public void windowClosed(WindowEvent e) { cine.stop(); saveWindows(); OPEN.remove(study.uid); }
            public void windowOpened(WindowEvent e) { if (!DeskActions.prefs().getBoolean("desk_viewer_tips2", false)) SwingUtilities.invokeLater(() -> tips()); }
        });
    }

    // ---------------- toolbar ----------------
    JComponent topBar() {
        JPanel bar = new JPanel(new BorderLayout(6, 0));
        bar.setBackground(DeskUi.BAR);
        bar.setBorder(new EmptyBorder(3, 6, 3, 6));
        // The patient's name sits in the series panel; with the panel hidden it moves here.
        JPanel left = new JPanel(new BorderLayout()) {
            public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                int room = DeskViewer.this.getWidth() - (quickRow == null ? 1000 : quickRow.getPreferredSize().width) - 40;
                return new Dimension(Math.min(d.width, Math.max(180, room)), d.height);
            }
        };
        left.setOpaque(false);
        left.setBorder(new EmptyBorder(0, 8, 0, 4));
        title.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        title.addMouseListener(new MouseAdapter() { public void mouseClicked(MouseEvent e) { DeskActions.studyInfo(DeskViewer.this, study, teacher); } });
        left.add(title, BorderLayout.CENTER);
        titleBox = left;
        bar.add(left, BorderLayout.WEST);
        JPanel q = DeskUi.row(0);
        quickRow = q;
        qItem(q, "panel", "sidebar", "Panel", "Show or hide the series panel", e -> setPanel(!panelShown));
        split(q, "layout", "lay4", "Layout", "Viewports: pick rows and columns (up to 4 × 4)", null, this::layoutPopup);
        // Playback: Back, Movie (with its speed arrow), and Next in one shared box, each keeping its own border.
        JPanel pg = playGroup();
        qItem(pg, "prevf", "prevframe", "Back", "Previous frame (comma)", e -> frameStep(-1));
        split(pg, "play", "movie", "Movie", "Play the series (Space). Arrow: speed, loop or rock, frame by frame", e -> setLoop(!loop), this::movieMenu);
        ((Split) quick.get("play")).value = () -> { DeskView v = av(); return recordedSpeed && v != null && v.prov != null && Dsa.timed(v.prov) ? "Rec" : String.valueOf(fps); };
        qItem(pg, "nextf", "nextframe", "Next", "Next frame (full stop)", e -> frameStep(1));
        q.add(pg);
        q.add(sep());
        qItem(q, "scroll", "layers", "Stack", "Left button scrolls through images (S)", e -> selectTool(DeskView.T_SCROLL));
        split(q, "window", "brightness", "WL", "Left button sets window level and width (W). The right button always does. Arrow: presets", e -> selectTool(DeskView.T_WL), this::wlMenu);
        split(q, "zoom", "search", "Zoom", "Left button zooms (Z). Ctrl+wheel always does. Arrow: magnifier, fit, actual pixels", e -> selectTool(zoomTool), this::zoomMenu);
        qItem(q, "pan", "move", "Pan", "Left button moves the image (P). The middle button always does.", e -> selectTool(DeskView.T_PAN));
        qItem(q, "tri", "tri", "Tri", "Triangulation (T): click or drag on an image; the other viewports jump to the same point", e -> selectTool(DeskView.T_TRI));
        q.add(sep());
        split(q, "measure", "length", "Measure", "Lengths and angles. Arrow: every measuring tool", e -> selectTool(lastMeasure), this::measureMenu);
        split(q, "roi", "ellipse", "ROI", "Regions: area, mean, SD. Arrow: ellipse, circle, rectangle, freehand, pixel value", e -> selectTool(lastRoi), this::roiMenu);
        split(q, "annot", "arrow", "Annotate", "Arrows and text. Arrow: select, eraser", e -> selectTool(lastAnnot), this::annotMenu);
        q.add(sep());
        split(q, "rotate", "rotate", "Rotate", "Free rotation: drag round the centre of the image (Shift snaps to 15°). Arrow: 90°, 180°, flip, an exact angle", e -> selectTool(DeskView.T_ROTATE), this::rotateMenu);
        split(q, "sync", "sync", "Sync", "Scroll viewports together. Arrow: align, sync window", e -> setLink(!link), this::syncMenu);
        split(q, "scout", "crossref", "Scout", "Reference lines: where other viewports' slices cut this image", e -> setScout(!crossRefs, refEnds), this::scoutMenu);
        q.add(sep());
        qItem(q, "smart", "smart", "Smart", "Tools suited to this study", e -> showSmart());
        qItem(q, "dsa", "dsa", "DSA", "Digital subtraction angiography: each frame minus a mask frame (Shift+S)", e -> dsaUi.toggle());
        qItem(q, "compare", "compare", "Compare", "Show a prior or later study side by side", e -> compare());
        split(q, "mprv", "lay3v", "MPR", "The original beside its other two planes, in this window. Arrow: 2 views, choose planes", e -> mprInViewer(0, -1), this::mprMenu);
        split(q, "3d", "cube", "Adv. MPR", "Advanced MPR in its own window: oblique planes, slabs (MIP, MinIP), curved MPR. Arrow: 3D VRT", e -> mpr(activeSeries(), -1, -1, 0), this::threeDMenu);
        q.add(sep());
        qItem(q, "tools", "tools", "Tools", "Every tool in one place", e -> toolsPanel((Component) e.getSource()));
        qItem(q, "reset", "reset", "Reset", "Reset zoom, pan, rotation, and windows", e -> resetAll());
        split(q, "export", "share", "Export", "Save, copy, or export images", null, this::exportMenu);
        split(q, "more", "menu", "More", "Display options, details, help", null, this::moreMenu);
        bar.add(DeskUi.toolbar(q, FlowLayout.LEFT), BorderLayout.CENTER);
        return bar;
    }

    static JComponent sep() {
        JComponent s = new JComponent() {
            protected void paintComponent(Graphics g) { g.setColor(DeskUi.LINE); g.fillRect(getWidth() / 2, 12, 1, getHeight() - 24); }
        };
        s.setPreferredSize(new Dimension(9, 54));
        return s;
    }

    /** An outlined, darker box that holds the playback buttons together. */
    static JPanel playGroup() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0)) {
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                DeskUi.aa(g);
                java.awt.geom.RoundRectangle2D r = new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1, getHeight() - 1, DeskUi.R_LG, DeskUi.R_LG);
                g.setColor(DeskUi.BG);
                g.fill(r);
                g.setColor(DeskUi.LINE);
                g.draw(r);
                g.dispose();
            }
        };
        p.setOpaque(false);
        p.setBorder(new EmptyBorder(1, 2, 1, 2));
        return p;
    }

    void qItem(JPanel q, String key, String icon, String label, String tip, ActionListener a) {
        DeskUi.Btn b = DeskUi.tool(label, icon, tip, a);
        quick.put(key, b);
        q.add(b);
    }

    void split(JPanel q, String key, String icon, String label, String tip, ActionListener a, java.util.function.Function<Component, JPopupMenu> menu) {
        Split b = new Split(label, icon, a, menu);
        b.tip(tip);
        quick.put(key, b);
        q.add(b);
    }

    /**
     * A toolbar button with a menu, drawn as one visible, outlined button so it reads as clickable before it's touched.
     * With a main action it has two parts split by a thin line: the left part runs the action (and fills blue while
     * the tool is on), the right part (or a right-click) opens the menu; each part lights up on its own under the
     * mouse. Without a main action, the whole button opens the menu. The arrow points down, the way the menu opens,
     * and can show the current value under it (the loop speed, say).
     */
    static final class Split extends DeskUi.Btn {
        static final int ARROW = 16;
        static final Color EDGE = DeskUi.TOOL_EDGE, FILL = DeskUi.TOOL_FILL;
        final java.util.function.Function<Component, JPopupMenu> menu;
        final boolean hasMain;
        java.util.function.Supplier<String> value;
        int pressX, mouseX = -1;
        Split(String text, String icon, ActionListener main, java.util.function.Function<Component, JPopupMenu> menu) {
            super(text, icon, TOOL, null);
            this.menu = menu;
            this.hasMain = main != null;
            action = e -> { if (!hasMain || pressX > getWidth() - ARROW - 3) showMenu(); else main.actionPerformed(e); };
            addMouseListener(new MouseAdapter() {
                public void mousePressed(MouseEvent e) { pressX = e.getX(); if (SwingUtilities.isRightMouseButton(e)) showMenu(); }
                public void mouseExited(MouseEvent e) { mouseX = -1; repaint(); }
            });
            addMouseMotionListener(new MouseMotionAdapter() {
                public void mouseMoved(MouseEvent e) { mouseX = e.getX(); repaint(); }
            });
        }
        void showMenu() { JPopupMenu m = menu.apply(this); if (m != null) m.show(this, 0, getHeight() - 2); }
        boolean overArrow() { return mouseX >= getWidth() - ARROW - 3; }
        public Dimension getPreferredSize() {
            if (compact) return new Dimension(42 + (hasMain ? ARROW : ARROW - 4), 54);
            int tw = text == null ? 0 : getFontMetrics(getFont()).stringWidth(text);
            return new Dimension(Math.max(42, tw + 14) + (hasMain ? ARROW : ARROW - 5), 54);
        }
        protected void paintComponent(Graphics g0) {
            Graphics2D c = (Graphics2D) g0.create();
            DeskUi.aa(c);
            int w = getWidth(), h = getHeight(), ax = w - ARROW - 3;
            java.awt.geom.RoundRectangle2D box = DeskUi.toolShape(0, w, h);
            c.setColor(DeskUi.TOOL_FILL);
            c.fill(box);
            Shape old = c.getClip();
            c.clip(box);
            boolean hm = hover && hasMain && !overArrow(), ha = hover && (overArrow() || !hasMain);
            if (on) { c.setColor(down && !overArrow() ? DeskUi.ACCENT_DOWN : DeskUi.BTN_ON); c.fillRect(0, 0, hasMain ? ax : w, h); }
            else if (hm || (!hasMain && hover)) { c.setColor(down ? DeskUi.BTN : DeskUi.BTN_HOVER); c.fillRect(0, 0, hasMain ? ax : w, h); }
            if (ha && hasMain) { c.setColor(down ? DeskUi.BTN : on ? DeskUi.ACCENT_HOVER : DeskUi.BTN_HOVER); c.fillRect(ax, 0, w - ax, h); }
            c.setClip(old);
            c.setColor(on ? DeskUi.BTN_ON : hover ? DeskUi.TOOL_EDGE_HOVER : DeskUi.TOOL_EDGE);
            c.setStroke(new BasicStroke(1f));
            c.draw(box);
            if (hasMain) { c.setColor(DeskUi.TOOL_EDGE); c.fillRect(ax, 12, 1, h - 24); }
            int mw = hasMain ? ax : w - ARROW + 2;
            DeskUi.toolContent(c, this, iconName, text, 2, mw - 2, h, on || hover, compact, iconColor, isEnabled());
            // The arrow, with the current value under it (the loop speed, say), aligned with the icon and label rows.
            int cx = hasMain ? ax + (w - ax) / 2 - 1 : w - ARROW / 2 - 6;
            String v = value == null ? null : value.get();
            c.setFont(DeskUi.font(11.5f, Font.PLAIN));
            FontMetrics fm = c.getFontMetrics();
            int block = 22 + (compact ? 0 : 3 + fm.getAscent() + fm.getDescent()), top = 3 + (h - 6 - block) / 2;
            new DeskIcons("chevron", 11, ha || on || hover ? DeskUi.TEXT : DeskUi.SUB).paintIcon(this, c, cx - 5, top + 6);
            if (v != null && !compact) {
                c.setFont(DeskUi.font(10f, Font.PLAIN));
                FontMetrics f2 = c.getFontMetrics();
                c.setColor(on && !hasMain ? DeskUi.TEXT : DeskUi.VALUE);
                c.drawString(v, cx - f2.stringWidth(v) / 2f, top + 22 + 3 + fm.getAscent());
            }
            c.dispose();
        }
    }

    static JMenuItem header(String t) {
        JMenuItem i = new JMenuItem(t.toUpperCase(Locale.getDefault()));
        i.setEnabled(false);
        i.setFont(DeskUi.font(11.5f, Font.BOLD));
        return i;
    }

    JMenuItem toolItem(Tl t, Runnable after) {
        String label = t.name + (t.key.isEmpty() ? "" : "   (" + t.key + ")");
        JMenuItem it = DeskLibrary.item(label, t.icon, e -> { selectTool(t.id); if (after != null) after.run(); });
        it.setToolTipText(t.tip);
        if (tool == t.id) it.setFont(it.getFont().deriveFont(Font.BOLD));
        return it;
    }

    JPopupMenu measureMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        m.add(header("Distance"));
        for (int i = 0; i < 4; i++) m.add(toolItem(MEASURE[i], null));
        JMenuItem ctr = DeskLibrary.item("Cardiothoracic ratio (CTR)", "ratio", e -> startCtr());
        ctr.setToolTipText("Draw the widest heart diameter, then the widest inner chest diameter");
        m.add(ctr);
        m.add(header("Angle"));
        m.add(toolItem(MEASURE[4], null));
        m.add(toolItem(MEASURE[5], null));
        m.add(header("Volume"));
        m.add(toolItem(MEASURE[6], null));
        m.addSeparator();
        m.add(DeskLibrary.item("Undo   (Ctrl+Z)", "undo", e -> { if (!av().undo()) DeskUi.toast(this, "Nothing to undo on this image."); }));
        m.add(DeskLibrary.item("Clear marks on this image", "clearimg", e -> clearMarks()));
        m.add(check("Show measurements", showMeas, b -> setShowMeas(b)));
        m.addSeparator();
        m.add(DeskLibrary.item("Calibrate with the selected line…", "ruler", e -> calibrate()));
        Library.Series cs = activeSeries();
        if (cs != null && Library.manualCalibration(cs.uid) > 0) m.add(DeskLibrary.item("Remove my calibration for this series", "close", e -> { Library.setManualCalibration(cs.uid, 0); reloadAll(); DeskUi.toast(this, "Calibration removed."); }));
        return m;
    }

    JPopupMenu roiMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        for (Tl t : ROI) m.add(toolItem(t, null));
        m.addSeparator();
        DeskView v = av();
        boolean frames = v.prov != null && v.count() > 1;
        JMenuItem tic = DeskLibrary.item("Time–intensity curve of the region…", "length", e -> DeskTic.show(this, v.prov, v.index, ticRegion(v), v.prov.seriesName()));
        tic.setToolTipText("Mean inside the selected region (or the last one drawn on this image) on every frame, against time");
        tic.setEnabled(frames);
        m.add(tic);
        m.add(check("Show measurements", showMeas, b -> setShowMeas(b)));
        return m;
    }

    /** The region for a time–intensity curve: the selected one, or the last region drawn on this image. */
    static Ann ticRegion(DeskView v) {
        if (Tic.isRegion(v.selected)) return v.selected;
        Ann last = null;
        for (Ann a : v.annotations()) if (Tic.isRegion(a)) last = a;
        return last;
    }

    JPopupMenu annotMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        for (Tl t : ANNOTATE) m.add(toolItem(t, null));
        m.addSeparator();
        DeskView v = av();
        if (v.prov != null) {
            boolean key = v.prov.keyImages().contains(v.index);
            m.add(DeskLibrary.item(key ? "Unmark key image   (K)" : "Mark as key image   (K)", key ? "starfill" : "star", e -> toggleKey()));
        }
        m.add(check("Show annotations", showAnn, b -> setShowAnn(b)));
        return m;
    }

    JPopupMenu wlMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Window tool   (W)", "brightness", e -> selectTool(DeskView.T_WL)));
        List<Windows.Preset> here = presetsHere();
        if (!here.isEmpty()) {
            m.add(header("For this study"));
            int i = 1;
            for (Windows.Preset p : here) { int k = i++; m.add(DeskLibrary.item(p.label() + "   (" + k + ")", (KeyStroke) null, e -> applyPreset(p))); }
        }
        m.addSeparator();
        m.add(DeskLibrary.item("Default, from the file   (0)", (KeyStroke) null, e -> { av().defaultWindow(); markWl(av()); buildPresetRow(); }));
        addFileVoi(m);
        m.add(DeskLibrary.item("Full range", (KeyStroke) null, e -> { av().autoWindow(); markWl(av()); buildPresetRow(); }));
        JMenu fm = DeskLibrary.menu("Display filter" + (av().filter > 0 ? ": " + Filters.NAMES[av().filter] : ""));
        for (int f = 0; f < Filters.NAMES.length; f++) {
            int ff = f;
            fm.add(check(Filters.NAMES[f], av().filter == f, b -> { av().setFilter(ff); if (ff > 0) DeskUi.toast(this, Filters.NAMES[ff] + " filter on this viewport: display only; measurements use the original pixels."); }));
        }
        m.add(fm);
        JMenu all = DeskLibrary.menu("All presets");
        for (Windows.Preset p : Windows.ALL) all.add(DeskLibrary.item(p.label(), (KeyStroke) null, e -> applyPreset(p)));
        m.add(all);
        m.addSeparator();
        m.add(check("Invert   (I)", av().invert, b -> { DeskView d = av(); d.invert = b; d.render(); }));
        m.add(check("Same window in every viewport", syncWl, b -> { syncWl = b; if (b) copyWindowFrom(av()); }));
        return m;
    }

    JPopupMenu zoomMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Zoom tool   (Z)", "search", e -> selectTool(DeskView.T_ZOOM)));
        m.add(DeskLibrary.item("Magnifier   (G)", "magnify", e -> selectTool(DeskView.T_MAGNIFY)));
        m.addSeparator();
        m.add(DeskLibrary.item("Fit to window   (F)", "fit", e -> av().resetView()));
        m.add(DeskLibrary.item("Actual pixels (1:1)", "pixels", e -> av().setPixelZoom(1)));
        m.add(DeskLibrary.item("2 × actual pixels", (KeyStroke) null, e -> av().setPixelZoom(2)));
        m.add(DeskLibrary.item("4 × actual pixels", (KeyStroke) null, e -> av().setPixelZoom(4)));
        JMenu mag = DeskLibrary.menu("Magnifier power: ×" + fmt1(views[0].magnifyFactor));
        for (float f : new float[]{2f, 2.5f, 3f, 4f}) mag.add(DeskLibrary.item("×" + fmt1(f), (KeyStroke) null, e -> { for (DeskView v : views) v.magnifyFactor = f; }));
        m.add(mag);
        return m;
    }

    static String fmt1(float f) { return f == Math.rint(f) ? String.valueOf((int) f) : String.valueOf(f); }

    JPopupMenu rotateMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Free rotation (drag)", "rotate", e -> selectTool(DeskView.T_ROTATE)));
        m.addSeparator();
        m.add(DeskLibrary.item("Rotate right 90°   (Shift+R)", "rotate", e -> rotate(90)));
        m.add(DeskLibrary.item("Rotate left 90°", (KeyStroke) null, e -> rotate(-90)));
        m.add(DeskLibrary.item("Rotate 180°", (KeyStroke) null, e -> rotate(180)));
        m.add(DeskLibrary.item("Exact angle…", (KeyStroke) null, e -> {
            String t = DeskUi.input(this, "Rotate to an angle (degrees, clockwise)", null, String.valueOf(Math.round(av().rot)));
            if (t == null) return;
            try { DeskView d = av(); d.rot = ((Double.parseDouble(t.trim().replace(',', '.')) % 360) + 360) % 360; d.repaint(); } catch (Exception ex) { DeskUi.toast(this, "Enter a number of degrees."); }
        }));
        m.addSeparator();
        m.add(DeskLibrary.item("Flip horizontally   (Shift+H)", "fliph", e -> { DeskView d = av(); d.flipH = !d.flipH; d.repaint(); }));
        m.add(DeskLibrary.item("Flip vertically   (Shift+V)", "flipv", e -> { DeskView d = av(); d.flipV = !d.flipV; d.repaint(); }));
        m.addSeparator();
        m.add(DeskLibrary.item("Original orientation", "reset", e -> { DeskView d = av(); d.rot = 0; d.flipH = d.flipV = false; d.repaint(); }));
        return m;
    }

    JPopupMenu syncMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        m.add(check("Scroll viewports together", link, b -> setLink(b)));
        m.add(DeskLibrary.item("Align linked viewports here", "align", e -> alignHere()));
        m.add(check("Same window in every viewport", syncWl, b -> { syncWl = b; if (b) copyWindowFrom(av()); }));
        return m;
    }

    JPopupMenu scoutMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        ButtonGroup g = new ButtonGroup();
        String[] names = {"Off", "Current slice", "Current, first and last slices"};
        int cur = !crossRefs ? 0 : refEnds ? 2 : 1;
        for (int i = 0; i < 3; i++) {
            int k = i;
            JRadioButtonMenuItem r = new JRadioButtonMenuItem(names[i], i == cur);
            r.addActionListener(e -> setScout(k > 0, k == 2));
            g.add(r);
            m.add(r);
        }
        return m;
    }

    JPopupMenu threeDMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Advanced MPR (oblique, slabs, curved)", "cube", e -> mpr(activeSeries(), -1, -1, 0)));
        m.add(DeskLibrary.item("MIP slab, 10 mm", "mip", e -> mpr(activeSeries(), -1, Volume.MIP, 10)));
        m.add(DeskLibrary.item("MinIP slab, 10 mm", "minip", e -> mpr(activeSeries(), -1, Volume.MINIP, 10)));
        m.addSeparator();
        m.add(DeskLibrary.item("3D VRT (Beta)", "orbit", e -> vrt(activeSeries(), null)));
        return m;
    }

    JPopupMenu movieMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item(loop ? "Pause   (Space)" : "Play   (Space)", loop ? "pause" : "play", e -> setLoop(!loop)));
        m.addSeparator();
        boolean timed = av().prov != null && Dsa.timed(av().prov);
        if (timed) m.add(check("Recorded speed (from the file)", recordedSpeed, b -> { recordedSpeed = b; DeskActions.prefs().edit().putBoolean("cine_recorded", b).apply(); updateSpeedLabel(); }));
        m.add(DeskLibrary.item("Previous frame", "prevframe", e -> frameStep(-1)));
        m.add(DeskLibrary.item("Next frame", "nextframe", e -> frameStep(1)));
        m.addSeparator();
        m.add(header("Mode"));
        m.add(check("Loop: start again after the last frame", !bounce, b -> setBounce(!b)));
        m.add(check("Rock: forwards, then backwards", bounce, b -> setBounce(b)));
        m.addSeparator();
        m.add(header("Speed (frames per second)"));
        JSlider sl = new JSlider(1, 60, fps);
        sl.setOpaque(false);
        sl.setMajorTickSpacing(10);
        JSpinner sp = new JSpinner(new SpinnerNumberModel(fps, 1, 60, 1));
        ((JSpinner.DefaultEditor) sp.getEditor()).getTextField().setColumns(3);
        boolean[] busy = {false};
        Runnable apply = () -> { if (timed && recordedSpeed) { recordedSpeed = false; DeskActions.prefs().edit().putBoolean("cine_recorded", false).apply(); } };
        sl.addChangeListener(e -> { if (busy[0]) return; busy[0] = true; sp.setValue(sl.getValue()); busy[0] = false; apply.run(); setFps(sl.getValue()); });
        sp.addChangeListener(e -> { if (busy[0]) return; busy[0] = true; sl.setValue((Integer) sp.getValue()); busy[0] = false; apply.run(); setFps((Integer) sp.getValue()); });
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(2, 12, 2, 12));
        row.add(sl, BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        right.setOpaque(false);
        right.add(sp);
        right.add(new JLabel("fps"));
        row.add(right, BorderLayout.EAST);
        row.setPreferredSize(new Dimension(300, row.getPreferredSize().height));
        m.add(row);
        JPanel quick = new JPanel(new GridLayout(1, 6, 4, 0));
        quick.setOpaque(false);
        quick.setBorder(BorderFactory.createEmptyBorder(0, 12, 6, 12));
        for (int f : new int[]{5, 10, 15, 25, 30, 60}) {
            JButton q = new JButton(String.valueOf(f));
            q.putClientProperty("JButton.buttonType", "toolBarButton");
            q.setFocusable(false);
            q.addActionListener(e -> sp.setValue(f));
            quick.add(q);
        }
        m.add(quick);
        return m;
    }

    /**
     * The layout panel: images of one series tiled (Image), viewports of different series (Series), or several
     * studies of the patient side by side (Study); presets; and saving the layout as the default for this kind of study.
     */
    JPopupMenu layoutPopup(Component c) {
        JPopupMenu m = new JPopupMenu();
        JPanel p = new JPanel(new BorderLayout(0, 10));
        p.setOpaque(true);
        p.setBackground(DeskUi.CARD);
        p.setBorder(new EmptyBorder(12, 14, 12, 14));
        JLabel lab = DeskUi.label("Hover a grid, then click", 12.5f, DeskUi.SUB);
        JPanel grids = new JPanel(new GridLayout(1, 3, 14, 0));
        grids.setOpaque(false);
        String[] names = {"Image", "Series", "Study"};
        String[] tips = {"Images: tiles of one series, scrolled together", "Viewports: ", "Studies of this patient: "};
        for (int g = 0; g < 3; g++) {
            int fg = g;
            JPanel col = new JPanel(new BorderLayout(0, 6));
            col.setOpaque(false);
            JLabel h = DeskUi.label(names[g], 13.5f, DeskUi.TEXT);
            h.setFont(DeskUi.font(13.5f, Font.BOLD));
            col.add(h, BorderLayout.NORTH);
            int r0 = g == 1 && tileN == 0 ? rows : g == 0 && tileN > 0 ? rows : 1, c0 = g == 1 && tileN == 0 ? cols : g == 0 && tileN > 0 ? cols : 1;
            GridPicker gp = new GridPicker(r0, c0, (r, k) -> {
                m.setVisible(false);
                if (fg == 0) tileImages(r, k);
                else if (fg == 1) { tileN = 0; applyGrid(r, k); }
                else studyGrid(r, k);
            }, lab);
            gp.cellSize(18);
            gp.prefix = fg == 0 ? "Images: " : fg == 1 ? "Viewports: " : "Studies: ";
            col.add(gp, BorderLayout.CENTER);
            grids.add(col);
        }
        p.add(grids, BorderLayout.NORTH);
        p.add(lab, BorderLayout.CENTER);
        JPanel south = DeskUi.col();
        south.setOpaque(false);
        south.add(DeskUi.label("Presets", 12.5f, DeskUi.SUB));
        JPanel pr = DeskUi.row(4);
        for (int i = 0; i < LAYOUTS.length; i++) {
            int k = i;
            DeskUi.Btn b = new DeskUi.Btn(null, LAYOUT_ICONS[i], DeskUi.Btn.GHOST, e -> { m.setVisible(false); tileN = 0; applyLayout(k); });
            b.tip(LAYOUT_NAMES[i]);
            b.setOn(tileN == 0 && LAYOUTS[i][0] == rows && LAYOUTS[i][1] == cols);
            pr.add(b);
        }
        DeskUi.Btn mprB = new DeskUi.Btn(null, "lay3v", DeskUi.Btn.GHOST, e -> { m.setVisible(false); mprInViewer(0, -1); });
        mprB.tip("MPR: the original beside its other two planes");
        pr.add(mprB);
        south.add(pr);
        JPanel hp = DeskUi.row(8);
        hp.setBorder(new EmptyBorder(8, 0, 0, 0));
        String kind = hpKey();
        hp.add(DeskUi.btn("Save as default", "save", e -> { m.setVisible(false); saveHanging(); }).tip("Open " + hpLabel() + " studies with this layout from now on"));
        DeskUi.Btn rl = DeskUi.btn("Reload default", "reset", e -> { m.setVisible(false); applyHanging(studyType); });
        rl.tip("Apply the default layout for " + hpLabel() + " studies again");
        hp.add(rl);
        if (!DeskActions.prefs().getString("hp_user_" + kind, "").isEmpty())
            hp.add(DeskUi.btn("Forget", "trash", e -> { m.setVisible(false); DeskActions.prefs().edit().putString("hp_user_" + kind, "").apply(); DeskUi.toast(this, "Your default layout for " + hpLabel() + " studies was removed."); }));
        south.add(hp);
        p.add(south, BorderLayout.SOUTH);
        m.add(p);
        return m;
    }

    // ---------------- image tiles (one series over several viewports) ----------------
    /** Number of tiles when the viewports show consecutive images of one series; 0 when off. */
    int tileN;
    Library.Series tileSeries;

    void tileImages(int r, int c) {
        Library.Series se = activeSeries();
        if (se == null) return;
        int start = av().index;
        tileN = 0;
        for (int k = 0; k < r * c; k++) views[k].setProvider(null, 0);
        applyGrid(r, c);
        if (r * c == 1) return;
        tileSeries = se;
        tileN = r * c;
        link = false;
        for (int k = 0; k < tileN; k++) {
            load(k, se);
            // only the first tile carries the patient text and plane buttons; the rest stay clean
            if (k > 0) { views[k].cornerInfo = false; views[k].planeChips = false; }
        }
        setTileBase(start);
        setActive(0);
        updateQuick();
        DeskUi.toast(this, "Image tiles: " + r + " × " + c + " consecutive images of this series. Scrolling moves them together; choose a Series layout to go back.");
    }

    void setTileBase(int base) {
        int n = views[0].count();
        base = Math.max(0, Math.min(Math.max(0, n - tileN), base));
        syncing = true;
        for (int k = 0; k < tileN; k++) { int i = Math.min(n - 1, base + k); if (views[k].target != i) views[k].setIndex(i); }
        syncing = false;
        updateRefs();
    }

    // ---------------- study grid ----------------
    /** Shows this study and up to r × c − 1 other studies of the patient, newest first, each with its best-matching series. */
    void studyGrid(int r, int c) {
        tileN = 0;
        Library.Series cur = activeSeries();
        if (cur == null && !seriesList.isEmpty()) cur = seriesList.get(0);
        if (cur == null) return;
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        List<Library.Study> others = Compare.related(study, all);
        others.sort((a, b) -> (b.date + b.time).compareTo(a.date + a.time));
        int n = r * c;
        if (others.isEmpty() && n > 1) { DeskUi.info(this, "Study layout", "The library has no other studies of this patient. Import a prior study to compare."); return; }
        for (int k = 0; k < n; k++) views[k].setProvider(null, 0);
        applyGrid(r, c);
        load(0, cur);
        int k = 1;
        for (Library.Study o : others) {
            if (k >= n) break;
            Library.Series match = Compare.bestMatch(cur, o);
            if (match != null) load(k++, match);
        }
        setActive(0);
        link = true;
        syncFrom(views[0]);
        updateHeaders();
        updateQuick();
    }

    // ---------------- your default layouts (hanging protocols) ----------------
    String hpKey() {
        Library.Series se = activeSeries();
        return (se == null ? "" : se.modality) + "|" + (studyType == null ? "" : studyType);
    }

    String hpLabel() {
        Library.Series se = activeSeries();
        String t = studyType == null || studyType.isEmpty() ? "" : " " + shortName(studyType);
        return (se == null ? "" : se.modality) + t;
    }

    /** Remembers the current arrangement (viewport grid, image tiles, or MPR) for this modality and study type. */
    void saveHanging() {
        String v;
        boolean mprShown = false;
        for (int k = 0; k < visibleCount(); k++) if (views[k].prov instanceof PlaneProvider) mprShown = true;
        if (tileN > 0) v = "tiles:" + rows + "x" + cols;
        else if (mprShown) v = "mpr:" + visibleCount();
        else v = "grid:" + rows + "x" + cols;
        DeskActions.prefs().edit().putString("hp_user_" + hpKey(), v).apply();
        DeskUi.toast(this, "Saved: " + hpLabel() + " studies open like this from now on (Layout › Reload default, or Forget).");
    }

    /** Applies your saved layout for this kind of study; returns false when there is none. */
    boolean applyUserHanging() {
        String v = DeskActions.prefs().getString("hp_user_" + hpKey(), "");
        if (v.isEmpty()) return false;
        try {
            if (v.startsWith("tiles:")) { String[] rc = v.substring(6).split("x"); tileImages(Integer.parseInt(rc[0]), Integer.parseInt(rc[1])); }
            else if (v.startsWith("mpr:")) mprInViewer(Integer.parseInt(v.substring(4)) >= 3 ? 0 : 2, -1);
            else { String[] rc = v.substring(5).split("x"); tileN = 0; applyGrid(Integer.parseInt(rc[0]), Integer.parseInt(rc[1])); }
            return true;
        } catch (Exception e) { return false; }
    }

    static final String[] LAYOUT_ICONS = {"lay1", "lay2v", "lay2h", "lay3v", "lay3h", "lay4"};
    static final String[] LAYOUT_NAMES = {"Single", "Two stacked", "Two side by side", "Three stacked", "Three in a row", "Grid of four"};

    interface GridPick { void pick(int rows, int cols); }

    /** Hover to choose rows × columns, click to apply. */
    static final class GridPicker extends JComponent {
        static final int N = 4, GAP = 4;
        int CELL = 26;
        int hr, hc;
        String prefix = "Viewports: ";
        void cellSize(int c) { CELL = c; revalidate(); }
        GridPicker(int r, int c, GridPick pick, JLabel lab) {
            hr = r; hc = c;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            MouseAdapter ma = new MouseAdapter() {
                int[] cell(MouseEvent e) { return new int[]{Math.max(1, Math.min(N, e.getY() / (CELL + GAP) + 1)), Math.max(1, Math.min(N, e.getX() / (CELL + GAP) + 1))}; }
                public void mouseMoved(MouseEvent e) { int[] k = cell(e); hr = k[0]; hc = k[1]; lab.setText(prefix + hr + " × " + hc); repaint(); }
                public void mouseReleased(MouseEvent e) { int[] k = cell(e); pick.pick(k[0], k[1]); }
            };
            addMouseListener(ma);
            addMouseMotionListener(ma);
        }
        public Dimension getPreferredSize() { return new Dimension(N * (CELL + GAP), N * (CELL + GAP)); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            for (int r = 0; r < N; r++) for (int c = 0; c < N; c++) {
                boolean on = r < hr && c < hc;
                g.setColor(on ? DeskUi.BTN_ON : DeskUi.BTN);
                g.fill(new RoundRectangle2D.Float(c * (CELL + GAP), r * (CELL + GAP), CELL, CELL, 6, 6));
            }
            g.dispose();
        }
    }

    /** Every tool in one panel, grouped, for finding things without remembering which menu they're in. */
    void toolsPanel(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        JPanel p = DeskUi.col();
        p.setOpaque(true);
        p.setBackground(DeskUi.CARD);
        p.setBorder(new EmptyBorder(6, 10, 10, 10));
        Object[][] groups = {
                {"Measure", new Object[][]{
                        {"Length", "length", (Runnable) () -> selectTool(DeskView.T_LENGTH)}, {"Curve", "curve", (Runnable) () -> selectTool(DeskView.T_PATH)},
                        {"Angle", "angle", (Runnable) () -> selectTool(DeskView.T_ANGLE)}, {"Cobb", "cobb", (Runnable) () -> selectTool(DeskView.T_COBB)},
                        {"Ratio", "ratio", (Runnable) () -> selectTool(DeskView.T_RATIO)}, {"CTR", "ratio", (Runnable) this::startCtr},
                        {"Pt to line", "ptline", (Runnable) () -> selectTool(DeskView.T_PTLINE)}, {"ABC/2", "abc", (Runnable) () -> selectTool(DeskView.T_ABC)}}},
                {"Regions and labels", new Object[][]{
                        {"Ellipse", "ellipse", (Runnable) () -> selectTool(DeskView.T_ELLIPSE)}, {"Circle", "circle", (Runnable) () -> selectTool(DeskView.T_CIRCLE)},
                        {"Rectangle", "rect", (Runnable) () -> selectTool(DeskView.T_RECT)}, {"Freehand", "freehand", (Runnable) () -> selectTool(DeskView.T_FREEHAND)},
                        {"Pixel value", "probe", (Runnable) () -> selectTool(DeskView.T_PROBE)}, {"Arrow", "arrow", (Runnable) () -> selectTool(DeskView.T_ARROW)},
                        {"Text", "text", (Runnable) () -> selectTool(DeskView.T_TEXT)}, {"Eraser", "eraser", (Runnable) () -> selectTool(DeskView.T_ERASE)}}},
                {"Image", new Object[][]{
                        {"Invert", "contrast", (Runnable) () -> { DeskView d = av(); d.invert = !d.invert; d.render(); }},
                        {"Rotate", "rotate", (Runnable) () -> rotate(90)},
                        {"Flip H", "fliph", (Runnable) () -> { DeskView d = av(); d.flipH = !d.flipH; d.repaint(); }},
                        {"Flip V", "flipv", (Runnable) () -> { DeskView d = av(); d.flipV = !d.flipV; d.repaint(); }},
                        {"Magnify", "magnify", (Runnable) () -> selectTool(DeskView.T_MAGNIFY)},
                        {"1:1 pixels", "pixels", (Runnable) () -> av().setPixelZoom(1)},
                        {"Fit", "fit", (Runnable) () -> av().resetView()},
                        {"Grid", "grid", (Runnable) () -> setGrid(!views[0].grid)}}},
                {"Series and study", new Object[][]{
                        {"Key image", "star", (Runnable) this::toggleKey}, {"Undo", "undo", (Runnable) () -> { if (!av().undo()) DeskUi.toast(this, "Nothing to undo on this image."); }},
                        {"Clear marks", "clearimg", (Runnable) this::clearMarks}, {"Tags", "tags", (Runnable) this::tags},
                        {"Triangulate", "tri", (Runnable) () -> selectTool(DeskView.T_TRI)}, {"Align", "align", (Runnable) this::alignHere},
                        {"Quality", "quality", (Runnable) () -> DeskActions.showQuality(this, activeSeries())},
                        {"Details", "info", (Runnable) () -> DeskActions.studyInfo(this, study, teacher)}}},
        };
        for (Object[] g : groups) {
            JLabel h = DeskUi.label(((String) g[0]).toUpperCase(Locale.getDefault()), 11.5f, DeskUi.SUB);
            h.setFont(DeskUi.font(11.5f, Font.BOLD));
            h.setBorder(new EmptyBorder(8, 4, 4, 0));
            h.setAlignmentX(0);
            p.add(h);
            JPanel row = new JPanel(new GridLayout(0, 4, 4, 4));
            row.setOpaque(false);
            row.setAlignmentX(0);
            for (Object o : (Object[]) g[1]) {
                Object[] t = (Object[]) o;
                DeskUi.Btn b = new DeskUi.Btn((String) t[0], (String) t[1], DeskUi.Btn.TOOL, e -> { m.setVisible(false); ((Runnable) t[2]).run(); }) {
                    public Dimension getPreferredSize() { return new Dimension(80, 58); }
                };
                row.add(b);
            }
            p.add(row);
        }
        m.add(p);
        m.show(anchor, Math.min(0, anchor.getWidth() - p.getPreferredSize().width), anchor.getHeight());
    }

    // ---------------- series panel ----------------
    static int panelWidth() {
        int s = DeskActions.prefs().getInt("series_size", 1);
        return s == 0 ? 160 : s == 2 ? 250 : 200;
    }

    JComponent seriesPanel() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(DeskUi.BAR);
        p.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, DeskUi.LINE));
        patientCard = new PatientCard();
        p.add(patientCard, BorderLayout.NORTH);
        strip.setBorder(new EmptyBorder(4, 8, 8, 8));
        JScrollPane sp = DeskUi.scroll(strip);
        sp.getViewport().setBackground(DeskUi.BAR);
        sp.setBackground(DeskUi.BAR);
        sp.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        p.add(sp, BorderLayout.CENTER);
        p.setPreferredSize(new Dimension(panelWidth(), 10));
        seriesPane = new DeskUi.Drawer(p);
        return seriesPane;
    }

    void setPanel(boolean on) {
        panelShown = on;
        if (seriesPane != null) seriesPane.set(on);
        if (titleBox != null) titleBox.setVisible(!on);
        DeskActions.prefs().edit().putBoolean("series_panel", on).apply();
        if (quick.get("panel") != null) quick.get("panel").setOn(on);
        getContentPane().revalidate();
        getContentPane().repaint();
    }

    /** The patient and study at the top of the series panel; click for study details. */
    final class PatientCard extends JComponent {
        PatientCard() {
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText("Study details");
            addMouseListener(new MouseAdapter() { public void mouseClicked(MouseEvent e) { DeskActions.studyInfo(DeskViewer.this, study, teacher); } });
        }
        public Dimension getPreferredSize() { return new Dimension(panelWidth(), 96); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            int w = getWidth(), x = 12;
            g.setColor(DeskUi.CARD);
            g.fill(new RoundRectangle2D.Float(8, 8, w - 16, getHeight() - 12, 12, 12));
            g.setColor(DeskUi.ACCENT);
            g.fill(new RoundRectangle2D.Float(8, 8, 4, getHeight() - 12, 4, 4));
            x = 20;
            int maxW = w - x - 12;
            g.setFont(DeskUi.font(14f, Font.BOLD));
            g.setColor(DeskUi.TEXT);
            int y = 30;
            g.drawString(DeskLibrary.clip(teacher ? "Teaching case" : study.patientName.isEmpty() ? "(no name)" : study.displayName(false), g.getFontMetrics(), maxW), x, y);
            g.setFont(DeskUi.font(12f, Font.PLAIN));
            g.setColor(DeskUi.SUB);
            FontMetrics fm = g.getFontMetrics();
            String l2 = teacher ? study.ageSex() : (study.patientId.isEmpty() ? "" : "ID " + study.patientId + "   ") + study.ageSex();
            String l3 = study.desc.isEmpty() ? study.modalities() : study.desc;
            String l4 = Library.fmtDateLong(study.date) + "   ·   " + seriesList.size() + " series";
            y += 19; g.drawString(DeskLibrary.clip(l2.trim(), fm, maxW), x, y);
            y += 17; g.setColor(DeskUi.TEXT); g.drawString(DeskLibrary.clip(l3, fm, maxW), x, y);
            y += 17; g.setColor(DeskUi.SUB); g.drawString(DeskLibrary.clip(l4, fm, maxW), x, y);
            g.dispose();
        }
    }

    void buildPort(int k) {
        DeskView v = new DeskView();
        v.listener = this;
        v.showBorder = true;
        v.overlay = !clean;
        v.scaleBar = DeskActions.prefs().getBoolean("scale_bar", true);
        v.showOverlays = DeskActions.prefs().getBoolean("dicom_overlays", true);
        v.emptyText = "Drag a series here from the panel on the left, or choose one from the menu above this viewport.";
        JPanel port = new JPanel(new BorderLayout());
        port.setBackground(Color.BLACK);
        JPanel head = new JPanel(new BorderLayout());
        head.setBackground(DeskUi.HEAD);
        DeskUi.Btn h = new DeskUi.Btn("Choose series", "chevron", DeskUi.Btn.GHOST, e -> { setActive(k); seriesMenu((Component) e.getSource()); }) {
            public Dimension getPreferredSize() { Dimension d = super.getPreferredSize(); return new Dimension(Math.min(d.width, 520), 28); }
        };
        h.setFont(DeskUi.font(13f, Font.BOLD));
        h.tip("Choose the series shown here. Drag this bar onto another viewport to swap them.");
        headers[k] = h;
        JPanel hl = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        hl.setOpaque(false);
        hl.add(h);
        head.add(hl, BorderLayout.WEST);
        DeskUi.Btn max = new DeskUi.Btn(null, "maximize", DeskUi.Btn.GHOST, e -> toggleMaximize(k)) { public Dimension getPreferredSize() { return new Dimension(30, 28); } };
        max.tip("Show only this viewport, or all of them again (double-click the header)");
        head.add(max, BorderLayout.EAST);
        head.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
        MouseAdapter drag = new MouseAdapter() {
            Point p0;
            boolean dragging;
            public void mousePressed(MouseEvent e) { p0 = e.getPoint(); dragging = false; }
            public void mouseClicked(MouseEvent e) { if (e.getSource() == head) { setActive(k); if (e.getClickCount() == 2) toggleMaximize(k); } }
            public void mouseDragged(MouseEvent e) {
                if (views[k].prov == null || p0 == null) return;
                if (!dragging && e.getPoint().distance(p0) < 6) return;
                dragging = true;
                glass.move((Component) e.getSource(), e.getPoint(), seriesOf(views[k]), k);
            }
            public void mouseReleased(MouseEvent e) { if (dragging) { dragging = false; glass.drop((Component) e.getSource(), e.getPoint()); } }
        };
        head.addMouseListener(drag);
        head.addMouseMotionListener(drag);
        h.addMouseMotionListener(drag);
        h.addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) { drag.mousePressed(e); }
            public void mouseReleased(MouseEvent e) { drag.mouseReleased(e); }
        });
        port.add(head, BorderLayout.NORTH);
        port.add(v, BorderLayout.CENTER);
        views[k] = v;
        ports[k] = port;
    }

    void buildStrip() {
        strip.removeAll();
        for (Library.Series se : seriesList) {
            Thumb t = new Thumb(se);
            t.setAlignmentX(0f);
            strip.add(t);
            strip.add(Box.createVerticalStrut(8));
        }
        strip.revalidate();
        strip.repaint();
    }

    /** Viewports (1-based numbers) that show a series. */
    List<Integer> shownIn(Library.Series se) {
        List<Integer> l = new ArrayList<>();
        int n = maximized >= 0 ? 0 : visibleCount();
        for (int k = 0; k < n; k++) if (seriesOf(views[k]) == se) l.add(k + 1);
        if (maximized >= 0 && seriesOf(views[maximized]) == se) l.add(maximized + 1);
        return l;
    }

    /**
     * A series card: number and description on top, the thumbnail, then modality, image count, and which viewports
     * show it. Click shows it in the selected viewport; drag it onto any viewport; right-click for more.
     */
    final class Thumb extends JComponent {
        static final int HEAD = 26, FOOT = 26;
        final Library.Series se;
        boolean hover;
        Point p0;
        boolean dragging;
        Thumb(Library.Series se) {
            this.se = se;
            setToolTipText("<html><b>" + DeskUi.esc(se.number + "  " + se.label()) + "</b><br>" + se.modality + ", " + se.slices().size()
                    + " images<br>Click: show in the selected viewport. Drag onto any viewport. Right-click: more.</html>");
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            MouseAdapter ma = new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                public void mouseExited(MouseEvent e) { hover = false; repaint(); }
                public void mousePressed(MouseEvent e) { p0 = e.getPoint(); dragging = false; if (e.isPopupTrigger()) seriesOptions(se, e); }
                public void mouseDragged(MouseEvent e) {
                    if (!SwingUtilities.isLeftMouseButton(e) || p0 == null) return;
                    if (!dragging && e.getPoint().distance(p0) < 6) return;
                    dragging = true;
                    glass.move(Thumb.this, e.getPoint(), se, -1);
                }
                public void mouseReleased(MouseEvent e) {
                    if (dragging) { dragging = false; glass.drop(Thumb.this, e.getPoint()); return; }
                    if (e.isPopupTrigger()) seriesOptions(se, e);
                    else if (SwingUtilities.isLeftMouseButton(e)) load(active, se);
                }
            };
            addMouseListener(ma);
            addMouseMotionListener(ma);
        }
        int thumbH() { return Math.round((panelWidth() - 34) * 0.78f); }
        public Dimension getPreferredSize() { return new Dimension(panelWidth() - 24, HEAD + thumbH() + FOOT + 8); }
        public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            int w = getWidth(), h = getHeight();
            boolean sel = activeSeries() == se;
            List<Integer> in = shownIn(se);
            RoundRectangle2D card = new RoundRectangle2D.Float(1, 1, w - 2, h - 2, 12, 12);
            g.setColor(DeskUi.CARD);
            g.fill(card);
            // header
            Shape old = g.getClip();
            g.clip(card);
            g.setColor(sel ? DeskUi.BTN_ON : DeskUi.BTN_HOVER);
            g.fillRect(0, 0, w, HEAD);
            g.setClip(old);
            g.setFont(DeskUi.font(12.5f, Font.BOLD));
            FontMetrics fm = g.getFontMetrics();
            g.setColor(DeskUi.TEXT);
            g.drawString(DeskLibrary.clip(se.number + "   " + (se.desc.isEmpty() ? se.modality : se.desc), fm, w - 18), 9, (HEAD - fm.getHeight()) / 2 + fm.getAscent() + 1);
            // thumbnail
            int tx = 6, ty = HEAD + 4, tw = w - 12, th = h - HEAD - FOOT - 6;
            g.setColor(Color.BLACK);
            g.fillRect(tx, ty, tw, th);
            Object img = Library.thumbnail(se, () -> SwingUtilities.invokeLater(this::repaint));
            if (img instanceof BufferedImage) {
                BufferedImage b = (BufferedImage) img;
                double sc = Math.min((tw - 4) / (double) b.getWidth(), (th - 4) / (double) b.getHeight());
                int dw = (int) (b.getWidth() * sc), dh = (int) (b.getHeight() * sc);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(b, tx + (tw - dw) / 2, ty + (th - dh) / 2, dw, dh, null);
            }
            // footer: modality, viewport badges, image count
            int fy = h - FOOT + 2;
            g.setFont(DeskUi.font(11f, Font.BOLD));
            fm = g.getFontMetrics();
            String mod = se.modality.isEmpty() ? "?" : se.modality;
            int mw = fm.stringWidth(mod) + 12;
            g.setColor(DeskUi.LINE);
            g.fill(new RoundRectangle2D.Float(8, fy + 3, mw, 17, 8, 8));
            g.setColor(DeskUi.TEXT);
            g.drawString(mod, 14, fy + 3 + (17 - fm.getHeight()) / 2 + fm.getAscent());
            int bx = 8 + mw + 6;
            for (int k : in) {
                if (bx + 18 > w - 60) break;
                g.setColor(views[k - 1] == av() ? DeskUi.ACCENT : DeskUi.SELECT_LINE);
                g.fill(new java.awt.geom.Ellipse2D.Float(bx, fy + 3, 17, 17));
                g.setColor(Color.WHITE);
                String n = String.valueOf(k);
                g.drawString(n, bx + (17 - fm.stringWidth(n)) / 2f, fy + 3 + (17 - fm.getHeight()) / 2 + fm.getAscent());
                bx += 20;
            }
            g.setFont(DeskUi.font(11.5f, Font.PLAIN));
            fm = g.getFontMetrics();
            String cnt = se.slices().size() + (se.slices().size() == 1 ? " image" : " images");
            g.setColor(DeskUi.SUB);
            g.drawString(cnt, w - 9 - fm.stringWidth(cnt), fy + 3 + (17 - fm.getHeight()) / 2 + fm.getAscent());
            // border
            g.setStroke(new BasicStroke(sel ? 2.2f : in.isEmpty() ? 1f : 1.5f));
            g.setColor(sel ? DeskUi.ACCENT : hover ? DeskUi.SUB : !in.isEmpty() ? DeskUi.SELECT_LINE : DeskUi.LINE);
            g.draw(card);
            g.dispose();
        }
    }

    /**
     * Drag and drop between the series panel and the viewports: a series card onto a viewport shows it there; one
     * viewport's header onto another swaps their series.
     */
    final class DragGlass extends JComponent {
        Library.Series se;
        int from = -1, target = -1;
        Point at;

        DragGlass() { setOpaque(false); }

        void move(Component src, Point p, Library.Series s, int fromPort) {
            if (s == null) return;
            se = s;
            from = fromPort;
            at = SwingUtilities.convertPoint(src, p, this);
            target = portAt(at);
            if (!isVisible()) setVisible(true);
            repaint();
        }

        void drop(Component src, Point p) {
            Point q = SwingUtilities.convertPoint(src, p, this);
            int t = portAt(q);
            Library.Series s = se;
            int f = from;
            se = null; target = -1; at = null;
            setVisible(false);
            if (t < 0 || s == null) return;
            if (f >= 0) { if (t != f) swapPorts(f, t); }
            else { setActive(t); load(t, s); }
        }

        int portAt(Point p) {
            if (p == null) return -1;
            if (maximized >= 0) return contains(maximized, p) ? maximized : -1;
            for (int k = 0; k < visibleCount(); k++) if (contains(k, p)) return k;
            return -1;
        }

        boolean contains(int k, Point p) {
            JPanel pt = ports[k];
            if (!pt.isShowing()) return false;
            Rectangle r = SwingUtilities.convertRectangle(pt.getParent(), pt.getBounds(), this);
            return r.contains(p);
        }

        protected void paintComponent(Graphics g0) {
            if (se == null || at == null) return;
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            if (target >= 0) {
                Rectangle r = SwingUtilities.convertRectangle(ports[target].getParent(), ports[target].getBounds(), this);
                g.setColor(new Color(0x21, 0x96, 0xF3, 50));
                g.fill(new RoundRectangle2D.Float(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 12, 12));
                g.setColor(DeskUi.ACCENT);
                g.setStroke(new BasicStroke(3f));
                g.draw(new RoundRectangle2D.Float(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 12, 12));
                String t = from >= 0 ? (target == from ? "" : "Swap with viewport " + (target + 1)) : "Show in viewport " + (target + 1);
                if (!t.isEmpty()) {
                    g.setFont(DeskUi.font(15f, Font.BOLD));
                    FontMetrics fm = g.getFontMetrics();
                    int tw = fm.stringWidth(t) + 28;
                    float cx = r.x + r.width / 2f, cy = r.y + r.height / 2f;
                    g.setColor(new Color(0, 0, 0, 190));
                    g.fill(new RoundRectangle2D.Float(cx - tw / 2f, cy - 20, tw, 40, 20, 20));
                    g.setColor(Color.WHITE);
                    g.drawString(t, cx - fm.stringWidth(t) / 2f, cy - fm.getHeight() / 2f + fm.getAscent());
                }
            }
            // the card being dragged
            String name = se.number + "  " + (se.desc.isEmpty() ? se.modality : se.desc);
            g.setFont(DeskUi.font(13f, Font.BOLD));
            FontMetrics fm = g.getFontMetrics();
            int bw = Math.min(260, fm.stringWidth(name) + 60), bh = 44, x = at.x + 14, y = at.y + 10;
            g.setColor(new Color(0x30, 0x30, 0x33, 235));
            g.fill(new RoundRectangle2D.Float(x, y, bw, bh, 12, 12));
            g.setColor(DeskUi.ACCENT);
            g.setStroke(new BasicStroke(1.5f));
            g.draw(new RoundRectangle2D.Float(x, y, bw, bh, 12, 12));
            Object th = Library.thumbnail(se, null);
            if (th instanceof BufferedImage) g.drawImage((BufferedImage) th, x + 6, y + 6, 32, 32, null);
            g.setColor(DeskUi.TEXT);
            g.drawString(DeskLibrary.clip(name, fm, bw - 54), x + 46, y + (bh - fm.getHeight()) / 2 + fm.getAscent());
            g.dispose();
        }
    }

    /** Exchanges the series of two viewports. */
    void swapPorts(int a, int b) {
        Library.Series sa = seriesOf(views[a]), sb = seriesOf(views[b]);
        if (sa == null) return;
        load(b, sa);
        if (sb != null) load(a, sb); else { views[a].setProvider(null, 0); updateHeaders(); }
        setActive(b);
        strip.repaint();
    }

    void keys(JComponent root) {
        int mod = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), () -> av().setIndex(av().target - 1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), () -> av().setIndex(av().target + 1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, 0), () -> av().setIndex(av().target - 10));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, 0), () -> av().setIndex(av().target + 10));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_HOME, 0), () -> av().setIndex(0));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_END, 0), () -> av().setIndex(av().count() - 1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), () -> nextSeries(-1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), () -> nextSeries(1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), () -> setLoop(!loop));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, 0), () -> frameStep(-1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_PERIOD, 0), () -> frameStep(1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_C, InputEvent.SHIFT_DOWN_MASK), () -> setClean(!clean));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), () -> {
            if (hintBar.isVisible()) { endShortcut(); return; }
            if (!av().cancel() && DeskView.isAnnTool(tool)) selectTool(DeskView.T_SCROLL);
        });
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), () -> av().deleteSelected());
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), () -> av().deleteSelected());
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_Z, mod), () -> { if (!av().undo()) DeskUi.toast(this, "Nothing to undo on this image."); });
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_D, mod), () -> av().duplicateSelected());
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_C, mod), this::copyImage);
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_S, mod), () -> saveImage(false));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_W, mod), this::dispose);
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0), () -> DeskGuide.open(this));
        Object[][] tools = {{'S', DeskView.T_SCROLL}, {'W', DeskView.T_WL}, {'P', DeskView.T_PAN}, {'Z', DeskView.T_ZOOM}, {'M', DeskView.T_SELECT},
                {'L', DeskView.T_LENGTH}, {'A', DeskView.T_ANGLE}, {'C', DeskView.T_COBB}, {'D', DeskView.T_PTLINE}, {'B', DeskView.T_ABC},
                {'E', DeskView.T_ELLIPSE}, {'R', DeskView.T_RECT}, {'V', DeskView.T_PROBE}, {'N', DeskView.T_ARROW}, {'X', DeskView.T_ERASE},
                {'T', DeskView.T_TRI}, {'O', DeskView.T_CIRCLE}, {'H', DeskView.T_FREEHAND}, {'U', DeskView.T_PATH}, {'G', DeskView.T_MAGNIFY}};
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_N, InputEvent.SHIFT_DOWN_MASK), () -> selectTool(DeskView.T_TEXT));
        for (Object[] t : tools) { int id = (Integer) t[1]; bind(root, key((Character) t[0]), () -> selectTool(id)); }
        bind(root, key('I'), () -> { DeskView d = av(); d.invert = !d.invert; d.render(); });
        bind(root, key('F'), () -> av().resetView());
        bind(root, key('K'), this::toggleKey);
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.SHIFT_DOWN_MASK), () -> dsaUi.toggle());
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_M, InputEvent.SHIFT_DOWN_MASK), () -> dsaUi.useAsMask());
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_A, InputEvent.SHIFT_DOWN_MASK), () -> dsaUi.addToMask());
        int[][] arrows = {{KeyEvent.VK_LEFT, -1, 0}, {KeyEvent.VK_RIGHT, 1, 0}, {KeyEvent.VK_UP, 0, -1}, {KeyEvent.VK_DOWN, 0, 1}};
        for (int[] ar : arrows) {
            bind(root, KeyStroke.getKeyStroke(ar[0], InputEvent.ALT_DOWN_MASK), () -> dsaUi.nudge(ar[1] * 0.25, ar[2] * 0.25));
            bind(root, KeyStroke.getKeyStroke(ar[0], InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), () -> dsaUi.nudge(ar[1], ar[2]));
        }
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.SHIFT_DOWN_MASK), () -> rotate(90));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_H, InputEvent.SHIFT_DOWN_MASK), () -> { DeskView d = av(); d.flipH = !d.flipH; d.repaint(); });
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.SHIFT_DOWN_MASK), () -> { DeskView d = av(); d.flipV = !d.flipV; d.repaint(); });
        bind(root, key('0'), () -> { av().defaultWindow(); markWl(av()); buildPresetRow(); });
        for (int i = 1; i <= 9; i++) {
            int k = i;
            bind(root, key((char) ('0' + i)), () -> {
                List<Windows.Preset> l = presetsHere();
                if (k - 1 < l.size()) applyPreset(l.get(k - 1));
            });
        }
        for (int i = 0; i < 9; i++) { int k = i; bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, mod), () -> { if (k < visibleCount()) setActive(k); }); }
    }

    static KeyStroke key(char c) { return KeyStroke.getKeyStroke(KeyEvent.getExtendedKeyCodeForChar(c), 0); }

    void bind(JComponent c, KeyStroke ks, Runnable r) {
        String id = "k" + ks;
        c.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(ks, id);
        c.getActionMap().put(id, new AbstractAction() { public void actionPerformed(ActionEvent e) { r.run(); } });
    }

    // ---------------- state ----------------
    DeskView av() { return views[active]; }
    int visibleCount() { return rows * cols; }

    static Library.Series seriesOf(DeskView v) { return Dsa.seriesOf(v.prov); }
    Library.Series activeSeries() { return seriesOf(views[active]); }

    void load(int k, Library.Series se) {
        if (se.slices().isEmpty()) return;
        views[k].setProvider(new SliceProvider.SeriesProvider(se), 0);
        views[k].setTool(tool);
        wlTouched[k] = false;
        dsaUi.loaded(views[k]);
        double[] w = rememberWl() && !DeskDsa.on(views[k]) ? Store.loadWindow(null, se.uid) : null;
        if (w != null) views[k].setWindow(w[0], w[1]);
        autoAlign(k);
        views[k].showAnnotations = showAnn;
        views[k].showMeasures = showMeas;
        views[k].hidePhi = teacher;
        views[k].triMark = null;
        views[k].spine = spineShown ? Spine.cached(se.uid) : null;
        setChips(views[k], se, -1);
        views[k].cornerInfo = views[0] == views[k] || views[0].cornerInfo || tileN > 0;
        updateHeaders();
        strip.repaint();
        if (link) syncFrom(views[active]);
        updateRefs();
        if (k == active) { buildPresetRow(); dsaUi.rebuild(); updateQuick(); }
    }

    // ---------------- MPR in the viewer ----------------
    Volume mprVol;
    Library.Series mprVolSeries;

    static boolean reformattable(Library.Series se) { return Volume.reformattable(se); }

    void setChips(DeskView v, Library.Series se, int plane) {
        v.planeChips = reformattable(se) && DeskActions.prefs().getBoolean("plane_chips", true);
        v.planeAcquired = se == null ? -1 : PlaneProvider.acquired(se);
        v.planeNow = plane >= 0 ? plane : v.planeAcquired;
    }

    /** Builds (or reuses) the volume of a series off the UI thread, then runs then.accept on the UI thread. */
    void withVolume(Library.Series se, java.util.function.Consumer<Volume> then) {
        if (mprVol != null && mprVolSeries == se) { then.accept(mprVol); return; }
        DeskUi.Busy pd = new DeskUi.Busy(this, "Preparing MPR…");
        pd.setVisible(true);
        mprVol = null; mprVolSeries = null;   // let the previous volume go before building the next
        DeskActions.bg(() -> {
            Volume v = null;
            String err = null;
            try { v = Volume.shared(se, (d, t, m) -> pd.setMessage("Preparing MPR: reading " + d + " of " + t + " " + (d * 100 / Math.max(1, t)) + "%")); }
            catch (OutOfMemoryError oom) { err = "Not enough memory for this series."; }
            catch (Exception e) { err = e.getMessage(); }
            Volume fv = v;
            String fe = err;
            DeskActions.ui(() -> {
                pd.close();
                if (fe != null || fv == null) { DeskUi.info(this, "MPR", fe == null ? "This series can't be reformatted." : fe); return; }
                mprVol = fv; mprVolSeries = se;
                if (fv.downsample > 1) DeskUi.toast(this, "Large series: MPR at 1/" + fv.downsample + " in-plane resolution to fit in memory.");
                if (fv.spacingNote != null) DeskUi.toast(this, fv.spacingNote + (fv.bigGap ? " Where slices are missing the picture is filled in from their neighbours: don't measure there." : ""));
                then.accept(fv);
            });
        });
    }

    /** Shows a series in viewport k in the given plane: the original stack, or a reformat; at is a patient point to centre on. */
    void showPlane(int k, Library.Series se, int plane, double[] at) {
        if (se == null) return;
        if (plane == PlaneProvider.acquired(se)) {
            load(k, se);
            if (at != null) views[k].setIndex(nearestSlice(se, at));
            return;
        }
        withVolume(se, vol -> {
            PlaneProvider pp = new PlaneProvider(se, vol, plane);
            DeskView v = views[k];
            v.setProvider(pp, at != null ? pp.indexFor(at) : pp.count() / 2);
            v.setTool(tool);
            v.showAnnotations = showAnn; v.showMeasures = showMeas; v.hidePhi = teacher; v.triMark = null;
            v.spine = spineShown ? Spine.cached(se.uid) : null;
            setChips(v, se, plane);
            updateHeaders();
            updateRefs();
            if (k == active) { buildPresetRow(); updateQuick(); }
        });
    }

    int nearestSlice(Library.Series se, double[] p) {
        List<Library.SliceRef> sl = se.slices();
        int best = 0; double bd = Double.MAX_VALUE;
        for (int i = 0; i < sl.size(); i++) {
            double[] q = sl.get(i).geo().pos, o = sl.get(i).geo().orient;
            if (q == null || o == null) continue;
            double nx = o[1] * o[5] - o[2] * o[4], ny = o[2] * o[3] - o[0] * o[5], nz = o[0] * o[4] - o[1] * o[3];
            double d = Math.abs((p[0] - q[0]) * nx + (p[1] - q[1]) * ny + (p[2] - q[2]) * nz);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** The patient point at the centre of what viewport v shows now (to keep the same place when switching planes). */
    double[] centreOf(DeskView v) {
        if (v.prov == null || v.img == null) return null;
        double[] pos = v.prov.position(v.index), o = v.prov.orientation(v.index);
        if (pos == null || o == null) return null;
        double cx = v.img.w / 2.0 * v.img.colSp, cy = v.img.h / 2.0 * v.img.rowSp;
        return new double[]{pos[0] + o[0] * cx + o[3] * cy, pos[1] + o[1] * cx + o[4] * cy, pos[2] + o[2] * cx + o[5] * cy};
    }

    @Override public void onPlaneChip(DeskView v, int plane) {
        int k = java.util.Arrays.asList(views).indexOf(v);
        Library.Series se = seriesOf(v);
        if (k < 0 || se == null || plane == v.planeNow) return;
        showPlane(k, se, plane, centreOf(v));
    }

    /**
     * MPR in the viewer. mode 0: the original beside its other two planes; 1: the original beside one plane (pick);
     * 2: the two other planes only; 3: the active viewport switches to one plane (pick).
     */
    void mprInViewer(int mode, int pick) {
        DeskView av = av();
        Library.Series se = seriesOf(av);
        if (!reformattable(se)) { DeskUi.info(this, "MPR", "MPR needs a CT, MR, or nuclear medicine stack of at least 20 slices."); return; }
        int acq = PlaneProvider.acquired(se);
        int[] others = new int[2];
        for (int p = 0, j = 0; p < 3; p++) if (p != acq) others[j++] = p;
        double[] at = centreOf(av);
        withVolume(se, vol -> {
            if (mode == 3) { showPlane(active, se, pick, at); return; }
            int n = mode == 0 ? 3 : 2;
            for (int k = 0; k < n; k++) views[k].setProvider(null, 0);
            applyGrid(1, n);
            if (mode == 0) { showPlane(0, se, acq, at); showPlane(1, se, others[0], at); showPlane(2, se, others[1], at); }
            else if (mode == 1) { showPlane(0, se, acq, at); showPlane(1, se, pick, at); }
            else { showPlane(0, se, others[0], at); showPlane(1, se, others[1], at); }
            setActive(0);
            if (DeskActions.prefs().getBoolean("mpr_tip", true)) {
                DeskActions.prefs().edit().putBoolean("mpr_tip", false).apply();
                DeskUi.toast(this, "MPR: the A, C, S buttons on each viewport switch its plane. Tri (triangulation) and Scout link the planes. Advanced MPR has oblique planes, slabs, and curved MPR.");
            }
        });
    }

    JPopupMenu mprMenu(Component c) {
        JPopupMenu m = new JPopupMenu();
        Library.Series se = activeSeries();
        int acq = se == null ? 0 : PlaneProvider.acquired(se);
        String an = PlaneProvider.NAMES[acq].toLowerCase(Locale.ROOT);
        m.add(DeskLibrary.item("Original + the other 2 planes (3 views)", "lay3v", e -> mprInViewer(0, -1)));
        for (int p = 0; p < 3; p++) {
            if (p == acq) continue;
            int fp = p;
            m.add(DeskLibrary.item("Original + " + PlaneProvider.NAMES[p].toLowerCase(Locale.ROOT) + " (2 views)", "lay2v", e -> mprInViewer(1, fp)));
        }
        m.add(DeskLibrary.item("The other 2 planes only (no " + an + ")", "lay2v", e -> mprInViewer(2, -1)));
        m.addSeparator();
        for (int p = 0; p < 3; p++) {
            int fp = p;
            m.add(DeskLibrary.item("This viewport: " + PlaneProvider.NAMES[p] + (p == acq ? " (original)" : ""), (KeyStroke) null, e -> mprInViewer(3, fp)));
        }
        m.addSeparator();
        m.add(check("Plane buttons (A, C, S) on viewports", DeskActions.prefs().getBoolean("plane_chips", true), b -> {
            DeskActions.prefs().edit().putBoolean("plane_chips", b).apply();
            for (DeskView d : views) if (d != null) { Library.Series s2 = seriesOf(d); if (s2 != null) d.planeChips = b && reformattable(s2); d.repaint(); }
        }));
        return m;
    }

    /** Called when series were added to this study (for example a saved MPR reformat). */
    void seriesChanged() {
        seriesList.clear();
        for (Library.Series se : Library.displaySeries(study)) if (!se.slices().isEmpty()) seriesList.add(se);
        buildStrip();
    }

    static void studyChanged(Library.Study s) {
        DeskViewer v = OPEN.get(s.uid);
        if (v != null) v.seriesChanged();
        if (DeskLibrary.instance != null) DeskLibrary.instance.refresh();
    }

    void nextSeries(int d) {
        if (seriesList.isEmpty()) return;
        int i = seriesList.indexOf(activeSeries());
        i = Math.max(0, Math.min(seriesList.size() - 1, i + d));
        if (seriesList.get(i) != activeSeries()) load(active, seriesList.get(i));
    }

    void updateHeaders() {
        for (int k = 0; k < MAX; k++) {
            Library.Series se = seriesOf(views[k]);
            String t = views[k].prov == null ? "Choose series" : views[k].prov.seriesName();
            boolean other = se != null && se.study != study;
            if (other) t += "  ·  " + Library.fmtDateLong(se.study.date);
            if (se != null) t = se.number + "  " + t + "  ·  " + views[k].count() + (views[k].count() == 1 ? " image" : " images");
            headers[k].setText(t);
            headers[k].iconColor = DeskUi.SUB;
            headers[k].setForeground(other ? DeskUi.WARN : DeskUi.TEXT);
        }
    }

    void updateTitle() {
        title.setText(study.displayName(teacher) + (study.desc.isEmpty() ? "" : "   ·   " + study.desc) + "   ·   " + Library.fmtDateLong(study.date));
        title.setToolTipText("<html>" + DeskUi.esc(title.getText()) + "<br>Click for study details</html>");
        setTitle(teacher ? "Insula: teaching case" : study.displayName(false));
        for (DeskView v : views) { v.hidePhi = teacher; v.repaint(); }
        if (patientCard != null) patientCard.repaint();
    }

    void applyLayout(int l) { applyGrid(LAYOUTS[l][0], LAYOUTS[l][1]); }

    /** Shows rows × columns viewports, filling empty ones with series not shown yet. */
    void applyGrid(int r, int c) {
        rows = Math.max(1, Math.min(4, r));
        cols = Math.max(1, Math.min(4, c));
        layout = -1;
        for (int i = 0; i < LAYOUTS.length; i++) if (LAYOUTS[i][0] == rows && LAYOUTS[i][1] == cols) layout = i;
        maximized = -1;
        int n = rows * cols;
        for (int k = 0; k < n; k++) {
            if (views[k].prov != null) continue;
            for (Library.Series se : seriesList) {
                boolean used = false;
                for (int j = 0; j < n; j++) if (seriesOf(views[j]) == se) used = true;
                if (!used) { load(k, se); break; }
            }
        }
        layoutGrid();
        if (active >= n) setActive(0);
        updateHeaders();
        updateRefs();
        updateQuick();
        strip.repaint();
    }

    void layoutGrid() {
        grid.removeAll();
        if (maximized >= 0) {
            grid.setLayout(new GridLayout(1, 1, 4, 4));
            grid.add(ports[maximized]);
        } else {
            grid.setLayout(new GridLayout(rows, cols, 4, 4));
            for (int k = 0; k < rows * cols; k++) grid.add(ports[k]);
        }
        grid.revalidate();
        grid.repaint();
    }

    void toggleMaximize(int k) {
        if (visibleCount() < 2) return;
        maximized = maximized == k ? -1 : k;
        setActive(k);
        layoutGrid();
        strip.repaint();
    }

    void setActive(int i) {
        active = i;
        for (int k = 0; k < MAX; k++) { views[k].active = k == i && visibleCount() > 1; views[k].repaint(); }
        onSelection(views[i], views[i].selected);
        strip.repaint();
        updateKey();
        buildPresetRow();
        dsaUi.rebuild();
        updateQuick();
    }

    void selectTool(int t) {
        tool = t;
        String icon = null, group = null;
        for (Tl x : MEASURE) if (x.id == t) { lastMeasure = t; icon = x.icon; group = "measure"; }
        for (Tl x : ROI) if (x.id == t) { lastRoi = t; icon = x.icon; group = "roi"; }
        for (Tl x : ANNOTATE) if (x.id == t) { lastAnnot = t; icon = x.icon; group = "annot"; }
        if (group != null && quick.get(group) != null) quick.get(group).setIcon(icon);
        if (t == DeskView.T_ZOOM || t == DeskView.T_MAGNIFY) { zoomTool = t; if (quick.get("zoom") != null) quick.get("zoom").setIcon(t == DeskView.T_ZOOM ? "search" : "magnify"); }
        if (t != DeskView.T_RATIO) for (DeskView v : views) if ("CTR".equals(v.nextText) && activeShortcut == null) v.nextText = "";
        if (t != DeskView.T_TRI) clearTri();
        else if (!triTold) {
            triTold = true;
            DeskUi.toast(this, visibleCount() < 2 ? "Triangulation: show two or more series of the same scan (Layout), then click or drag on one; the others jump to the same point."
                    : "Triangulation: click or drag on an image; the other viewports jump to the same point.");
        }
        for (DeskView v : views) v.setTool(t);
        updateQuick();
    }

    void clearTri() { for (DeskView v : views) if (v.triMark != null) { v.triMark = null; v.repaint(); } }

    /** Click a point: viewports showing the same patient space move to the slice through it and mark it. */
    void triangulate(DeskView src, float ix, float iy) {
        if (src.prov == null || src.img == null) return;
        double[] sp = Triangulate.spacing(src.prov, src.index, src.img.colSp, src.img.rowSp);
        double[] P = Triangulate.toPatient(src.prov, src.index, sp, ix, iy);
        src.triMark = new float[]{ix, iy};
        src.repaint();
        if (P == null) { if (!triWarned) { triWarned = true; DeskUi.toast(this, "This series has no position data, so it can't be triangulated."); } return; }
        String fr = src.prov.frameOfRef();
        int found = 0;
        syncing = true;
        for (int k = 0; k < visibleCount(); k++) {
            DeskView o = views[k];
            if (o == src || o.prov == null) continue;
            String of = o.prov.frameOfRef();
            if (fr == null || !fr.equals(of)) { if (o.triMark != null) { o.triMark = null; o.repaint(); } continue; }
            double[] r = Triangulate.locate(o.prov, P, o.img != null ? o.img.colSp : 0, o.img != null ? o.img.rowSp : 0);
            if (r == null) continue;
            if ((int) r[0] != o.target) o.setIndex((int) r[0]);
            o.triMark = new float[]{(float) r[1], (float) r[2]};
            o.repaint();
            found++;
        }
        syncing = false;
        updateRefs();
        if (found == 0 && visibleCount() > 1 && !triWarned) {
            triWarned = true;
            DeskUi.toast(this, "No other viewport shows the same scan (same frame of reference). Show another series of this scan to triangulate.");
        }
    }
    boolean triWarned;

    void rotate(double deg) { DeskView d = av(); d.rot = ((d.rot + deg) % 360 + 360) % 360; d.repaint(); }

    void applyPreset(Windows.Preset p) { av().setWindow(p.level, p.width); markWl(av()); buildPresetRow(); if (syncWl) copyWindowFrom(av()); }

    /** With "same window in every viewport", copies a window to viewports showing the same modality. */
    void copyWindowFrom(DeskView src) {
        Library.Series ss = seriesOf(src);
        if (ss == null) return;
        for (int k = 0; k < visibleCount(); k++) {
            DeskView o = views[k];
            Library.Series os = seriesOf(o);
            if (o == src || os == null || !os.modality.equals(ss.modality)) continue;
            o.setWindow(src.wc, src.ww);
            if (src.voiLut >= 0) o.useVoiLut(src.voiLut);
        }
    }

    void setScout(boolean on, boolean ends) {
        crossRefs = on;
        refEnds = on && ends;
        DeskActions.prefs().edit().putBoolean("cross_refs", on).apply();
        updateRefs();
        updateQuick();
    }

    void setShowMeas(boolean b) { showMeas = b; for (DeskView d : views) { d.showMeasures = b; d.repaint(); } }
    void setShowAnn(boolean b) { showAnn = b; for (DeskView d : views) { d.showAnnotations = b; d.repaint(); } }
    void setGrid(boolean b) { for (DeskView d : views) { d.grid = b; d.repaint(); } if (b) DeskUi.toast(this, "Grid: one square is 1 cm (on images with pixel spacing)."); }

    void clearMarks() {
        if (av().annotations().isEmpty()) { DeskUi.toast(this, "There are no marks on this image."); return; }
        if (DeskUi.confirm(this, "Clear marks", "Remove every measurement and annotation on this image? You can undo this.", "Clear")) av().clearSlice();
    }

    /** Cardiothoracic ratio: the ratio tool, labelled CTR. */
    void startCtr() {
        selectTool(DeskView.T_RATIO);
        for (DeskView v : views) v.nextText = "CTR";
        DeskUi.toast(this, "CTR: draw the widest heart diameter, then the widest inner chest diameter.");
    }


    void updateKey() {
        if (keyBtn == null) return;
        DeskView v = av();
        boolean on = v.prov != null && v.prov.keyImages().contains(v.index);
        keyBtn.setIcon(on ? "starfill" : "star");
        keyBtn.iconColor = on ? new Color(0xFFD54F) : DeskUi.TEXT;
        keyBtn.tip(on ? "Unmark key image (K)" : "Mark as key image (K)");
        keyBtn.repaint();
    }

    void toggleKey() {
        DeskView v = av();
        if (v.prov == null) return;
        boolean was = v.prov.keyImages().contains(v.index);
        if (was) v.prov.keyImages().remove(v.index); else v.prov.keyImages().add(v.index);
        v.repaint();
        updateKey();
        DeskUi.toast(this, was ? "Key image mark removed." : "Marked as key image. Export key images as PDF from Export.");
    }

    public void onSelection(DeskView v, Ann a) {
        if (v == av()) {
            if (a == null) selBar.setVisible(false);
            else { selBar.setVisible(true); selText.setText(v.describe(a)); labelBtn.setVisible(Ann.isLabel(a.type)); }
        }
        updateResultHint();
    }

    public void onMeasureEdited(DeskView v, Ann a) {
        if (a != null && a == v.selected && v == av()) selText.setText(v.describe(a));
        if (a != null && a == resultAnn) updateResultHint();
    }

    void updateResultHint() {
        if (resultAnn == null) return;
        if (resultList == null || !resultList.contains(resultAnn)) { resultAnn = null; hintBar.setVisible(false); return; }
        hintText.setText("<html>" + DeskUi.esc(resultView.describe(resultAnn)) + "<br>" + DeskUi.esc(resultRef) + " For guidance only; reference values vary.</html>");
        hintBar.setVisible(true);
    }

    void editLabel() {
        DeskView v = av();
        Ann a = v.selected;
        if (a == null) return;
        String t = DeskUi.input(this, a.type == DeskView.T_TEXT ? "Text" : "Arrow label", null, a.text);
        if (t != null) v.setLabel(a, t);
    }

    void setFps(int f) {
        showFps(f);
        DeskActions.prefs().edit().putInt("fps", fps).apply();
    }

    void showFps(int f) {
        fps = Math.max(1, Math.min(60, f));
        updateSpeedLabel();
    }

    /** The speed button next to Movie: the frame rate, or "Recorded" when the run plays at its recorded speed. */
    void updateSpeedLabel() {
        DeskUi.Btn b = quick.get("play");
        if (b != null) b.repaint();
    }

    void setLoop(boolean on) {
        loop = on;
        playWaits = false;
        if (on) { play.start(DeskTicker.now(), delay(av())); cine.start(); } else cine.stop();
        updateQuick();
    }

    /** Once per screen refresh while playing: shows the next image when it's due, and never leaves one out. */
    void playTick() {
        double now = DeskTicker.now();
        for (int k = 0; k < visibleCount(); k++) if (views[k].loading) { playWaits = true; return; }
        if (playWaits) { playWaits = false; play.start(now, delay(av())); return; }   // it has only just appeared
        if (!play.ready(now, DeskTicker.period() / 2)) return;
        step();
        if (!av().loading) play.shown(now, delay(av()));
    }

    void step() {
        DeskView v = av();
        int n = v.count();
        if (n > 1) {
            if (bounce) {
                if (v.target + playDir >= n || v.target + playDir < 0) playDir = -playDir;
                v.setIndex(Math.max(0, Math.min(n - 1, v.target + playDir)));
            } else v.setIndex((v.target + 1) % n);
        }
    }

    /** One frame back or forward (wrapping), stopping playback first. */
    void frameStep(int d) {
        if (loop) setLoop(false);
        DeskView v = av();
        int n = v.count();
        if (n > 1) v.setIndex(((v.target + d) % n + n) % n);
    }

    void setBounce(boolean b) {
        bounce = b; playDir = 1;
        DeskActions.prefs().edit().putBoolean("cine_rock", b).apply();
        updateQuick();
    }

    /** Clean view for screenshots and teaching: hides the text, scale bar, and reference lines (Shift+C). */
    void setClean(boolean on) {
        clean = on;
        for (DeskView d : views) if (d != null) { d.overlay = !on; d.repaint(); }
        updateQuick();
        DeskUi.toast(this, on ? "Clean view: overlays hidden. Shift+C shows them again." : "Overlays shown.");
    }

    void setScaleBar(boolean on) {
        DeskActions.prefs().edit().putBoolean("scale_bar", on).apply();
        for (DeskView d : views) if (d != null) { d.scaleBar = on; d.repaint(); }
    }

    /** How long the frame shown now stays: its recorded time (variable frame rates included), or the chosen speed. */
    double delay(DeskView v) {
        if (recordedSpeed && v.prov != null) {
            double ms = Dsa.frameDelay(v.prov, v.index);
            if (ms > 0) return Math.max(5, Math.min(5000, ms));
        }
        return 1000.0 / Math.max(1, fps);
    }

    void setLink(boolean on) { link = on; if (on) syncFrom(av()); updateQuick(); }

    // ---------------- DeskView.Listener ----------------
    public void onActivated(DeskView v) { for (int k = 0; k < 4; k++) if (views[k] == v && k != active) setActive(k); }

    public void onIndexRequested(DeskView v) {
        if (tileN > 0 && !syncing) {
            int k = java.util.Arrays.asList(views).indexOf(v);
            if (k >= 0 && k < tileN && seriesOf(v) == tileSeries) { setTileBase(v.target - k); return; }
        }
        if (v != av()) return;
        Library.Series se = seriesOf(v);
        if (se != null && !(v.prov instanceof PlaneProvider)) Library.prefetch(se.slices(), v.target, v.scrollDir, loop && !bounce);
        if (link && !syncing) syncFrom(v);
    }

    public void onIndexChanged(DeskView v) {
        if (v == av()) { updateKey(); dsaUi.indexChanged(); }
        if (!syncing) updateRefs();
    }

    public void onWindowChanged(DeskView v) { markWl(v); if (syncWl && v == av()) copyWindowFrom(v); }
    public void onImageReady(DeskView v) { updateRefs(); if (v == av() && (fileVoiCount(v.img) > 0) != fileChipShown) buildPresetRow(); }
    public void onInteractionEnd(DeskView v) { if (v == av()) buildPresetRow(); }
    public void onImageTap(DeskView v, float x, float y) { if (tool == DeskView.T_TRI) triangulate(v, x, y); }

    public void onContextMenu(DeskView v, MouseEvent e) {
        JPopupMenu m = new JPopupMenu();
        if (v.selected != null) {
            m.add(DeskLibrary.item("Delete measurement", "trash", x -> v.deleteSelected()));
            m.add(DeskLibrary.item("Duplicate measurement", "copy", x -> v.duplicateSelected()));
            if (v.selected.type == DeskView.T_ARROW) m.add(DeskLibrary.item("Edit label…", "label", x -> editLabel()));
            m.addSeparator();
        }
        JMenu pm = DeskLibrary.menu("Window presets");
        pm.setIcon(DeskUi.icon("sliders", 18, DeskUi.TEXT));
        pm.setIconTextGap(10);
        fillPresets(pm);
        m.add(pm);
        m.add(DeskLibrary.item(v.invert ? "Invert off" : "Invert", "contrast", x -> { v.invert = !v.invert; v.render(); }));
        m.add(DeskLibrary.item("Rotate 90°", "rotate", x -> { v.rot = (v.rot + 90) % 360; v.repaint(); }));
        m.add(DeskLibrary.item("Flip horizontally", "fliph", x -> { v.flipH = !v.flipH; v.repaint(); }));
        m.add(DeskLibrary.item("Flip vertically", "flipv", x -> { v.flipV = !v.flipV; v.repaint(); }));
        m.add(DeskLibrary.item("Fit to window", "maximize", x -> v.resetView()));
        m.addSeparator();
        if (v.prov != null) {
            boolean key = v.prov.keyImages().contains(v.index);
            m.add(DeskLibrary.item(key ? "Unmark key image" : "Mark as key image", key ? "starfill" : "star", x -> toggleKey()));
        }
        m.add(DeskLibrary.item("Copy image", "copy", x -> copyImage()));
        m.add(DeskLibrary.item("Save image as PNG…", "save", x -> saveImage(false)));
        m.add(DeskLibrary.item("DICOM tags", "tags", x -> tags()));
        m.show(v, e.getX(), e.getY());
    }

    public void onMeasureDone(DeskView v, Ann a) {
        if (activeShortcut != null) {
            resultView = v;
            resultAnn = a;
            resultList = v.annotations();
            resultRef = activeShortcut.reference;
            for (DeskView o : views) o.nextText = "";
            activeShortcut = null;
            updateResultHint();
        }
        if (a.type == DeskView.T_ABC) askAbcSlices(v, a);
    }

    public void onArrowCreated(DeskView v, Ann a) {
        if (a.type == DeskView.T_TEXT) {
            String t = DeskUi.input(this, "Text", "The text to show at this point on the image.", "");
            if (t == null || t.isEmpty()) { v.removeAnn(a); a.done = false; v.repaint(); return; }
            a.text = t;
            return;
        }
        String t = DeskUi.input(this, "Arrow label", "Optional. Leave empty for an arrow without a label.", "");
        if (t != null && !t.isEmpty()) v.setLabel(a, t);
    }

    void askAbcSlices(DeskView v, Ann a) {
        double sp = sliceSpacing(v);
        String s = DeskUi.input(this, "Hematoma volume (ABC/2)", "Count the slices on which the hematoma is visible. Slice spacing here is "
                + String.format(Locale.ROOT, "%.2f mm", sp) + ", so C = slices x spacing.", "");
        if (s == null) return;
        int k;
        try { k = Integer.parseInt(s.trim()); } catch (Exception e) { k = 0; }
        if (k <= 0) { DeskUi.toast(this, "Enter the number of slices (1 or more)."); return; }
        a.text = "C=" + String.format(Locale.ROOT, "%.3f", k * sp / 10);
        v.persist();
        v.repaint();
        updateResultHint();
        String vol = Measure.abcVolume(v.img, a);
        DeskUi.toast(this, vol.isEmpty() ? "This image has no pixel spacing, so the volume can't be calculated." : vol + ". A volume of 30 mL or more is part of the ICH score.");
    }

    double sliceSpacing(DeskView v) {
        if (v.prov != null && v.count() > 1) {
            double[] a = v.prov.position(Math.max(0, v.index - 1)), b = v.prov.position(Math.min(v.count() - 1, Math.max(1, v.index)));
            if (a != null && b != null) { double d = Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2)); if (d > 0.01) return d; }
        }
        Library.Series se = seriesOf(v);
        if (se != null && !se.slices().isEmpty() && se.slices().get(0).geo().thick > 0) return se.slices().get(0).geo().thick;
        return 1;
    }

    // ---------------- study-type quick tools ----------------
    void detectStudyType(Library.Series se) {
        if (se == null) return;
        DeskActions.bg(() -> {
            String body = "", proto = "", contrast = "";
            try {
                Dicom.DataSet ds = Dicom.parse(Library.readFile(se.first().file));
                body = ds.str(0x00180015); proto = ds.str(0x00181030); contrast = ds.str(0x00180010);
            } catch (Exception ignored) { }
            String type = StudyType.detect(se.modality, study.desc, se.desc, body, proto, contrast);
            DeskActions.ui(() -> {
                if (!isDisplayable()) return;
                studyType = type;
                profile = StudyType.profile(type, se.modality);
                quick.get("smart").setText(StudyType.GENERAL.equals(type) ? "Smart" : shortName(type));
                buildPresetRow();
                if (hang) { hang = false; applyHanging(type); }
                String key = "recognized_" + study.uid;
                if (!StudyType.GENERAL.equals(type) && !DeskActions.prefs().getBoolean(key, false)) {
                    DeskActions.prefs().edit().putBoolean(key, true).apply();
                    DeskUi.toast(this, "Recognized: " + profile.title + ". Click Smart in the toolbar for tools suited to it.");
                }
            });
        });
    }

    /** Default layouts by study (Settings › Viewer › Default layouts): prior side by side, MR 2 × 2, MPR for spine CT. */
    void applyHanging(String type) {
        if (applyUserHanging()) { DeskUi.toast(this, "Your default layout for " + hpLabel() + " studies."); return; }
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        Hanging.Plan p = Hanging.plan(study, type, all, DeskActions.prefs());
        if (p.prior != null) startCompare(p.prior);
        else if (p.rows * p.cols > 1) applyGrid(p.rows, p.cols);
        if (p.mpr && activeSeries() != null && activeSeries().slices().size() >= 30) mpr(activeSeries(), -1, -1, 0);
        if (!p.why.isEmpty()) DeskUi.toast(this, "Default layout: " + p.why + " Change it in Settings › Viewer.");
    }

    static String shortName(String type) {
        switch (type) {
            case StudyType.CARDIAC_CTA: return "Cardiac";
            case StudyType.CTPA: return "CTPA";
            case StudyType.CTA: return "CTA";
            case StudyType.TRAUMA: return "Trauma";
            case StudyType.CVJ: return "CVJ";
            case StudyType.C_SPINE: return "C-spine";
            case StudyType.SPINE: return "Spine";
            case StudyType.BRAIN: return "Brain";
            case StudyType.NECK: return "Neck";
            case StudyType.CHEST: return "Chest";
            case StudyType.ABDOMEN: return "Abdomen";
            default: return "Smart";
        }
    }

    /** The CT window presets for this study type (none for other modalities). */
    List<Windows.Preset> presetsHere() {
        List<Windows.Preset> l = new ArrayList<>();
        Library.Series se = activeSeries();
        RawImage im = av().img;
        // HU windows only for images in HU: not for dose pages or dual-energy maps filed under CT
        if (se != null && "CT".equals(se.modality) && (im == null || (!im.rgb && "HU".equals(im.units)))) for (String n : Windows.forType(studyType)) { Windows.Preset p = Windows.get(n); if (p != null) l.add(p); }
        if (se != null) l.addAll(Windows.custom(DeskActions.prefs(), se.modality));
        return l;
    }

    /** Whether the preset row shows the "From the file" chip. */
    boolean fileChipShown;

    void buildPresetRow() {
        presetRow.removeAll();
        DeskView v = av();
        fileChipShown = fileVoiCount(v.img) > 0;
        Library.Series se = seriesOf(v);
        boolean ct = se != null && "CT".equals(se.modality);
        JLabel lab = DeskUi.label(ct ? "Window" : "Window", 12.5f, DeskUi.SUB);
        lab.setBorder(new EmptyBorder(0, 4, 0, 6));
        lab.setToolTipText("Or right-drag on the image: sideways for contrast, up or down for brightness");
        presetRow.add(lab);
        int i = 1;
        for (Windows.Preset p : presetsHere()) {
            boolean on = Math.abs(v.wc - p.level) < 0.5 && Math.abs(v.ww - p.width) < 0.5;
            DeskUi.Btn b = DeskUi.chip(p.name, on, e -> { av().setWindow(p.level, p.width); markWl(av()); buildPresetRow(); });
            b.tip(p.label() + "   (key " + i++ + ")" + (p.modality != null && Windows.get(p.name) == null ? "   ·   your preset: right-click to delete" : ""));
            if (Windows.get(p.name) == null) b.addMouseListener(new MouseAdapter() {
                public void mousePressed(MouseEvent e) {
                    if (!SwingUtilities.isRightMouseButton(e)) return;
                    JPopupMenu m = new JPopupMenu();
                    m.add(DeskLibrary.item("Delete preset “" + p.name + "”", "trash", x -> { Windows.deleteCustom(DeskActions.prefs(), p); buildPresetRow(); }));
                    m.show(b, e.getX(), e.getY());
                }
            });
            presetRow.add(b);
        }
        presetRow.add(DeskUi.chip("Default", false, e -> { av().defaultWindow(); markWl(av()); buildPresetRow(); }).tip("The window stored in the file (key 0)"));
        if (fileVoiCount(v.img) > 0) presetRow.add(DeskUi.chip(v.activeVoiLut(v.img) != null ? "File curve" : "From the file…", v.activeVoiLut(v.img) != null, e -> {
            JPopupMenu m = new JPopupMenu(); addFileVoi(m); Component src = (Component) e.getSource(); m.show(src, 0, src.getHeight());
        }).tip("The other windows and contrast curves (VOI LUTs) stored in this image"));
        presetRow.add(DeskUi.chip("Full range", false, e -> { av().autoWindow(); markWl(av()); buildPresetRow(); }).tip("Show every pixel value"));
        if (ct) presetRow.add(DeskUi.chip("More…", false, e -> presetsMenu((Component) e.getSource())));
        presetRow.add(DeskUi.chip("+ Save", false, e -> saveCustomPreset()).tip("Save the current window as your own preset for " + (se == null ? "this modality" : se.modality)));
        presetRow.revalidate();
        presetRow.repaint();
    }

    /** How many choices the image's file offers beyond its default window: further windows and VOI LUTs (curves). */
    static int fileVoiCount(RawImage im) {
        if (im == null || im.rgb) return 0;
        return (im.wcs != null ? Math.max(0, im.wcs.length - 1) : 0) + (im.voiLuts != null ? im.voiLuts.length : 0);
    }

    /** Adds the windows and VOI LUTs (contrast curves) stored in the active image's file to a menu. */
    void addFileVoi(JComponent menu) {
        DeskView v = av();
        RawImage im = v.img;
        if (fileVoiCount(im) == 0) return;
        if (im.wcs != null && (im.wcs.length > 1 || im.voiLuts != null)) for (int k = 0; k < im.wcs.length; k++) {
            double c = im.wcs[k], w = im.wws[k];
            menu.add(DeskLibrary.item("From the file: " + im.windowName(k) + "   W " + Windows.fmt(w) + " / L " + Windows.fmt(c), (KeyStroke) null,
                    e -> { av().setWindow(c, w); markWl(av()); buildPresetRow(); }));
        }
        if (im.voiLuts != null) for (int k = 0; k < im.voiLuts.length; k++) {
            int kk = k;
            menu.add(DeskLibrary.item("From the file: " + im.voiLutName(k) + "   (curve)" + (v.voiLut == k ? "  ✓" : ""), (KeyStroke) null,
                    e -> { av().useVoiLut(kk); buildPresetRow(); }));
        }
    }

    void fillPresets(JComponent menu) {
        menu.add(DeskLibrary.item("Default (from the file)", (KeyStroke) null, e -> { av().defaultWindow(); markWl(av()); buildPresetRow(); }));
        addFileVoi(menu);
        menu.add(DeskLibrary.item("Full range", (KeyStroke) null, e -> { av().autoWindow(); markWl(av()); buildPresetRow(); }));
        if (menu instanceof JMenu) ((JMenu) menu).addSeparator(); else ((JPopupMenu) menu).addSeparator();
        for (Windows.Preset p : Windows.ALL)
            menu.add(DeskLibrary.item(p.label(), (KeyStroke) null, e -> { av().setWindow(p.level, p.width); markWl(av()); buildPresetRow(); }));
    }

    /**
     * Manual calibration for images without a pixel size (scanned films, photos, some ultrasound): draw a line over
     * something of known length, select it, and enter the length. Applies to the whole series, on this device.
     */
    void calibrate() {
        DeskView v = av();
        Library.Series se = activeSeries();
        Ann a = v.selected;
        if (se == null || a == null || a.type != DeskView.T_LENGTH || !a.done) {
            DeskUi.info(this, "Calibrate", "Draw a length line over something of known size (a ruler on the film, a catheter, a calibration ball), select it, then choose Calibrate again.");
            selectTool(DeskView.T_LENGTH);
            return;
        }
        String cur = Measure.calibrated(v.img) ? " It measures " + Measure.fmtLen(v.img, a.p[0], a.p[1], a.p[2], a.p[3]) + " now" + (v.img.calib == null ? " (from the file's pixel spacing)." : " (" + v.img.calib + ").") : "";
        String t = DeskUi.input(this, "Real length of this line, in mm", "Every image in this series is then measured with this pixel size." + cur, "");
        if (t == null) return;
        double mm;
        try { mm = Double.parseDouble(t.trim().replace(',', '.')); } catch (Exception e) { DeskUi.toast(this, "Enter a number of millimetres."); return; }
        double c = Measure.calibrationFor(a, mm, v.img);
        if (c <= 0) { DeskUi.toast(this, "The line is too short to calibrate with."); return; }
        Library.setManualCalibration(se.uid, c);
        reloadAll();
        DeskUi.toast(this, String.format(Locale.ROOT, "Calibrated: %.4f mm per pixel for this series. Measurements now show “your calibration”.", c));
    }

    /** Re-reads the images in every viewport (after a calibration change). */
    void reloadAll() {
        for (int k = 0; k < views.length; k++) {
            DeskView d = views[k];
            if (d == null || d.prov == null) continue;
            Library.Series se = seriesOf(d);
            if (se == null) continue;
            int idx = d.index;
            if (d.prov instanceof PlaneProvider) { PlaneProvider pp = (PlaneProvider) d.prov; d.setProvider(new PlaneProvider(se, pp.vol, pp.plane), idx); }
            else { load(k, se); d.setIndex(idx); }
        }
    }

    // ---------------- spine and rib labels (assistive) ----------------
    JMenu spineMenu() {
        JMenu m = DeskLibrary.menu("Spine and rib labels (Beta)");
        Library.Series se = activeSeries();
        Spine.Result r = se == null ? null : Spine.cached(se.uid);
        if (r == null) { m.add(DeskLibrary.item("Label vertebrae and ribs", "layers", e -> labelSpine())); return m; }
        m.add(check("Show labels", spineShown, b -> { spineShown = b; refreshSpine(); }));
        m.add(DeskLibrary.item("Move every label up one level", "chevron", e -> { Spine.shift(r, 1); refreshSpine(); }));
        m.add(DeskLibrary.item("Move every label down one level", "chevron", e -> { Spine.shift(r, -1); refreshSpine(); }));
        m.add(DeskLibrary.item("How the numbering was made", "info", e -> DeskUi.info(this, "Spine and rib labels (Beta)", spineAbout(r))));
        m.add(DeskLibrary.item("Label again", "reset", e -> labelSpine()));
        return m;
    }

    static String spineAbout(Spine.Result r) {
        return r.anchor + (r.note.isEmpty() ? "" : "\n\n" + r.note) + "\n\n" + r.levels.size() + " vertebrae and " + r.ribs.size() + " ribs found. "
                + "These labels are assistive and not validated: count the vertebrae yourself before reporting a level. Unusual anatomy (cervical or lumbar ribs, 11 or 13 pairs of ribs, a lumbarised or sacralised segment) shifts the count; use Move every label up or down to correct it.";
    }

    void labelSpine() {
        Library.Series se = activeSeries();
        if (se == null) return;
        DeskUi.Busy pd = new DeskUi.Busy(this, "Labelling the spine…");
        pd.setVisible(true);
        DeskActions.bg(() -> {
            Spine.Result r = null;
            String err = null;
            try { r = Spine.run(se, (msg, pct) -> pd.setMessage(msg + "… " + pct + "%")); }
            catch (OutOfMemoryError oom) { err = "Not enough memory for this series."; }
            catch (Exception e) { err = e.getMessage(); }
            Spine.Result fr = r;
            String fe = err;
            DeskActions.ui(() -> {
                pd.close();
                if (fe != null) { DeskUi.info(this, "Spine labels", fe); return; }
                spineShown = true;
                refreshSpine();
                DeskUi.toast(this, "Labelled " + fr.levels.size() + " vertebrae and " + fr.ribs.size() + " ribs (Beta, check them). " + fr.anchor + (fr.note.isEmpty() ? "" : " " + fr.note));
            });
        });
    }

    void refreshSpine() {
        for (DeskView d : views) {
            if (d == null) continue;
            Library.Series se = seriesOf(d);
            d.spine = spineShown && se != null ? Spine.cached(se.uid) : null;
            d.repaint();
        }
    }

    void saveCustomPreset() {
        DeskView v = av();
        Library.Series se = seriesOf(v);
        if (v.img == null || se == null) return;
        String n = DeskUi.input(this, "Name for this window (W " + Windows.fmt(Math.round(v.ww)) + " / L " + Windows.fmt(Math.round(v.wc)) + ")", "For example: Liver lesion", "");
        if (n == null || n.trim().isEmpty()) return;
        Windows.saveCustom(DeskActions.prefs(), n.trim(), Math.round(v.wc), Math.round(v.ww), se.modality);
        buildPresetRow();
        DeskUi.toast(this, "Saved “" + n.trim() + "” for " + se.modality + " images. Right-click it to delete.");
    }

    void presetsMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        fillPresets(m);
        m.show(anchor, 0, anchor.getHeight());
    }

    void showSmart() {
        JPanel c = DeskUi.col();
        c.add(DeskUi.label(StudyType.GENERAL.equals(studyType) ? "Study type not recognized: general tools" : "Tools suited to this study", 13, DeskUi.SUB));
        final JDialog[] dlg = new JDialog[1];
        for (StudyType.Group g : profile.groups) {
            JLabel gt = DeskUi.label(g.title.toUpperCase(Locale.getDefault()), 12, DeskUi.SUB);
            gt.setBorder(new EmptyBorder(14, 0, 6, 0));
            gt.setAlignmentX(0);
            c.add(gt);
            JPanel r = new JPanel(new DeskUi.WrapLayout(6, 6));
            r.setOpaque(false);
            r.setAlignmentX(0);
            for (StudyType.Tool tl : g.tools) {
                DeskUi.Btn b = DeskUi.btn(tl.label, tl.icon, e -> { Window w = SwingUtilities.getWindowAncestor((Component) e.getSource()); if (w != null) w.dispose(); runTool(tl); });
                r.add(b);
            }
            r.setPreferredSize(new Dimension(560, r.getLayout().preferredLayoutSize(r).height));
            c.add(r);
        }
        JLabel q = DeskUi.label("Study quality ›", 14, DeskUi.VALUE);
        q.setBorder(new EmptyBorder(16, 0, 0, 0));
        q.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        q.setAlignmentX(0);
        q.addMouseListener(new MouseAdapter() { public void mouseClicked(MouseEvent e) { SwingUtilities.getWindowAncestor(q).dispose(); DeskActions.showQuality(DeskViewer.this, activeSeries()); } });
        c.add(q);
        for (Component k : c.getComponents()) ((JComponent) k).setAlignmentX(0);
        DeskUi.dialog(this, profile.title, c);
    }

    void runTool(StudyType.Tool t) {
        Library.Series se = activeSeries();
        switch (t.kind) {
            case "win": {
                Windows.Preset p = Windows.get(t.arg);
                if (p == null) return;
                av().setWindow(p.level, p.width);
                markWl(av());
                buildPresetRow();
                break;
            }
            case "mpr": mpr(se, t.arg.equals("coronal") ? 1 : t.arg.equals("sagittal") ? 2 : 0, -1, 0); break;
            case "slab": {
                String[] a = t.arg.split(":");
                mpr(se, -1, a[0].equals("minip") ? Volume.MINIP : Volume.MIP, Double.parseDouble(a[1]));
                break;
            }
            case "tool": {
                int id = t.arg.equals("angle") ? DeskView.T_ANGLE : t.arg.equals("ellipse") ? DeskView.T_ELLIPSE : t.arg.equals("cobb") ? DeskView.T_COBB : DeskView.T_LENGTH;
                selectTool(id);
                break;
            }
            case "short": startShortcut(StudyType.shortcut(t.arg)); break;
            case "3d": vrt(se, t.arg); break;
        }
    }

    void startShortcut(StudyType.Shortcut s) {
        if (s == null) return;
        activeShortcut = s;
        for (DeskView v : views) v.nextText = s.tool == DeskView.T_ABC ? "" : s.label;
        selectTool(s.tool);
        hintText.setText("<html><b>" + DeskUi.esc(s.label) + ":</b> " + DeskUi.esc(s.how) + "</html>");
        hintBar.setVisible(true);
    }

    void endShortcut() {
        activeShortcut = null;
        resultAnn = null;
        resultList = null;
        for (DeskView v : views) v.nextText = "";
        hintBar.setVisible(false);
    }

    // ---------------- linking ----------------
    int viewIndex(DeskView v) { for (int k = 0; k < 4; k++) if (views[k] == v) return k; return -1; }

    void syncFrom(DeskView src) {
        if (src.prov == null) return;
        int si = viewIndex(src);
        double[] sp = Compare.middle(src.prov, src.target), so = src.prov.orientation(src.target);
        syncing = true;
        for (int k = 0; k < visibleCount(); k++) {
            DeskView o = views[k];
            if (o == src || o.prov == null || o.count() == 0) continue;
            int target;
            double[] oo = o.prov.orientation(0);
            if (sp != null && so != null && oo != null && o.prov.position(0) != null) {
                double[] n = Volume.norm(Library.cross(oo));
                if (Math.abs(Library.dot(Volume.norm(Library.cross(so)), n)) < 0.7) continue;
                target = Compare.nearest(o.prov, n, Library.dot(sp, n) + align[k] - align[si]);
            } else target = Math.round(src.target * (o.count() - 1) / (float) Math.max(1, src.count() - 1));
            if (target >= 0 && target != o.target) o.setIndex(target);
        }
        syncing = false;
        updateRefs();
    }

    void autoAlign(int k) {
        align[k] = 0;
        DeskView v = views[k];
        if (v.prov == null || v.prov.orientation(0) == null) return;
        Library.Series sk = seriesOf(v);
        for (int j = 0; j < visibleCount(); j++) {
            if (j == k || views[j].prov == null) continue;
            Library.Series sj = seriesOf(views[j]);
            String fk = v.prov.frameOfRef(), fj = views[j].prov.frameOfRef();
            boolean sameSpace = sk != null && sj != null && sk.study == sj.study && fk != null && fk.equals(fj);
            if (sameSpace) { align[k] = align[j]; return; }
            double[] n = Volume.norm(Library.cross(v.prov.orientation(0)));
            double ck = Compare.centre(v.prov, n), cj = Compare.centre(views[j].prov, n);
            if (!Double.isNaN(ck) && !Double.isNaN(cj)) { align[k] = align[j] + (ck - cj); return; }
        }
    }

    void alignHere() {
        DeskView src = av();
        if (src.prov == null || visibleCount() < 2) { DeskUi.toast(this, "Show two or more series side by side first, for example with Compare."); return; }
        double[] sp = Compare.middle(src.prov, src.index);
        int changed = 0;
        for (int k = 0; k < visibleCount(); k++) {
            DeskView o = views[k];
            if (k == active || o.prov == null) continue;
            double[] op = o.prov.position(o.index), oo = o.prov.orientation(o.index);
            if (sp == null || op == null || oo == null) continue;
            double[] n = Volume.norm(Library.cross(oo));
            align[k] = align[active] + (Library.dot(op, n) - Library.dot(sp, n));
            changed++;
        }
        if (!link) link = true;
        DeskUi.toast(this, changed > 0 ? "Aligned. Linked viewports now scroll together from these slices." : "These series have no position data; they're linked by slice number instead.");
        updateQuick();
    }

    // ---------------- comparison ----------------
    void compare() {
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        List<Library.Study> rel = Compare.related(study, all);
        if (rel.isEmpty()) {
            DeskUi.info(this, "Compare", "There are no other studies of this patient in your library.\n\nImport or download a prior study (same patient ID), then click Compare again. You can also show any series with the series menu › From another study.");
            return;
        }
        if (rel.size() == 1) { startCompare(rel.get(0)); return; }
        String[] labels = new String[rel.size()], icons = new String[rel.size()];
        for (int i = 0; i < rel.size(); i++) {
            Library.Study o = rel.get(i);
            boolean prior = (o.date + o.time).compareTo(study.date + study.time) < 0;
            labels[i] = Library.fmtDateLong(o.date) + (prior ? "  (prior)" : "  (later)") + "\n" + o.modalities() + "   " + o.desc;
            icons[i] = "compare";
        }
        int w = DeskUi.choose(this, "Compare with", null, icons, labels);
        if (w >= 0) startCompare(rel.get(w));
    }

    void startCompare(Library.Study other) {
        Library.Series cur = activeSeries();
        if (cur == null && !seriesList.isEmpty()) cur = seriesList.get(0);
        if (cur == null) return;
        Library.Series match = Compare.bestMatch(cur, other);
        if (match == null) { DeskUi.toast(this, "That study has no images to compare."); return; }
        if (seriesOf(views[0]) != cur) load(0, cur);
        views[1].setProvider(null, 0);
        applyLayout(2);
        load(1, match);
        setActive(0);
        link = true;
        syncFrom(views[0]);
        updateHeaders();
        updateQuick();
        boolean prior = (other.date + other.time).compareTo(study.date + study.time) < 0;
        DeskUi.toast(this, "Comparing with the " + (prior ? "prior" : "later") + " study of " + Library.fmtDateLong(other.date)
                + ". Scrolling is linked. If the anatomy doesn't line up, scroll one side to match and click Align.");
    }

    // ---------------- remembered windows ----------------
    boolean rememberWl() { return DeskActions.prefs().getBoolean("remember_wl", true); }

    void markWl(DeskView v) {
        int k = viewIndex(v);
        if (k < 0) return;
        wlTouched[k] = true;
        saveWl.restart();
    }

    void saveWindows() {
        if (!rememberWl()) return;
        for (int k = 0; k < MAX; k++) {
            Library.Series se = seriesOf(views[k]);
            if (se != null && wlTouched[k] && !DeskDsa.on(views[k])) { Store.saveWindow(null, se.uid, views[k].wc, views[k].ww); wlTouched[k] = false; }
        }
    }

    // ---------------- quick bar ----------------
    void updateQuick() {
        if (quick.isEmpty()) return;
        quick.get("scroll").setOn(tool == DeskView.T_SCROLL);
        quick.get("window").setOn(tool == DeskView.T_WL);
        quick.get("pan").setOn(tool == DeskView.T_PAN);
        quick.get("zoom").setOn(tool == DeskView.T_ZOOM || tool == DeskView.T_MAGNIFY);
        quick.get("tri").setOn(tool == DeskView.T_TRI);
        quick.get("rotate").setOn(tool == DeskView.T_ROTATE);
        boolean m = false, r = false, an = false;
        for (Tl x : MEASURE) m |= x.id == tool;
        for (Tl x : ROI) r |= x.id == tool;
        for (Tl x : ANNOTATE) an |= x.id == tool;
        quick.get("measure").setOn(m);
        quick.get("roi").setOn(r);
        quick.get("annot").setOn(an);
        quick.get("play").setOn(loop);
        quick.get("play").setText(loop ? "Pause" : "Movie");
        quick.get("play").setIcon(loop ? "pause" : "movie");
        quick.get("panel").setOn(panelShown);
        updateSpeedLabel();
        boolean multi = visibleCount() > 1;
        quick.get("sync").setOn(link && multi);
        quick.get("scout").setOn(crossRefs && multi);
        DeskView a = av();
        quick.get("dsa").setVisible(a.prov != null && Dsa.applicable(DeskDsa.base(a)));
        quick.get("dsa").setOn(DeskDsa.on(a));
    }

    /** Fusion: a PET, SPECT, or other series of the study in colour over the active viewport. */
    JMenu fusionMenu() {
        DeskView v = av();
        JMenu fm = DeskLibrary.menu(v.fusion == null ? "Fusion (PET/CT)" : "Fusion: " + v.fusion.name);
        Library.Series base = v.prov == null ? null : seriesOf(v);
        List<Library.Series> cands = study == null ? new ArrayList<>() : Fusion.candidates(study, base);
        if (cands.isEmpty()) { JMenuItem none = new JMenuItem("No PET, SPECT, or other series in the same frame of reference"); none.setEnabled(false); fm.add(none); }
        for (Library.Series c : cands) {
            fm.add(DeskLibrary.item((v.fusion != null && v.fusion.name.equals(c.desc) ? "✓ " : "") + c.modality + " · " + (c.desc.isEmpty() ? "Series " + c.number : c.desc) + " (" + c.slices().size() + ")", (KeyStroke) null, e -> startFusion(v, c)));
        }
        if (v.fusion != null) {
            fm.addSeparator();
            Fusion f = v.fusion;
            JMenu op = DeskLibrary.menu("Opacity: " + Math.round(f.opacity * 100) + "%");
            for (int k : new int[]{30, 45, 60, 75, 90}) op.add(check(k + "%", Math.round(f.opacity * 100) == k, b -> { f.opacity = k / 100.0; refuse(); }));
            fm.add(op);
            JMenu lu = DeskLibrary.menu("Colours: " + Fusion.LUTS[f.lut]);
            for (int k = 0; k < Fusion.LUTS.length; k++) { int kk = k; lu.add(check(Fusion.LUTS[k], f.lut == k, b -> { f.lut = kk; refuse(); })); }
            fm.add(lu);
            JMenu wn = DeskLibrary.menu("Window: " + f.windowLabel());
            double[][] ws = f.suv > 0 ? new double[][]{{0, 3}, {0, 5}, {0, 8}, {0, 12}, {2.5, 10}} : new double[][]{};
            for (double[] w : ws) wn.add(DeskLibrary.item(String.format(Locale.ROOT, "SUV %.1f–%.0f", w[0], w[1]), (KeyStroke) null, e -> { f.setWindow(w[0], w[1]); refuse(); }));
            wn.add(DeskLibrary.item("Custom…", (KeyStroke) null, e -> {
                String in = DeskUi.input(this, "Fusion window", f.suv > 0 ? "SUV range, low and high (for example 0 6):" : "Value range, low and high:", null);
                if (in == null) return;
                String[] pp = in.trim().split("[\\s,–-]+");
                try { f.setWindow(Double.parseDouble(pp[0]), Double.parseDouble(pp[1])); refuse(); } catch (Exception x) { DeskUi.toast(this, "Type two numbers, for example 0 6."); }
            }));
            fm.add(wn);
            fm.add(DeskLibrary.item("Stop fusion", "close", e -> { v.fusion = null; refuse(); }));
        }
        return fm;
    }

    void startFusion(DeskView v, Library.Series c) {
        try {
            v.fusion = new Fusion(new SliceProvider.SeriesProvider(c));
            refuse();
            DeskUi.toast(this, "Fused " + c.modality + " " + v.fusion.windowLabel() + ". More › Fusion: opacity, colours, window. The probe shows the overlay's value.");
        } catch (Exception e) { DeskUi.info(this, "Can't fuse", e.getMessage()); }
    }

    void refuse() { DeskView v = av(); v.render(); }

    JPopupMenu moreMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Quick tools for this study", "smart", e -> showSmart()));
        m.add(DeskLibrary.item("Study quality", "quality", e -> DeskActions.showQuality(this, activeSeries())));
        m.add(DeskLibrary.item("Study details", "info", e -> DeskActions.studyInfo(this, study, teacher)));
        m.add(DeskLibrary.item("DICOM tags", "tags", e -> tags()));
        m.add(spineMenu());
        List<Library.Series> docs = DocSummary.nonImage(study);
        if (!docs.isEmpty()) m.add(DeskLibrary.item("Reports and documents (" + docs.size() + ")", "report", e -> DeskActions.showDocs(this, DocSummary.nonImage(study))));
        m.add(fusionMenu());
        m.addSeparator();
        m.add(check("Series panel", panelShown, b -> setPanel(b)));
        JMenu size = DeskLibrary.menu("Series cards");
        String[] sizes = {"Small", "Medium", "Large"};
        for (int i = 0; i < 3; i++) {
            int k = i;
            JMenuItem it = DeskLibrary.item(sizes[i], (KeyStroke) null, e -> setCardSize(k));
            if (k == DeskActions.prefs().getInt("series_size", 1)) it.setFont(it.getFont().deriveFont(Font.BOLD));
            size.add(it);
        }
        m.add(size);
        m.add(check("Annotations", showAnn, b -> setShowAnn(b)));
        m.add(check("Measurements", showMeas, b -> setShowMeas(b)));
        m.add(check("1 cm grid", views[0].grid, b -> setGrid(b)));
        m.add(check("Scale bar", views[0].scaleBar, b -> setScaleBar(b)));
        m.add(check("Overlays stored in the file (60xx)", views[0].showOverlays, b -> { DeskActions.prefs().edit().putBoolean("dicom_overlays", b).apply(); for (DeskView d : views) if (d != null) { d.showOverlays = b; d.repaint(); } }));
        m.add(check("Clean view: hide all overlays   (Shift+C)", clean, b -> setClean(b)));
        m.add(check("Patient and study text on images", views[0].cornerInfo, b -> { for (DeskView d : views) { d.cornerInfo = b; d.repaint(); } }));
        m.add(check("Teacher mode (hide patient details)", teacher, b -> {
            teacher = b;
            DeskActions.prefs().edit().putBoolean("teacher", b).apply();
            updateTitle();
            if (b) DeskUi.toast(this, "Teacher mode hides the patient's name and IDs on screen and in exports.");
        }));
        m.addSeparator();
        m.add(DeskLibrary.item("Guide to every tool", "book", e -> DeskGuide.open(this)));
        m.add(DeskLibrary.item("Keyboard and mouse", "help", e -> DeskGuide.shortcuts(this)));
        return m;
    }

    void setCardSize(int k) {
        DeskActions.prefs().edit().putInt("series_size", k).apply();
        seriesPane.pane.setPreferredSize(new Dimension(panelWidth(), 10));
        patientCard.revalidate();
        buildStrip();
        getContentPane().revalidate();
        getContentPane().repaint();
    }

    static JCheckBoxMenuItem check(String t, boolean on, java.util.function.Consumer<Boolean> a) {
        JCheckBoxMenuItem i = new JCheckBoxMenuItem(t, on);
        i.addActionListener(e -> a.accept(i.isSelected()));
        return i;
    }

    void resetAll() {
        clearTri();
        for (int k = 0; k < MAX; k++) {
            DeskView d = views[k];
            d.invert = false;
            d.resetView();
            d.defaultWindow();
            Library.Series se = seriesOf(d);
            if (se != null) Store.clearWindow(null, se.uid);
            wlTouched[k] = false;
        }
        buildPresetRow();
        DeskUi.toast(this, "View reset. Window settings are back to the file's defaults.");
    }

    void tips() {
        JPanel c = DeskUi.col();
        String[][] rows = {
                {"layers", "Mouse wheel scrolls through images. Right-drag sets the window anywhere; middle-drag pans; Ctrl+wheel zooms."},
                {"sidebar", "Drag a series card from the panel onto any viewport. Drag a viewport's header onto another to swap them."},
                {"lay4", "Layout picks up to 4 × 4 viewports. Tri (T) finds the same point in every series of the scan."},
                {"ruler", "Measure, ROI, and Annotate keep their tools under the small arrow next to each. Tools shows everything at once."},
                {"sliders", "Window presets are along the bottom; keys 1 to 9 choose them, 0 resets."},
                {"help", "Help › Keyboard and mouse lists every shortcut."}};
        for (String[] r : rows) {
            JPanel row = new JPanel(new BorderLayout(14, 0));
            row.setOpaque(false);
            row.setBorder(new EmptyBorder(8, 0, 0, 0));
            row.add(new JLabel(DeskUi.icon(r[0], 24, DeskUi.ACCENT)), BorderLayout.WEST);
            JLabel l = new JLabel("<html><div style='width:420px'>" + DeskUi.esc(r[1]) + "</div></html>");
            l.setFont(DeskUi.font(14, Font.PLAIN));
            l.setForeground(DeskUi.TEXT);
            row.add(l, BorderLayout.CENTER);
            row.setAlignmentX(0);
            c.add(row);
        }
        DeskActions.prefs().edit().putBoolean("desk_viewer_tips2", true).apply();
        DeskUi.dialog(this, "Quick tips", c, "Got it");
    }

    // ---------------- cross-references ----------------
    void updateRefs() {
        int n = maximized >= 0 ? 1 : visibleCount();
        for (int k = 0; k < MAX; k++) {
            DeskView t = views[k];
            t.refLines.clear();
            if (!crossRefs || n < 2 || k >= n || t.prov == null || t.img == null) { t.repaint(); continue; }
            double[] tp = t.prov.position(t.index), to = t.prov.orientation(t.index);
            String fr = t.prov.frameOfRef();
            double[] tsp = Triangulate.spacing(t.prov, t.index, t.img.colSp, t.img.rowSp);   // the file's own, where there is one: a calibration doesn't move the image
            double cs = tsp == null ? 0 : tsp[0], rs = tsp == null ? 0 : tsp[1];
            if (tp == null || to == null || fr == null || cs <= 0 || rs <= 0) { t.repaint(); continue; }
            for (int j = 0; j < n; j++) {
                DeskView o = views[j];
                if (j == k || o.prov == null || o.count() == 0 || !fr.equals(o.prov.frameOfRef())) continue;
                int[] which = refEnds && o.count() > 2 ? new int[]{o.index, 0, o.count() - 1} : new int[]{o.index};
                for (int w = 0; w < which.length; w++) {
                    if (w > 0 && which[w] == o.index) continue;
                    double[] op = o.prov.position(which[w]), oo = o.prov.orientation(which[w]);
                    if (op == null || oo == null) continue;
                    double[] nn = Library.cross(oo);
                    double a = cs * (to[0] * nn[0] + to[1] * nn[1] + to[2] * nn[2]);
                    double b = rs * (to[3] * nn[0] + to[4] * nn[1] + to[5] * nn[2]);
                    double d = (tp[0] - op[0]) * nn[0] + (tp[1] - op[1]) * nn[1] + (tp[2] - op[2]) * nn[2];
                    float[] seg = clip(a, b, d, t.img.w, t.img.h);
                    if (seg != null) t.refLines.add(w == 0 ? seg : new float[]{seg[0], seg[1], seg[2], seg[3], 1});
                }
            }
            t.repaint();
        }
    }

    static float[] clip(double a, double b, double d, int w, int h) {
        if (Math.abs(a) < 1e-6 && Math.abs(b) < 1e-6) return null;
        double i0 = -0.5, i1 = w - 0.5, j0 = -0.5, j1 = h - 0.5;
        List<double[]> pts = new ArrayList<>();
        if (Math.abs(b) > 1e-9) for (double i : new double[]{i0, i1}) { double j = -(a * i + d) / b; if (j >= j0 && j <= j1) pts.add(new double[]{i, j}); }
        if (Math.abs(a) > 1e-9) for (double j : new double[]{j0, j1}) { double i = -(b * j + d) / a; if (i >= i0 && i <= i1) pts.add(new double[]{i, j}); }
        if (pts.size() < 2) return null;
        double[] p = pts.get(0), q = null;
        for (double[] x : pts) if (Math.hypot(x[0] - p[0], x[1] - p[1]) > 0.5) { q = x; break; }
        if (q == null) return null;
        return new float[]{(float) p[0] + 0.5f, (float) p[1] + 0.5f, (float) q[0] + 0.5f, (float) q[1] + 0.5f};
    }

    // ---------------- series and exports ----------------
    void seriesMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        for (Library.Series s : seriesList) {
            JMenuItem it = DeskLibrary.item(s.number + "   " + (s.desc.isEmpty() ? s.modality : s.desc) + "   (" + s.slices().size() + ")", (KeyStroke) null, e -> load(active, s));
            if (s == activeSeries()) it.setFont(it.getFont().deriveFont(Font.BOLD));
            m.add(it);
        }
        m.addSeparator();
        m.add(DeskLibrary.item("From another study…", "compare", e -> pickOtherStudy()));
        m.show(anchor, 0, anchor.getHeight());
    }

    void pickOtherStudy() {
        List<Library.Series> all = new ArrayList<>();
        List<String> labels = new ArrayList<>(), icons = new ArrayList<>();
        for (Library.Series s : Library.allSeries()) {
            if (s.study == study || s.slices().isEmpty()) continue;
            all.add(s);
            labels.add((teacher ? "" : s.study.patientName + "   ") + Library.fmtDateLong(s.study.date) + "\n" + s.modality + "   " + s.label() + "   (" + s.slices().size() + ")");
            icons.add("layers");
        }
        if (all.isEmpty()) { DeskUi.toast(this, "There are no other studies in the library."); return; }
        int w = DeskUi.choose(this, "Show a series from another study", null, icons.toArray(new String[0]), labels.toArray(new String[0]));
        if (w >= 0) load(active, all.get(w));
    }

    void seriesOptions(Library.Series se, MouseEvent e) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Show in selected viewport", "layers", x -> load(active, se)));
        m.add(DeskLibrary.item("MPR (3 planes)", "cube", x -> mpr(se, -1, -1, 0)));
        m.add(DeskLibrary.item("3D VRT (Beta)", "orbit", x -> vrt(se, null)));
        m.add(DeskLibrary.item("Study quality", "quality", x -> DeskActions.showQuality(this, se)));
        m.add(DeskLibrary.item("DICOM tags", "tags", x -> { Library.ImageInfo i = se.first(); if (i != null) DeskActions.showTags(this, i.file); }));
        m.add(DeskLibrary.item("Export anonymized series (ZIP)…", "share", x -> DeskActions.exportAnon(this, se.images, "series")));
        m.add(DeskLibrary.item("Send series to PACS…", "server", x -> DeskActions.sendToPacs(this, se.images, "series")));
        m.show(e.getComponent(), e.getX(), e.getY());
    }

    JPopupMenu exportMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Copy image", "copy", e -> copyImage()));
        m.add(DeskLibrary.item("Save image as PNG…", "download", e -> saveImage(false)));
        m.add(DeskLibrary.item("Save image as JPEG…", "download", e -> saveImage(true)));
        m.add(DeskLibrary.item("Key images as PDF…", "report", e -> exportPdf()));
        m.addSeparator();
        m.add(DeskLibrary.item("Anonymized series (ZIP)…", "file", e -> { Library.Series se = activeSeries(); if (se != null) DeskActions.exportAnon(this, se.images, "series"); }));
        m.add(DeskLibrary.item("Send series to PACS…", "server", e -> { Library.Series se = activeSeries(); if (se != null) DeskActions.sendToPacs(this, se.images, "series"); }));
        m.add(DeskLibrary.item("Study set with measurements…", "export", e -> DeskActions.exportStudySet(this, Collections.singletonList(study), study.desc.isEmpty() ? "Study" : study.desc)));
        return m;
    }

    boolean noPhi() { return teacher || DeskActions.prefs().getBoolean("hidephi", false); }

    void saveImage(boolean jpeg) {
        if (av().img == null) { DeskUi.toast(this, "No image to save."); return; }
        BufferedImage b = av().snapshot(noPhi());
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            if (jpeg) bo.write(DeskPdf.jpeg(b)); else ImageIO.write(b, "png", bo);
            DeskActions.saveBytes(this, bo.toByteArray(), "insula_" + DeskActions.stamp() + (jpeg ? ".jpg" : ".png"));
            Store.log(null, "share", "Image saved", av().prov.seriesName() + ", image " + (av().index + 1), true);
        } catch (Exception e) { DeskUi.info(this, "Couldn't save", DeskUi.friendly(e)); }
    }

    void copyImage() {
        if (av().img == null) { DeskUi.toast(this, "No image to copy."); return; }
        BufferedImage b = av().snapshot(noPhi());
        Transferable t = new Transferable() {
            public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[]{DataFlavor.imageFlavor}; }
            public boolean isDataFlavorSupported(DataFlavor f) { return DataFlavor.imageFlavor.equals(f); }
            public Object getTransferData(DataFlavor f) { return b; }
        };
        try { Toolkit.getDefaultToolkit().getSystemClipboard().setContents(t, null); DeskUi.toast(this, "Image copied. Paste it into a document or message."); }
        catch (Exception e) { DeskUi.toast(this, "Couldn't copy: " + DeskUi.friendly(e)); }
    }

    void exportPdf() {
        DeskView v = av();
        if (v.prov == null) return;
        List<Integer> idx = new ArrayList<>(v.prov.keyImages());
        Collections.sort(idx);
        if (idx.isEmpty()) { idx.add(v.index); DeskUi.toast(this, "No key images marked, so the current image is exported. Mark key images with the star (K)."); }
        int keep = v.index;
        DeskPdf pdf = new DeskPdf();
        Library.Series se = activeSeries();
        for (int i : idx) {
            v.setIndexNow(i);
            DeskPdf.Page p = new DeskPdf.Page();
            if (se != null) {
                if (!noPhi()) p.lines.add(se.study.patientName + "   " + se.study.patientId + "   " + se.study.ageSex());
                p.lines.add(Library.fmtDateLong(se.study.date) + "   " + se.study.desc);
                p.lines.add(se.modality + "   " + se.label() + "   Image " + (i + 1) + " of " + v.count());
            }
            p.image = v.snapshot(noPhi());
            p.footer = "Insula DICOM Viewer - not for primary diagnosis";
            pdf.pages.add(p);
        }
        v.setIndexNow(keep);
        v.repaint();
        try {
            File f = new File(Library.exportDir, "insula_key_images_" + DeskActions.stamp() + ".pdf");
            pdf.write(f);
            Store.log(null, "share", "Key images PDF", idx.size() + " page" + (idx.size() == 1 ? "" : "s"), true);
            DeskActions.saveExport(this, f, f.getName());
        } catch (Exception e) { DeskUi.info(this, "PDF export failed", DeskUi.friendly(e)); }
    }

    void tags() {
        SliceProvider p = av().prov;
        Library.SliceRef r = p == null ? null : p.ref(av().index);
        if (r != null) DeskActions.showTags(this, r.info.file);
    }

    void vrt(Library.Series se, String preset) {
        if (se == null) return;
        if (se.slices().size() < 10) { DeskUi.toast(this, "3D needs a stack of at least 10 slices. Choose a series with more images."); return; }
        DeskVrt.open(this, se, preset);
    }

    void mpr(Library.Series se, int plane, int slabMode, double slabMm) {
        if (se == null) return;
        DeskMpr.open(this, se, plane, slabMode, slabMm);
    }
}
