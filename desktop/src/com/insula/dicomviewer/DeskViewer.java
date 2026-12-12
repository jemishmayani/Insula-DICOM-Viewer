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

/** A study window: series panel, up to four linked viewports, tools, presets, comparison, and exports. */
final class DeskViewer extends JFrame implements DeskView.Listener {
    static final int[][] LAYOUTS = {{1, 1}, {2, 1}, {1, 2}, {3, 1}, {1, 3}, {2, 2}};
    static final String[] LAYOUT_ICONS = {"lay1", "lay2v", "lay2h", "lay3v", "lay3h", "lay4"};
    static final String[] LAYOUT_NAMES = {"Single", "Two stacked", "Two side by side", "Three stacked", "Three in a row", "Grid of four"};
    static final Object[][] MEASURE_TOOLS = {
            {DeskView.T_SELECT, "select", "Select and edit (M)"},
            {DeskView.T_LENGTH, "length", "Length (L)"},
            {DeskView.T_ANGLE, "angle", "Angle (A)"},
            {DeskView.T_COBB, "cobb", "Cobb angle (C)"},
            {DeskView.T_PTLINE, "ptline", "Point to line: midline shift, Chamberlain (D)"},
            {DeskView.T_ABC, "abc", "Hematoma volume, ABC/2 (B)"},
            {DeskView.T_ELLIPSE, "ellipse", "Ellipse ROI: area, mean, SD (E)"},
            {DeskView.T_RECT, "rect", "Rectangle ROI: area, mean, SD (R)"},
            {DeskView.T_PROBE, "probe", "Pixel value / HU (V)"},
            {DeskView.T_ARROW, "arrow", "Arrow with label (N)"},
            {DeskView.T_ERASE, "eraser", "Eraser: click a mark (X)"},
    };
    static final Map<String, DeskViewer> OPEN = new HashMap<>();

    final Library.Study study;
    final List<Library.Series> seriesList = new ArrayList<>();
    final DeskView[] views = new DeskView[4];
    final JPanel[] ports = new JPanel[4];
    final DeskUi.Btn[] headers = new DeskUi.Btn[4];
    int layout = 0, active = 0, fps = 10, tool = DeskView.T_SCROLL, maximized = -1;
    boolean link = true, loop, crossRefs = true, showAnn = true, showMeas = true, teacher, syncing;
    final double[] align = new double[4];
    final boolean[] wlTouched = new boolean[4];
    String studyType = StudyType.GENERAL;
    StudyType.Profile profile = StudyType.profile(StudyType.GENERAL, "");
    StudyType.Shortcut activeShortcut;
    DeskView resultView;
    Ann resultAnn;
    List<Ann> resultList;
    String resultRef = "";
    final JPanel grid = new JPanel();
    JPanel quickRow;
    /** The series list; it follows the panel's width so thumbnails are never cut off. */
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
    final JLabel hintText = DeskUi.label("", 13.5f, DeskUi.TEXT), selText = DeskUi.label("", 14, DeskUi.TEXT), title = DeskUi.title("", 16);
    final Map<String, DeskUi.Btn> quick = new HashMap<>();
    final Map<Integer, DeskUi.Btn> toolBtns = new HashMap<>();
    DeskUi.Btn keyBtn, labelBtn;
    final javax.swing.Timer cine = new javax.swing.Timer(100, e -> step());
    final DeskDsa dsaUi = new DeskDsa(this);
    /** Play runs at the speed they were recorded (Frame Time / Frame Time Vector) when the file says. */
    boolean recordedSpeed = true;
    final javax.swing.Timer saveWl = new javax.swing.Timer(700, e -> saveWindows());

    static void open(Library.Study s, String seriesUid) {
        DeskViewer v = OPEN.get(s.uid);
        if (v != null && v.isDisplayable()) {
            v.toFront();
            v.requestFocus();
            if (seriesUid != null) { Library.Series se = Library.series(seriesUid); if (se != null) v.load(v.active, se); }
            return;
        }
        v = new DeskViewer(s, seriesUid);
        OPEN.put(s.uid, v);
        v.setVisible(true);
    }

    static void closeFor(Library.Study s) { DeskViewer v = OPEN.remove(s.uid); if (v != null) v.dispose(); }

    DeskViewer(Library.Study s, String startSeries) {
        super(s.displayName(false));
        study = s;
        setIconImages(DeskMain.icons());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        for (Library.Series se : study.series) if (!se.slices().isEmpty()) seriesList.add(se);
        teacher = DeskActions.prefs().getBoolean("teacher", false);
        fps = DeskActions.prefs().getInt("fps", 10);
        recordedSpeed = DeskActions.prefs().getBoolean("cine_recorded", true);
        saveWl.setRepeats(false);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(DeskUi.BG);
        JPanel north = DeskUi.col();
        north.add(topBar());
        hintBar.setBackground(new Color(0x2E3A4A));
        hintBar.setBorder(new EmptyBorder(6, 16, 6, 8));
        hintBar.add(hintText, BorderLayout.CENTER);
        hintBar.add(DeskUi.ghost("close", "Hide", e -> endShortcut()), BorderLayout.EAST);
        hintBar.setVisible(false);
        north.add(hintBar);
        root.add(north, BorderLayout.NORTH);
        root.add(seriesPanel(), BorderLayout.WEST);
        root.add(measureRail(), BorderLayout.EAST);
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
        for (int k = 0; k < 4; k++) buildPort(k);
        keys(root);

        Library.Series first = startSeries != null ? Library.series(startSeries) : (seriesList.isEmpty() ? null : seriesList.get(0));
        if (first != null && !first.slices().isEmpty()) load(0, first);
        buildStrip();
        applyLayout(0);
        selectTool(DeskView.T_SCROLL);
        setActive(0);
        updateTitle();
        Library.ImageInfo fi = first != null ? first.first() : null;
        if (fi != null && fi.frameTime > 0) setFps((int) Math.max(1, Math.min(60, Math.round(1000 / fi.frameTime))));
        detectStudyType(first);

        Rectangle b = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1440, b.width - 40), Math.min(920, b.height - 40));
        setLocationRelativeTo(null);
        setMinimumSize(new Dimension(900, 600));
        if (b.width < 1600) setExtendedState(MAXIMIZED_BOTH);
        addWindowListener(new WindowAdapter() {
            public void windowClosed(WindowEvent e) { cine.stop(); saveWindows(); OPEN.remove(study.uid); }
            public void windowOpened(WindowEvent e) { if (!DeskActions.prefs().getBoolean("desk_viewer_tips", false)) SwingUtilities.invokeLater(() -> tips()); }
        });
    }

    // ---------------- construction ----------------
    JComponent topBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setBackground(DeskUi.BAR);
        bar.setBorder(new EmptyBorder(6, 12, 6, 8));
        // The title gives way to the toolbar on narrow windows (it ends with "…"; the full text is in the tooltip).
        JPanel left = new JPanel(new BorderLayout()) {
            public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                int room = DeskViewer.this.getWidth() - (quickRow == null ? 1000 : quickRow.getPreferredSize().width) - 50;
                return new Dimension(Math.min(d.width, Math.max(260, room)), d.height);
            }
        };
        left.setOpaque(false);
        title.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        title.setToolTipText("Study details");
        title.addMouseListener(new MouseAdapter() { public void mouseClicked(MouseEvent e) { DeskActions.studyInfo(DeskViewer.this, study, teacher); } });
        left.add(title, BorderLayout.CENTER);
        bar.add(left, BorderLayout.WEST);
        JPanel q = DeskUi.row(2);
        quickRow = q;
        qItem(q, "smart", "smart", "Smart", "Tools suited to this study", e -> showSmart());
        q.add(sep());
        qItem(q, "scroll", "layers", "Scroll", "Left button scrolls through images (S)", e -> selectTool(DeskView.T_SCROLL));
        qItem(q, "window", "brightness", "Window", "Left button sets brightness and contrast (W). The right button always does.", e -> selectTool(DeskView.T_WL));
        qItem(q, "pan", "move", "Pan", "Left button moves the image (P). The middle button always does.", e -> selectTool(DeskView.T_PAN));
        qItem(q, "zoom", "search", "Zoom", "Left button zooms (Z). Ctrl+wheel always does.", e -> selectTool(DeskView.T_ZOOM));
        q.add(sep());
        qItem(q, "presets", "sliders", "Presets", "Window presets", e -> presetsMenu((Component) e.getSource()));
        qItem(q, "play", "play", "Play", "Play the series as a loop (Space)", e -> setLoop(!loop));
        qItem(q, "dsa", "dsa", "DSA", "Digital subtraction angiography: each frame minus a mask frame (Shift+S)", e -> dsaUi.toggle());
        qItem(q, "compare", "compare", "Compare", "Show a prior or later study side by side", e -> compare());
        qItem(q, "layout", "lay4", "Layout", "Number of viewports", e -> layoutMenu((Component) e.getSource()));
        qItem(q, "link", "link", "Link", "Scroll linked viewports together", e -> setLink(!link));
        qItem(q, "align", "align", "Align", "Treat the slices shown now as the same anatomy", e -> alignHere());
        q.add(sep());
        qItem(q, "mpr", "cube", "MPR", "Multiplanar reconstruction: three planes", e -> mpr(activeSeries(), -1, -1, 0));
        qItem(q, "vrt", "orbit", "3D Beta", "3D volume rendering (Beta)", e -> vrt(activeSeries(), null));
        qItem(q, "reset", "reset", "Reset", "Reset zoom, pan, rotation, and windows", e -> resetAll());
        qItem(q, "export", "share", "Export", "Save, copy, or export images", e -> exportMenu((Component) e.getSource()));
        qItem(q, "more", "menu", "More", "More options", e -> moreMenu((Component) e.getSource()));
        bar.add(DeskUi.toolbar(q), BorderLayout.CENTER);
        return bar;
    }

    static JComponent sep() {
        JComponent s = new JComponent() {
            protected void paintComponent(Graphics g) { g.setColor(DeskUi.LINE); g.fillRect(getWidth() / 2, 10, 1, getHeight() - 20); }
        };
        s.setPreferredSize(new Dimension(9, 54));
        return s;
    }

    void qItem(JPanel q, String key, String icon, String label, String tip, ActionListener a) {
        DeskUi.Btn b = DeskUi.tool(label, icon, tip, a);
        quick.put(key, b);
        q.add(b);
    }

    JComponent measureRail() {
        JPanel r = DeskUi.col();
        r.setOpaque(true);
        r.setBackground(DeskUi.BAR);
        r.setBorder(new EmptyBorder(8, 5, 8, 5));
        for (Object[] t : MEASURE_TOOLS) {
            int id = (Integer) t[0];
            DeskUi.Btn b = new DeskUi.Btn(null, (String) t[1], DeskUi.Btn.GHOST, e -> selectTool(id)) {
                public Dimension getPreferredSize() { return new Dimension(40, 40); }
            };
            b.tip((String) t[2]);
            b.setAlignmentX(0.5f);
            toolBtns.put(id, b);
            r.add(b);
            r.add(Box.createVerticalStrut(2));
        }
        JComponent s = new JComponent() { protected void paintComponent(Graphics g) { g.setColor(DeskUi.LINE); g.fillRect(6, getHeight() / 2, getWidth() - 12, 1); } };
        s.setPreferredSize(new Dimension(40, 12));
        s.setMaximumSize(new Dimension(40, 12));
        r.add(s);
        r.add(railBtn("undo", "Undo (Ctrl+Z)", e -> { if (!av().undo()) DeskUi.toast(this, "Nothing to undo on this image."); }));
        keyBtn = railBtn("star", "Mark as key image (K)", e -> toggleKey());
        r.add(keyBtn);
        r.add(railBtn("clearimg", "Clear marks on this image", e -> {
            if (av().annotations().isEmpty()) return;
            if (DeskUi.confirm(this, "Clear marks", "Remove every measurement and annotation on this image? You can undo this.", "Clear")) av().clearSlice();
        }));
        r.add(Box.createVerticalGlue());
        return r;
    }

    DeskUi.Btn railBtn(String icon, String tip, ActionListener a) {
        DeskUi.Btn b = new DeskUi.Btn(null, icon, DeskUi.Btn.GHOST, a) { public Dimension getPreferredSize() { return new Dimension(40, 40); } };
        b.tip(tip);
        b.setAlignmentX(0.5f);
        return b;
    }

    JComponent seriesPanel() {
        strip.setBorder(new EmptyBorder(8, 8, 8, 8));
        JScrollPane sp = DeskUi.scroll(strip);
        sp.getViewport().setBackground(DeskUi.BAR);
        sp.setBackground(DeskUi.BAR);
        sp.setPreferredSize(new Dimension(150, 10));
        sp.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        return sp;
    }

    void buildPort(int k) {
        DeskView v = new DeskView();
        v.listener = this;
        v.showBorder = true;
        v.emptyText = "Choose a series from the list on the left, or from the menu above this viewport.";
        JPanel port = new JPanel(new BorderLayout());
        port.setBackground(Color.BLACK);
        JPanel head = new JPanel(new BorderLayout());
        head.setBackground(new Color(0x111113));
        DeskUi.Btn h = new DeskUi.Btn("Choose series", "chevron", DeskUi.Btn.GHOST, e -> { setActive(k); seriesMenu((Component) e.getSource()); }) {
            public Dimension getPreferredSize() { Dimension d = super.getPreferredSize(); return new Dimension(Math.min(d.width, 520), 28); }
        };
        h.setFont(DeskUi.font(13f, Font.BOLD));
        h.tip("Choose the series shown here");
        headers[k] = h;
        JPanel hl = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        hl.setOpaque(false);
        hl.add(h);
        head.add(hl, BorderLayout.WEST);
        DeskUi.Btn max = new DeskUi.Btn(null, "maximize", DeskUi.Btn.GHOST, e -> toggleMaximize(k)) { public Dimension getPreferredSize() { return new Dimension(30, 28); } };
        max.tip("Show only this viewport, or all of them again (double-click the header)");
        head.add(max, BorderLayout.EAST);
        head.addMouseListener(new MouseAdapter() { public void mouseClicked(MouseEvent e) { setActive(k); if (e.getClickCount() == 2) toggleMaximize(k); } });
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

    /** A series thumbnail in the left panel: click shows it in the active viewport, right-click for options. */
    final class Thumb extends JComponent {
        final Library.Series se;
        boolean hover;
        Thumb(Library.Series se) {
            this.se = se;
            setToolTipText("<html>" + DeskUi.esc(se.label()) + "<br>" + se.modality + ", " + se.slices().size() + " images<br>Click: show in the selected viewport. Right-click: more.</html>");
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                public void mouseExited(MouseEvent e) { hover = false; repaint(); }
                public void mousePressed(MouseEvent e) { if (e.isPopupTrigger()) seriesOptions(se, e); }
                public void mouseReleased(MouseEvent e) {
                    if (e.isPopupTrigger()) seriesOptions(se, e);
                    else if (SwingUtilities.isLeftMouseButton(e)) load(active, se);
                }
            });
        }
        public Dimension getPreferredSize() { return new Dimension(128, 150); }
        public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, 150); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.translate(Math.max(0, (getWidth() - 128) / 2), 0);
            DeskUi.aa(g);
            boolean sel = activeSeries() == se;
            int s = 124;
            g.setColor(Color.BLACK);
            g.fill(new RoundRectangle2D.Float(2, 2, s, s, 10, 10));
            Object th = Library.thumbnail(se, () -> SwingUtilities.invokeLater(this::repaint));
            if (th instanceof BufferedImage) {
                BufferedImage b = (BufferedImage) th;
                double sc = Math.min((s - 6) / (double) b.getWidth(), (s - 6) / (double) b.getHeight());
                int dw = (int) (b.getWidth() * sc), dh = (int) (b.getHeight() * sc);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(b, 2 + (s - dw) / 2, 2 + (s - dh) / 2, dw, dh, null);
            }
            g.setStroke(new BasicStroke(sel ? 3 : 1));
            g.setColor(sel ? DeskUi.ACCENT : hover ? DeskUi.SUB : DeskUi.LINE);
            g.draw(new RoundRectangle2D.Float(2, 2, s, s, 10, 10));
            String n = String.valueOf(se.slices().size());
            g.setFont(DeskUi.font(12, Font.BOLD));
            FontMetrics fm = g.getFontMetrics();
            int bw = fm.stringWidth(n) + 12;
            g.setColor(new Color(0xDD303033, true));
            g.fill(new RoundRectangle2D.Float(s - bw - 2, s - 20, bw, 18, 6, 6));
            g.setColor(DeskUi.TEXT);
            g.drawString(n, s - bw + 4, s - 20 + (18 - fm.getHeight()) / 2 + fm.getAscent());
            g.setFont(DeskUi.font(12, Font.PLAIN));
            g.setColor(sel ? DeskUi.TEXT : DeskUi.SUB);
            g.drawString(DeskLibrary.clip(se.number + "  " + (se.desc.isEmpty() ? se.modality : se.desc), g.getFontMetrics(), s), 4, s + 18);
            g.dispose();
        }
    }

    void keys(JComponent root) {
        int mod = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), () -> av().setIndex(av().index - 1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), () -> av().setIndex(av().index + 1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, 0), () -> av().setIndex(av().index - 10));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, 0), () -> av().setIndex(av().index + 10));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_HOME, 0), () -> av().setIndex(0));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_END, 0), () -> av().setIndex(av().count() - 1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), () -> nextSeries(-1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), () -> nextSeries(1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), () -> setLoop(!loop));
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
                {'E', DeskView.T_ELLIPSE}, {'R', DeskView.T_RECT}, {'V', DeskView.T_PROBE}, {'N', DeskView.T_ARROW}, {'X', DeskView.T_ERASE}};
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
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.SHIFT_DOWN_MASK), () -> { DeskView d = av(); d.rot = (d.rot + 90) % 360; d.repaint(); });
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_H, InputEvent.SHIFT_DOWN_MASK), () -> { DeskView d = av(); d.flipH = !d.flipH; d.repaint(); });
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_V, InputEvent.SHIFT_DOWN_MASK), () -> { DeskView d = av(); d.flipV = !d.flipV; d.repaint(); });
        bind(root, key('0'), () -> { av().defaultWindow(); markWl(av()); buildPresetRow(); });
        for (int i = 1; i <= 9; i++) {
            int k = i;
            bind(root, key((char) ('0' + i)), () -> {
                List<Windows.Preset> l = presetsHere();
                if (k - 1 < l.size()) { Windows.Preset p = l.get(k - 1); av().setWindow(p.level, p.width); markWl(av()); buildPresetRow(); }
            });
        }
        for (int i = 0; i < 4; i++) { int k = i; bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, mod), () -> { if (k < visibleCount()) setActive(k); }); }
    }

    static KeyStroke key(char c) { return KeyStroke.getKeyStroke(KeyEvent.getExtendedKeyCodeForChar(c), 0); }

    void bind(JComponent c, KeyStroke ks, Runnable r) {
        String id = "k" + ks;
        c.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(ks, id);
        c.getActionMap().put(id, new AbstractAction() { public void actionPerformed(ActionEvent e) { r.run(); } });
    }

    // ---------------- state ----------------
    DeskView av() { return views[active]; }
    int visibleCount() { return LAYOUTS[layout][0] * LAYOUTS[layout][1]; }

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
        updateHeaders();
        strip.repaint();
        if (link) syncFrom(views[active]);
        updateRefs();
        if (k == active) { buildPresetRow(); dsaUi.rebuild(); updateQuick(); }
    }

    /** Called when series were added to this study (for example a saved MPR reformat). */
    void seriesChanged() {
        seriesList.clear();
        for (Library.Series se : study.series) if (!se.slices().isEmpty()) seriesList.add(se);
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
        for (int k = 0; k < 4; k++) {
            Library.Series se = seriesOf(views[k]);
            String t = views[k].prov == null ? "Choose series" : views[k].prov.seriesName();
            boolean other = se != null && se.study != study;
            if (other) t += "  ·  " + Library.fmtDateLong(se.study.date);
            if (se != null) t = se.number + "  " + t;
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
    }

    void applyLayout(int l) {
        layout = l;
        maximized = -1;
        int rows = LAYOUTS[l][0], cols = LAYOUTS[l][1], n = rows * cols;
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
    }

    void layoutGrid() {
        grid.removeAll();
        if (maximized >= 0) {
            grid.setLayout(new GridLayout(1, 1, 4, 4));
            grid.add(ports[maximized]);
        } else {
            int rows = LAYOUTS[layout][0], cols = LAYOUTS[layout][1];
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
    }

    void setActive(int i) {
        active = i;
        for (int k = 0; k < 4; k++) { views[k].active = k == i && visibleCount() > 1; views[k].repaint(); }
        onSelection(views[i], views[i].selected);
        strip.repaint();
        updateKey();
        buildPresetRow();
        dsaUi.rebuild();
        updateQuick();
    }

    void selectTool(int t) {
        tool = t;
        for (Map.Entry<Integer, DeskUi.Btn> e : toolBtns.entrySet()) e.getValue().setOn(e.getKey() == t);
        for (DeskView v : views) v.setTool(t);
        updateQuick();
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
            else { selBar.setVisible(true); selText.setText(v.describe(a)); labelBtn.setVisible(a.type == DeskView.T_ARROW); }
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
        String t = DeskUi.input(this, "Arrow label", null, a.text);
        if (t != null) v.setLabel(a, t);
    }

    void setFps(int f) {
        fps = Math.max(1, Math.min(60, f));
        DeskActions.prefs().edit().putInt("fps", fps).apply();
        cine.setDelay(1000 / fps);
    }

    void setLoop(boolean on) {
        loop = on;
        if (on) { cine.setDelay(delay(av())); cine.setInitialDelay(delay(av())); cine.start(); } else cine.stop();
        updateQuick();
    }

    void step() {
        DeskView v = av();
        if (v.count() > 1) v.setIndex((v.index + 1) % v.count());
        cine.setDelay(delay(v));
    }

    /** How long the frame shown now stays: its recorded time (variable frame rates included), or the chosen speed. */
    int delay(DeskView v) {
        if (recordedSpeed && v.prov != null) {
            double ms = Dsa.frameDelay(v.prov, v.index);
            if (ms > 0) return (int) Math.max(5, Math.min(5000, Math.round(ms)));
        }
        return 1000 / Math.max(1, fps);
    }

    void setLink(boolean on) { link = on; if (on) syncFrom(av()); updateQuick(); }

    // ---------------- DeskView.Listener ----------------
    public void onActivated(DeskView v) { for (int k = 0; k < 4; k++) if (views[k] == v && k != active) setActive(k); }

    public void onIndexChanged(DeskView v) {
        if (v == av()) {
            Library.Series se = seriesOf(v);
            if (se != null) Library.prefetch(se.slices(), v.index, v.scrollDir);
            updateKey();
            dsaUi.indexChanged();
            if (link && !syncing) syncFrom(v);
        }
        if (!syncing) updateRefs();
    }

    public void onWindowChanged(DeskView v) { markWl(v); }
    public void onImageReady(DeskView v) { updateRefs(); if (v == av()) buildPresetRow(); }
    public void onInteractionEnd(DeskView v) { if (v == av()) buildPresetRow(); }
    public void onImageTap(DeskView v, float x, float y) { }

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
                String key = "recognized_" + study.uid;
                if (!StudyType.GENERAL.equals(type) && !DeskActions.prefs().getBoolean(key, false)) {
                    DeskActions.prefs().edit().putBoolean(key, true).apply();
                    DeskUi.toast(this, "Recognized: " + profile.title + ". Click Smart in the toolbar for tools suited to it.");
                }
            });
        });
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
        if (se != null && "CT".equals(se.modality)) for (String n : Windows.forType(studyType)) { Windows.Preset p = Windows.get(n); if (p != null) l.add(p); }
        return l;
    }

    void buildPresetRow() {
        presetRow.removeAll();
        DeskView v = av();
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
            b.tip(p.label() + "   (key " + i++ + ")");
            presetRow.add(b);
        }
        presetRow.add(DeskUi.chip("Default", false, e -> { av().defaultWindow(); markWl(av()); buildPresetRow(); }).tip("The window stored in the file (key 0)"));
        presetRow.add(DeskUi.chip("Full range", false, e -> { av().autoWindow(); markWl(av()); buildPresetRow(); }).tip("Show every pixel value"));
        if (ct) presetRow.add(DeskUi.chip("More…", false, e -> presetsMenu((Component) e.getSource())));
        presetRow.revalidate();
        presetRow.repaint();
    }

    void fillPresets(JComponent menu) {
        menu.add(DeskLibrary.item("Default (from the file)", (KeyStroke) null, e -> { av().defaultWindow(); markWl(av()); buildPresetRow(); }));
        menu.add(DeskLibrary.item("Full range", (KeyStroke) null, e -> { av().autoWindow(); markWl(av()); buildPresetRow(); }));
        if (menu instanceof JMenu) ((JMenu) menu).addSeparator(); else ((JPopupMenu) menu).addSeparator();
        for (Windows.Preset p : Windows.ALL)
            menu.add(DeskLibrary.item(p.label(), (KeyStroke) null, e -> { av().setWindow(p.level, p.width); markWl(av()); buildPresetRow(); }));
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
        double[] sp = src.prov.position(src.index), so = src.prov.orientation(src.index);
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
            } else target = Math.round(src.index * (o.count() - 1) / (float) Math.max(1, src.count() - 1));
            if (target >= 0 && target != o.index) o.setIndex(target);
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
        double[] sp = src.prov.position(src.index);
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
        for (int k = 0; k < 4; k++) {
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
        quick.get("zoom").setOn(tool == DeskView.T_ZOOM);
        quick.get("play").setOn(loop);
        quick.get("play").setIcon(loop ? "pause" : "play");
        quick.get("play").setText(loop ? "Pause" : "Play");
        boolean multi = visibleCount() > 1;
        quick.get("link").setVisible(multi);
        quick.get("align").setVisible(multi);
        quick.get("link").setOn(link);
        DeskView a = av();
        quick.get("dsa").setVisible(a.prov != null && Dsa.applicable(DeskDsa.base(a)));
        quick.get("dsa").setOn(DeskDsa.on(a));
    }

    void layoutMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        for (int i = 0; i < LAYOUTS.length; i++) {
            int k = i;
            JMenuItem it = DeskLibrary.item(LAYOUT_NAMES[i], LAYOUT_ICONS[i], e -> applyLayout(k));
            if (i == layout) it.setFont(it.getFont().deriveFont(Font.BOLD));
            m.add(it);
        }
        m.show(anchor, 0, anchor.getHeight());
    }

    void moreMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Quick tools for this study", "smart", e -> showSmart()));
        m.add(DeskLibrary.item("Study quality", "quality", e -> DeskActions.showQuality(this, activeSeries())));
        m.add(DeskLibrary.item("Study details", "info", e -> DeskActions.studyInfo(this, study, teacher)));
        m.addSeparator();
        m.add(check("Link viewports", link, b -> setLink(b)));
        m.add(check("Cross-reference lines", crossRefs, b -> { crossRefs = b; updateRefs(); }));
        m.add(check("Annotations", showAnn, b -> { showAnn = b; for (DeskView d : views) { d.showAnnotations = b; d.repaint(); } }));
        m.add(check("Measurements", showMeas, b -> { showMeas = b; for (DeskView d : views) { d.showMeasures = b; d.repaint(); } }));
        m.add(check("Patient and study text on images", views[0].cornerInfo, b -> { for (DeskView d : views) { d.cornerInfo = b; d.repaint(); } }));
        m.add(check("Teacher mode (hide patient details)", teacher, b -> {
            teacher = b;
            DeskActions.prefs().edit().putBoolean("teacher", b).apply();
            updateTitle();
            if (b) DeskUi.toast(this, "Teacher mode hides the patient's name and IDs on screen and in exports.");
        }));
        JMenu sp = DeskLibrary.menu("Loop speed: " + fps + " fps");
        sp.setIcon(DeskUi.icon("speed", 18, DeskUi.TEXT));
        sp.setIconTextGap(10);
        boolean timed = av().prov != null && Dsa.timed(av().prov);
        if (timed) {
            sp.add(check("Recorded speed (from the file)", recordedSpeed, b -> { recordedSpeed = b; DeskActions.prefs().edit().putBoolean("cine_recorded", b).apply(); }));
            sp.addSeparator();
        }
        for (int f : new int[]{2, 5, 10, 15, 20, 24, 30, 45, 60})
            sp.add(DeskLibrary.item(f + " fps", (KeyStroke) null, e -> { setFps(f); if (timed && recordedSpeed) { recordedSpeed = false; DeskActions.prefs().edit().putBoolean("cine_recorded", false).apply(); } }));
        m.add(sp);
        m.addSeparator();
        m.add(DeskLibrary.item("Align linked viewports here", "align", e -> alignHere()));
        m.add(DeskLibrary.item("MPR (3 planes)", "cube", e -> mpr(activeSeries(), -1, -1, 0)));
        m.add(DeskLibrary.item("3D VRT (Beta): tissues, cuts, sessions", "orbit", e -> vrt(activeSeries(), null)));
        m.add(DeskLibrary.item("DICOM tags", "tags", e -> tags()));
        m.add(DeskLibrary.item("Guide to every tool", "book", e -> DeskGuide.open(this)));
        m.add(DeskLibrary.item("Keyboard and mouse", "help", e -> DeskGuide.shortcuts(this)));
        m.show(anchor, anchor.getWidth() - m.getPreferredSize().width, anchor.getHeight());
    }

    static JCheckBoxMenuItem check(String t, boolean on, java.util.function.Consumer<Boolean> a) {
        JCheckBoxMenuItem i = new JCheckBoxMenuItem(t, on);
        i.addActionListener(e -> a.accept(i.isSelected()));
        return i;
    }

    void resetAll() {
        for (int k = 0; k < 4; k++) {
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
                {"layers", "Mouse wheel scrolls through images. Shift+wheel jumps 5 at a time. Drag along the right edge to jump anywhere."},
                {"brightness", "Right-drag sets brightness and contrast anywhere: sideways for contrast, up or down for brightness. Your setting is remembered."},
                {"move", "Middle-drag pans, Ctrl+wheel zooms at the pointer, double-click fits the image."},
                {"ruler", "Measuring tools are on the right. Click a tool, then drag on the image. Esc cancels."},
                {"sliders", "Window presets are along the bottom; keys 1 to 9 choose them, 0 resets."},
                {"compare", "Compare shows a prior study side by side, scrolling together."},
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
        DeskUi.dialog(this, "Quick tips", c, "Got it");
        DeskActions.prefs().edit().putBoolean("desk_viewer_tips", true).apply();
    }

    // ---------------- cross-references ----------------
    void updateRefs() {
        int n = maximized >= 0 ? 1 : visibleCount();
        for (int k = 0; k < 4; k++) {
            DeskView t = views[k];
            t.refLines.clear();
            if (!crossRefs || n < 2 || k >= n || t.prov == null || t.img == null) { t.repaint(); continue; }
            double[] tp = t.prov.position(t.index), to = t.prov.orientation(t.index);
            String fr = t.prov.frameOfRef();
            double cs = t.img.colSp, rs = t.img.rowSp;
            if (tp == null || to == null || fr == null || cs <= 0 || rs <= 0) { t.repaint(); continue; }
            for (int j = 0; j < n; j++) {
                DeskView o = views[j];
                if (j == k || o.prov == null || o.count() == 0 || !fr.equals(o.prov.frameOfRef())) continue;
                double[] op = o.prov.position(o.index), oo = o.prov.orientation(o.index);
                if (op == null || oo == null) continue;
                double[] nn = Library.cross(oo);
                double a = cs * (to[0] * nn[0] + to[1] * nn[1] + to[2] * nn[2]);
                double b = rs * (to[3] * nn[0] + to[4] * nn[1] + to[5] * nn[2]);
                double d = (tp[0] - op[0]) * nn[0] + (tp[1] - op[1]) * nn[1] + (tp[2] - op[2]) * nn[2];
                float[] seg = clip(a, b, d, t.img.w, t.img.h);
                if (seg != null) t.refLines.add(seg);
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
        m.add(DeskLibrary.item("Export anonymized series (ZIP)…", "share", x -> DeskActions.exportAnon(this, DeskActions.fileList(se.images), "series")));
        m.show(e.getComponent(), e.getX(), e.getY());
    }

    void exportMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Copy image", "copy", e -> copyImage()));
        m.add(DeskLibrary.item("Save image as PNG…", "download", e -> saveImage(false)));
        m.add(DeskLibrary.item("Save image as JPEG…", "download", e -> saveImage(true)));
        m.add(DeskLibrary.item("Key images as PDF…", "report", e -> exportPdf()));
        m.addSeparator();
        m.add(DeskLibrary.item("Anonymized series (ZIP)…", "file", e -> { Library.Series se = activeSeries(); if (se != null) DeskActions.exportAnon(this, DeskActions.fileList(se.images), "series"); }));
        m.add(DeskLibrary.item("Study set with measurements…", "export", e -> DeskActions.exportStudySet(this, Collections.singletonList(study), study.desc.isEmpty() ? "Study" : study.desc)));
        m.show(anchor, anchor.getWidth() - m.getPreferredSize().width, anchor.getHeight());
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
