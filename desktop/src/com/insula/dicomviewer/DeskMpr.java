/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Multiplanar reconstruction (desktop port of MprActivity): oblique planes, slabs, curved MPR, 3D, and saving reformats. */
final class DeskMpr extends JFrame implements DeskView.Listener, DeskView.Hook {
    static final String[] NAMES = {"Axial", "Coronal", "Sagittal"};
    static final int LAYOUT_FOUR = 0, LAYOUT_THREE = 1, LAYOUT_ONE = 2;
    static final Color[] COLORS = DeskUi.PLANE;
    static final Color CPR_COLOR = new Color(0x4DD0E1);
    static final int MAXPX = 512, CPR_PAGES = 41;
    static final String[] MODES = {"Thin", "MIP", "MinIP", "Average"};
    static final String[] R3 = {"MIP", "Bone", "Soft tissue", "Vessels"};
    static final double[] MM = {2, 5, 10, 20, 40, 80};
    static final ExecutorService RENDER = Executors.newSingleThreadExecutor(Library.daemon("insula-render"));

    final Library.Series series;
    Volume vol;
    final double[][] U = new double[3][], V = new double[3][];
    double[] C;
    int slabMode = Volume.THIN, layout = 0, active = 0, maximized = -1, tool = DeskView.T_CROSS, r3mode = 0;
    double slabMm = 10, yaw = 0, pitch = 0;
    boolean linkWindow = true, updating, fourthIsCpr, interactive, linkPlanes = true;
    final DeskView[] views = new DeskView[4];
    final JPanel[] ports = new JPanel[4];
    final DeskUi.Btn[] headers = new DeskUi.Btn[4];
    final PlaneProv[] provs = new PlaneProv[3];
    Prov3D prov3d;
    CprProv cpr;
    final List<double[]> curvePts = new ArrayList<>();
    int curveView = -1;
    final JPanel grid = new JPanel();
    final Map<Integer, DeskUi.Btn> toolBtns = new HashMap<>();
    final Map<String, DeskUi.Btn> modeBtns = new LinkedHashMap<>(), layoutBtns = new HashMap<>();
    final JComboBox<String> thickBox = new JComboBox<>(), r3Box = new JComboBox<>(R3);
    final JPanel presetRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    final JPanel selBar = new JPanel(new BorderLayout(10, 0));
    final JLabel selText = DeskUi.label("", 14, DeskUi.TEXT);
    DeskUi.Btn linkBtn;
    int dragMode, grabPlane = -1;
    double lastAng;
    float lastSx, lastSy, downSx, downSy;
    volatile boolean rBusy, rDirty, rFast;
    RawImage r3img;
    final javax.swing.Timer full3d = new javax.swing.Timer(350, e -> render3D(false));

    static void open(Component parent, Library.Series se, int plane, int slabMode, double slabMm) {
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Building volume…");
        pd.setVisible(true);
        DeskActions.bg(() -> {
            Volume v = null;
            String err = null;
            try { v = Volume.shared(se, (d, t, m) -> pd.setMessage("Building volume… " + (d * 100 / Math.max(1, t)) + "%")); }
            catch (OutOfMemoryError e) { Library.clearCache(); err = "Not enough memory to build this volume. Close other windows, or start Insula with more memory."; }
            catch (Exception e) { err = DeskUi.friendly(e); }
            Volume fv = v;
            String fe = err;
            DeskActions.ui(() -> {
                pd.close();
                if (fe != null) { DeskUi.info(parent, "MPR", fe); return; }
                DeskMpr m = new DeskMpr(se, fv, plane, slabMode, slabMm);
                m.setVisible(true);
                m.afterShow();
            });
        });
    }

    DeskMpr(Library.Series se, Volume vol, int plane, int sm, double smm) {
        super("MPR: " + se.label());
        series = se;
        this.vol = vol;
        setIconImages(DeskMain.icons());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        full3d.setRepeats(false);
        resetFrames();
        C = vol.center.clone();
        for (int k = 0; k < 3; k++) provs[k] = new PlaneProv(k);
        prov3d = new Prov3D();
        linkPlanes = DeskActions.prefs().getBoolean("mpr_link_planes", true);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(DeskUi.BG);
        root.add(topBar(), BorderLayout.NORTH);
        grid.setBackground(DeskUi.BG);
        grid.setBorder(new EmptyBorder(4, 4, 4, 4));
        root.add(grid, BorderLayout.CENTER);
        root.add(rail(), BorderLayout.EAST);
        JPanel south = DeskUi.col();
        south.setOpaque(true);
        south.setBackground(DeskUi.BAR);
        selBar.setBackground(DeskUi.CARD);
        selBar.setBorder(new EmptyBorder(4, 16, 4, 8));
        selBar.add(selText, BorderLayout.CENTER);
        JPanel sb = DeskUi.row(2);
        sb.add(DeskUi.ghost("copy", "Duplicate", e -> av().duplicateSelected()));
        sb.add(DeskUi.ghost("trash", "Delete", e -> av().deleteSelected()));
        sb.add(DeskUi.ghost("close", "Deselect", e -> { av().selected = null; av().notifySel(); av().repaint(); }));
        selBar.add(sb, BorderLayout.EAST);
        selBar.setVisible(false);
        south.add(selBar);
        presetRow.setOpaque(false);
        presetRow.setBorder(new EmptyBorder(7, 10, 7, 10));
        south.add(presetRow);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        for (int k = 0; k < 4; k++) buildPort(k);
        keys(root);

        for (int k = 0; k < 3; k++) views[k].setProvider(provs[k], provs[k].indexFor(C));
        views[3].setProvider(prov3d, 0);
        views[3].wlOnRgb = true;
        int lay = DeskActions.prefs().getInt("mpr_layout", LAYOUT_THREE);
        if (plane >= 0 && plane < 3) { active = plane; maximized = plane; }
        int style = DeskActions.prefs().getInt("mpr_3d_style", 0);
        if (style > 0 && style < R3.length) { r3Box.setSelectedIndex(style); r3mode = style; }
        if (sm > 0) { slabMode = sm; slabMm = smm; }
        updateSlabButtons();
        applyLayout(lay);
        selectTool(DeskView.T_CROSS);
        setActive(plane >= 0 && plane < 3 ? plane : 0);

        Rectangle b = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1440, b.width - 40), Math.min(940, b.height - 40));
        setMinimumSize(new Dimension(900, 620));
        setLocationRelativeTo(null);
        if (b.width < 1600) setExtendedState(MAXIMIZED_BOTH);
        addWindowListener(new WindowAdapter() { public void windowClosed(WindowEvent e) { DeskMpr.this.vol = null; r3img = null; restPlanes.stop(); java.util.Arrays.fill(provs, null); } });
    }

    void afterShow() {
        if (style3() > 0) set3DMode(r3mode);
        refreshPlanes();
        render3D(false);
        buildPresetRow();
        if (vol.downsample > 1) DeskUi.toast(this, "Large series: reconstructed at 1/" + vol.downsample + " in-plane resolution to fit in memory.");
        if (vol.spacingNote != null) DeskUi.toast(this, vol.spacingNote + (vol.bigGap ? " Where slices are missing the picture is filled in from their neighbours: don't measure there." : ""));
        if (!DeskActions.prefs().getBoolean("desk_mpr_hint", false)) {
            DeskActions.prefs().edit().putBoolean("desk_mpr_hint", true).apply();
            SwingUtilities.invokeLater(this::help);
        }
    }

    int style3() { return r3Box.getSelectedIndex(); }

    // ---------------- construction ----------------
    JComponent topBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setBackground(DeskUi.BAR);
        bar.setBorder(new EmptyBorder(6, 14, 6, 8));
        JPanel tc = DeskUi.col();
        tc.add(DeskUi.title("MPR", 16));
        tc.add(DeskUi.label(series.label() + "   " + vol.nx + "×" + vol.ny + "×" + vol.nz, 12.5f, DeskUi.SUB));
        bar.add(tc, BorderLayout.WEST);
        JPanel q = DeskUi.row(2);
        tool(q, DeskView.T_CROSS, "tri", "Tri", "Triangulation crosshair (T): click or drag to put the same point in every plane; drag a line near its dot to tilt planes");
        tool(q, DeskView.T_SCROLL, "layers", "Scroll", "Left button pages through a plane");
        tool(q, DeskView.T_WL, "brightness", "Window", "Left button sets brightness and contrast (the right button always does)");
        tool(q, DeskView.T_PAN, "hand", "Pan", "Left button moves the image (the middle button always does)");
        tool(q, DeskView.T_CURVE, "curve", "Curve", "Click points along a structure for a curved MPR");
        q.add(DeskViewer.sep());
        String[][] lays = {{"lay4", "Four", "Four views with 3D"}, {"lay3v", "Three", "Three planes, axial on top"}, {"lay1", "Single", "Only the selected view"}};
        for (int i = 0; i < 3; i++) {
            int k = i;
            DeskUi.Btn b = DeskUi.tool(lays[i][1], lays[i][0], lays[i][2], e -> { maximized = -1; applyLayout(k); });
            layoutBtns.put(String.valueOf(i), b);
            q.add(b);
        }
        q.add(DeskViewer.sep());
        JPanel slab = DeskUi.col();
        JPanel modes = DeskUi.row(4);
        for (int i = 0; i < 4; i++) {
            int k = i;
            DeskUi.Btn b = DeskUi.chip(MODES[i], i == 0, e -> { slabMode = k; updateSlabButtons(); refreshPlanes(); });
            b.tip(i == 0 ? "Thin slices" : i == 1 ? "Maximum intensity: vessels, nodules" : i == 2 ? "Minimum intensity: airways" : "Average: smooths noise");
            modeBtns.put(MODES[i], b);
            modes.add(b);
        }
        for (double m : MM) thickBox.addItem((int) m + " mm");
        thickBox.setSelectedIndex(2);
        thickBox.setToolTipText("Slab thickness");
        thickBox.addActionListener(e -> {
            if (updating) return;
            slabMm = MM[thickBox.getSelectedIndex()];
            if (slabMode == Volume.THIN) slabMode = Volume.MIP;
            updateSlabButtons();
            refreshPlanes();
        });
        modes.add(thickBox);
        slab.add(DeskUi.label("Slab", 11.5f, DeskUi.SUB));
        slab.add(modes);
        q.add(slab);
        q.add(DeskViewer.sep());
        JPanel r3 = DeskUi.col();
        r3.add(DeskUi.label("3D view", 11.5f, DeskUi.SUB));
        r3Box.setToolTipText("What the 3D view shows");
        r3Box.addActionListener(e -> set3DMode(r3Box.getSelectedIndex()));
        r3.add(r3Box);
        q.add(r3);
        q.add(DeskViewer.sep());
        linkBtn = DeskUi.tool("Link", linkPlanes ? "link" : "unlink", "Link planes: tilt both other planes together, or only the one you drag", e -> setLinkPlanes(!linkPlanes));
        linkBtn.setOn(linkPlanes);
        q.add(linkBtn);
        q.add(DeskUi.tool("Reset", "reset", "Reset planes to axial, coronal, and sagittal", e -> { resetOrientation(); DeskUi.toast(this, "Planes reset."); }));
        q.add(DeskUi.tool("Save", "save", "Save planes as a new series in this study", e -> saveSeriesDialog()));
        q.add(new DeskViewer.Split("Export", "share", null, c -> { exportMenu(c); return null; }).tip("Save or copy this view"));
        q.add(new DeskViewer.Split("More", "menu", null, c -> { moreMenu(c); return null; }).tip("More options"));
        bar.add(DeskUi.toolbar(q), BorderLayout.CENTER);
        return bar;
    }

    void tool(JPanel q, int t, String icon, String label, String tip) {
        DeskUi.Btn b = DeskUi.tool(label, icon, tip, e -> selectTool(t));
        toolBtns.put(t, b);
        q.add(b);
    }

    JComponent rail() {
        JPanel r = DeskUi.col();
        r.setOpaque(true);
        r.setBackground(DeskUi.BAR);
        r.setBorder(new EmptyBorder(8, 5, 8, 5));
        for (Object[] t : DeskViewer.MEASURE_TOOLS) {
            int id = (Integer) t[0];
            DeskUi.Btn b = new DeskUi.Btn(null, (String) t[1], DeskUi.Btn.GHOST, e -> selectTool(id)) { public Dimension getPreferredSize() { return new Dimension(40, 40); } };
            b.tip(((String) t[2]).replaceAll(" \\(.\\)$", ""));
            b.setAlignmentX(0.5f);
            toolBtns.put(id, b);
            r.add(b);
            r.add(Box.createVerticalStrut(2));
        }
        DeskUi.Btn u = new DeskUi.Btn(null, "undo", DeskUi.Btn.GHOST, e -> { if (!av().undo()) DeskUi.toast(this, "Nothing to undo on this image."); }) { public Dimension getPreferredSize() { return new Dimension(40, 40); } };
        u.tip("Undo (Ctrl+Z)");
        u.setAlignmentX(0.5f);
        r.add(Box.createVerticalStrut(8));
        r.add(u);
        r.add(Box.createVerticalGlue());
        return r;
    }

    void buildPort(int k) {
        DeskView v = new DeskView();
        v.listener = this;
        v.hook = this;
        v.showBorder = true;
        v.accent = COLORS[k];
        v.cornerInfo = false;
        JPanel port = new JPanel(new BorderLayout());
        port.setBackground(Color.BLACK);
        JPanel head = new JPanel(new BorderLayout());
        head.setBackground(DeskUi.HEAD);
        DeskUi.Btn h = new DeskUi.Btn(k < 3 ? NAMES[k] : "3D", "chevron", DeskUi.Btn.GHOST, e -> { setActive(k); portMenu(k, (Component) e.getSource()); });
        h.setFont(DeskUi.font(13f, Font.BOLD));
        h.setForeground(COLORS[k]);
        h.iconColor = COLORS[k];
        headers[k] = h;
        JPanel hl = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        hl.setOpaque(false);
        hl.add(h);
        head.add(hl, BorderLayout.WEST);
        DeskUi.Btn max = new DeskUi.Btn(null, "maximize", DeskUi.Btn.GHOST, e -> { setActive(k); maximize(maximized == k ? -1 : k); }) { public Dimension getPreferredSize() { return new Dimension(30, 28); } };
        max.tip("Maximize this view, or show all again");
        head.add(max, BorderLayout.EAST);
        head.addMouseListener(new MouseAdapter() { public void mouseClicked(MouseEvent e) { setActive(k); if (e.getClickCount() == 2) maximize(maximized == k ? -1 : k); } });
        port.add(head, BorderLayout.NORTH);
        port.add(v, BorderLayout.CENTER);
        views[k] = v;
        ports[k] = port;
    }

    void keys(JComponent root) {
        int mod = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), () -> av().setIndex(av().target - 1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), () -> av().setIndex(av().target + 1));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, 0), () -> av().setIndex(av().target - 10));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, 0), () -> av().setIndex(av().target + 10));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), () -> { if (!av().cancel() && tool != DeskView.T_CROSS) selectTool(DeskView.T_CROSS); });
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), () -> av().deleteSelected());
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_Z, mod), () -> av().undo());
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_W, mod), this::dispose);
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0), () -> DeskGuide.open(this));
        Object[][] tools = {{'T', DeskView.T_CROSS}, {'S', DeskView.T_SCROLL}, {'W', DeskView.T_WL}, {'P', DeskView.T_PAN}, {'M', DeskView.T_SELECT},
                {'L', DeskView.T_LENGTH}, {'A', DeskView.T_ANGLE}, {'C', DeskView.T_COBB}, {'D', DeskView.T_PTLINE}, {'B', DeskView.T_ABC},
                {'E', DeskView.T_ELLIPSE}, {'R', DeskView.T_RECT}, {'V', DeskView.T_PROBE}, {'N', DeskView.T_ARROW}, {'X', DeskView.T_ERASE}};
        for (Object[] t : tools) { int id = (Integer) t[1]; bind(root, DeskViewer.key((Character) t[0]), () -> selectTool(id)); }
        bind(root, DeskViewer.key('F'), () -> av().resetView());
        bind(root, DeskViewer.key('I'), () -> { av().invert = !av().invert; av().render(); });
        for (int i = 0; i < 4; i++) { int k = i; bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, mod), () -> setActive(k)); }
    }

    void bind(JComponent c, KeyStroke ks, Runnable r) {
        String id = "k" + ks;
        c.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(ks, id);
        c.getActionMap().put(id, new AbstractAction() { public void actionPerformed(ActionEvent e) { r.run(); } });
    }

    DeskView av() { return views[active]; }

    void resetFrames() {
        U[0] = new double[]{1, 0, 0}; V[0] = new double[]{0, 1, 0};
        U[1] = new double[]{1, 0, 0}; V[1] = new double[]{0, 0, -1};
        U[2] = new double[]{0, 1, 0}; V[2] = new double[]{0, 0, -1};
    }

    double[] N(int k) { return Volume.norm(Volume.cross(U[k], V[k])); }

    void updateSlabButtons() {
        int i = 0;
        for (DeskUi.Btn b : modeBtns.values()) b.setOn(i++ == slabMode);
        updating = true;
        for (int j = 0; j < MM.length; j++) if (MM[j] == slabMm) thickBox.setSelectedIndex(j);
        updating = false;
        thickBox.setEnabled(slabMode != Volume.THIN);
    }

    // ---------------- layout & tools ----------------
    void applyLayout(int l) {
        layout = l;
        for (Map.Entry<String, DeskUi.Btn> e : layoutBtns.entrySet()) e.getValue().setOn(Integer.parseInt(e.getKey()) == l && maximized < 0);
        grid.removeAll();
        if (maximized >= 0 || l == LAYOUT_ONE) {
            grid.setLayout(new GridLayout(1, 1));
            grid.add(ports[maximized >= 0 ? maximized : active]);
        } else if (l == LAYOUT_FOUR) {
            grid.setLayout(new GridLayout(2, 2, 4, 4));
            for (int k : new int[]{0, 2, 1, 3}) grid.add(ports[k]);
        } else {
            grid.setLayout(new GridBagLayout());
            GridBagConstraints c = new GridBagConstraints();
            c.fill = GridBagConstraints.BOTH;
            c.insets = new Insets(2, 2, 2, 2);
            c.gridx = 0; c.gridy = 0; c.gridwidth = 2; c.weightx = 1; c.weighty = 1.25;
            grid.add(ports[0], c);
            c.gridwidth = 1; c.gridy = 1; c.weighty = 1;
            c.gridx = 0; grid.add(ports[1], c);
            c.gridx = 1; grid.add(ports[2], c);
        }
        grid.revalidate();
        grid.repaint();
        SwingUtilities.invokeLater(() -> { for (DeskView v : views) v.repaint(); if (l == LAYOUT_FOUR || maximized == 3) render3D(false); });
    }

    void maximize(int k) { maximized = k; applyLayout(layout); }

    void setActive(int i) {
        active = i;
        for (int k = 0; k < 4; k++) { views[k].active = k == i; views[k].repaint(); }
        onSelection(views[i], views[i].selected);
        if (layout == LAYOUT_ONE && maximized < 0) applyLayout(layout);
    }

    void selectTool(int t) {
        tool = t;
        for (Map.Entry<Integer, DeskUi.Btn> e : toolBtns.entrySet()) e.getValue().setOn(e.getKey() == t);
        for (int k = 0; k < 3; k++) views[k].setTool(t);
        int t4;
        if (fourthIsCpr) t4 = (t == DeskView.T_CROSS || t == DeskView.T_CURVE) ? DeskView.T_SCROLL : t;
        else t4 = (t == DeskView.T_WL || t == DeskView.T_PAN) ? t : DeskView.T_ORBIT;
        views[3].setTool(t4);
        if (t == DeskView.T_CURVE) DeskUi.toast(this, "Click points along the structure on any plane. The curved reformat appears in the fourth view.");
    }

    void portMenu(int k, Component anchor) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item(maximized == k ? "Show all views" : "Maximize this view", "maximize", e -> maximize(maximized == k ? -1 : k)));
        if (k == 3) {
            m.add(DeskLibrary.item("Show 3D view", "cube", e -> setFourth(false)));
            m.add(DeskLibrary.item("Show curved MPR", "curve", e -> {
                if (curvePts.size() < 2) { DeskUi.toast(this, "Draw a curve first: choose Curve and click points on a plane."); selectTool(DeskView.T_CURVE); }
                else setFourth(true);
            }));
            if (maximized != 3 && layout != LAYOUT_FOUR) m.add(DeskLibrary.item("Show four views", "lay4", e -> applyLayout(LAYOUT_FOUR)));
        } else {
            m.add(DeskLibrary.item("Save this plane as a series…", "save", e -> spacingThenSave(k)));
            m.add(DeskLibrary.item("Reset this view's zoom", "reset", e -> views[k].resetView()));
        }
        m.show(anchor, 0, anchor.getHeight());
    }

    void setFourth(boolean cprOn) {
        fourthIsCpr = cprOn;
        if (cprOn) {
            if (cpr == null) cpr = new CprProv();
            views[3].wlOnRgb = false;
            views[3].accent = CPR_COLOR;
            headers[3].setText("Curved MPR");
            headers[3].setForeground(CPR_COLOR);
            views[3].setProvider(cpr, CPR_PAGES / 2);
            views[3].setWindow(views[0].wc, views[0].ww);
            if (layout != LAYOUT_FOUR && maximized < 0) applyLayout(LAYOUT_FOUR);
        } else {
            views[3].accent = COLORS[3];
            headers[3].setText("3D");
            headers[3].setForeground(COLORS[3]);
            views[3].wlOnRgb = true;
            views[3].setProvider(prov3d, 0);
            render3D(false);
        }
        selectTool(tool);
    }

    // ---------------- plane math ----------------
    void refreshPlanes() {
        updating = true;
        for (int k = 0; k < 3; k++) views[k].setIndex(provs[k].indexFor(C));
        if (fourthIsCpr) views[3].refresh();
        updating = false;
        updateCross();
    }

    /** Paging with the wheel or keys: full pictures once it pauses. */
    final javax.swing.Timer restPlanes = new javax.swing.Timer(120, e -> fullPlanes());
    { restPlanes.setRepeats(false); }

    /** Replaces the quick pictures drawn during a move by full ones, made in the background so the window stays free. */
    void fullPlanes() {
        for (int k = 0; k < 3; k++) {
            if (provs[k] == null || !provs[k].live.rough()) continue;
            LivePlane l = provs[k].live;
            DeskView v = views[k];
            RawImage rough = l.image();
            java.util.concurrent.Callable<RawImage> job = l.full();
            RENDER.submit(() -> {
                if (l.image() != rough) return;   // moved again before its turn came
                RawImage full;
                try { full = job.call(); } catch (Throwable t) { return; }
                DeskActions.ui(() -> { if (l.improve(rough, full)) v.improve(rough, full); });
            });
        }
    }

    /** Before a view is exported: waits for its full picture. */
    void finishPlanes() {
        for (int k = 0; k < 3; k++) {
            LivePlane l = provs[k].live;
            if (!l.rough()) continue;
            RawImage rough = l.image();
            try { RawImage full = l.full().call(); if (l.improve(rough, full)) { views[k].improve(rough, full); views[k].doRender(); } } catch (Exception ignored) { }
        }
    }

    void updateCross() {
        for (int k = 0; k < 3; k++) {
            DeskView v = views[k];
            v.crossLines.clear();
            v.curve = null;
            if (v.img == null) { v.repaint(); continue; }
            Volume.Plane pl = provs[k].plane(v.index);
            double[] nk = N(k);
            float cx = (float) (Volume.dot(Volume.sub(C, pl.origin), pl.u) / pl.s + 0.5), cy = (float) (Volume.dot(Volume.sub(C, pl.origin), pl.v) / pl.s + 0.5);
            for (int j = 0; j < 3; j++) {
                if (j == k) continue;
                double[] dir = Volume.cross(nk, N(j));
                double dx = Volume.dot(dir, pl.u), dy = Volume.dot(dir, pl.v), L = Math.hypot(dx, dy);
                if (L < 1e-6) continue;
                DeskView.CrossLine l = new DeskView.CrossLine();
                l.x = cx; l.y = cy; l.dx = (float) (dx / L); l.dy = (float) (dy / L);
                l.color = COLORS[j];
                l.plane = j;
                l.slabHalf = slabMode == Volume.THIN ? 0 : (float) (slabMm / 2 / pl.s);
                v.crossLines.add(l);
            }
            if (!curvePts.isEmpty() && curveView == k) {
                float[] q = new float[curvePts.size() * 2];
                for (int i = 0; i < curvePts.size(); i++) {
                    double[] d = Volume.sub(curvePts.get(i), pl.origin);
                    q[2 * i] = (float) (Volume.dot(d, pl.u) / pl.s + 0.5);
                    q[2 * i + 1] = (float) (Volume.dot(d, pl.v) / pl.s + 0.5);
                }
                v.curve = q;
            }
            v.repaint();
        }
    }

    double[] patientAt(int k, float ix, float iy) {
        Volume.Plane pl = provs[k].plane(views[k].index);
        return Volume.add(pl.origin, Volume.add(Volume.mul(pl.u, (ix - 0.5) * pl.s), Volume.mul(pl.v, (iy - 0.5) * pl.s)));
    }

    double angleAt(int k, float ix, float iy) {
        Volume.Plane pl = provs[k].plane(views[k].index);
        double[] d = Volume.sub(patientAt(k, ix, iy), C);
        return Math.atan2(Volume.dot(d, pl.v), Volume.dot(d, pl.u));
    }

    // ---------------- pointer ----------------
    public void onHook(DeskView v, int phase, float ix, float iy, float sx, float sy) {
        int k = indexOf(v);
        if (k < 0) return;
        if (k == 3) { orbit(phase, sx, sy); return; }
        if (tool == DeskView.T_CURVE) { curveTouch(k, phase, ix, iy, sx, sy); return; }
        if (phase == 0) {
            interactive = true;
            dragMode = pickMode(v, sx, sy);
            v.setCursor(Cursor.getPredefinedCursor(dragMode == 1 ? Cursor.HAND_CURSOR : Cursor.MOVE_CURSOR));
            if (dragMode == 1) lastAng = angleAt(k, ix, iy);
            else moveCenter(k, ix, iy);
        } else if (phase == 1) {
            if (dragMode == 0) moveCenter(k, ix, iy);
            else {
                double a = angleAt(k, ix, iy);
                double d = a - lastAng;
                if (d > Math.PI) d -= 2 * Math.PI;
                if (d < -Math.PI) d += 2 * Math.PI;
                lastAng = a;
                if (linkPlanes || grabPlane < 0) rotateOthers(k, d);
                else rotatePlane(k, grabPlane, d);
            }
        } else v.setCursor(DeskView.cursorFor(tool));
    }

    int indexOf(DeskView v) { for (int k = 0; k < 4; k++) if (views[k] == v) return k; return -1; }

    int pickMode(DeskView v, float sx, float sy) {
        float[] c = v.crossCenterScreen();
        if (c == null) return 0;
        double dist = Math.hypot(sx - c[0], sy - c[1]);
        if (dist < 40) return 0;
        double best = Double.MAX_VALUE;
        grabPlane = -1;
        for (DeskView.CrossLine l : v.crossLines) {
            float[] a = v.toScreen(l.x, l.y), b = v.toScreen(l.x + l.dx * 10, l.y + l.dy * 10);
            double ux = b[0] - a[0], uy = b[1] - a[1], L = Math.hypot(ux, uy);
            if (L < 1e-6) continue;
            double perp = Math.abs(((sx - a[0]) * uy - (sy - a[1]) * ux) / L);
            if (perp < 14 && perp < best) { best = perp; grabPlane = l.plane; }
        }
        return grabPlane >= 0 ? 1 : 0;
    }

    void moveCenter(int k, float ix, float iy) {
        C = patientAt(k, ix, iy);
        updating = true;
        for (int j = 0; j < 3; j++) if (j != k) views[j].setIndex(provs[j].indexFor(C));
        updating = false;
        updateCross();
    }

    void rotateOthers(int k, double ang) {
        double[] axis = N(k);
        for (int j = 0; j < 3; j++) {
            if (j == k) continue;
            U[j] = Volume.norm(Volume.rot(U[j], axis, ang));
            V[j] = Volume.norm(Volume.rot(V[j], axis, ang));
            views[j].clearAnnotations();
        }
        updating = true;
        for (int j = 0; j < 3; j++) if (j != k) views[j].setIndex(provs[j].indexFor(C));
        updating = false;
        updateHeaders();
        updateCross();
    }

    void rotatePlane(int k, int j, double ang) {
        double[] axis = N(k);
        U[j] = Volume.norm(Volume.rot(U[j], axis, ang));
        V[j] = Volume.norm(Volume.rot(V[j], axis, ang));
        views[j].clearAnnotations();
        updating = true;
        views[j].setIndex(provs[j].indexFor(C));
        updating = false;
        updateHeaders();
        updateCross();
    }

    void setLinkPlanes(boolean on) {
        linkPlanes = on;
        DeskActions.prefs().edit().putBoolean("mpr_link_planes", on).apply();
        linkBtn.setIcon(on ? "link" : "unlink");
        linkBtn.setOn(on);
        DeskUi.toast(this, on ? "Planes linked: tilting one line turns both other planes together." : "Planes unlinked: tilting a line turns only that plane.");
    }

    void resetOrientation() {
        resetFrames();
        C = vol.center.clone();
        yaw = 0; pitch = 0;
        for (int k = 0; k < 4; k++) { views[k].resetView(); views[k].clearAnnotations(); }
        updateHeaders();
        refreshPlanes();
        render3D(false);
    }

    void updateHeaders() {
        double[][] base = {{0, 0, 1}, {0, 1, 0}, {-1, 0, 0}};
        for (int k = 0; k < 3; k++) {
            boolean oblique = Math.abs(Volume.dot(N(k), base[k])) < 0.9995;
            headers[k].setText(NAMES[k] + (oblique ? " (oblique)" : ""));
        }
    }

    void orbit(int phase, float sx, float sy) {
        if (phase == 0) { lastSx = sx; lastSy = sy; downSx = sx; downSy = sy; return; }
        if (phase == 1) {
            yaw += (sx - lastSx) / 140.0;
            pitch = Math.max(-1.45, Math.min(1.45, pitch - (sy - lastSy) / 140.0));
            lastSx = sx; lastSy = sy;
            render3D(true);
        } else render3D(false);
    }

    void curveTouch(int k, int phase, float ix, float iy, float sx, float sy) {
        if (phase == 0) { downSx = sx; downSy = sy; return; }
        if (phase != 2 || Math.hypot(sx - downSx, sy - downSy) > 8) return;
        if (curveView != k) { curvePts.clear(); curveView = k; }
        curvePts.add(patientAt(k, ix, iy));
        updateCross();
        if (curvePts.size() >= 2) {
            if (cpr == null) cpr = new CprProv();
            cpr.up = N(k);
            if (!fourthIsCpr) setFourth(true); else views[3].refresh();
        }
    }

    void clearCurve() {
        curvePts.clear();
        curveView = -1;
        if (fourthIsCpr) setFourth(false);
        updateCross();
    }

    // ---------------- 3D ----------------
    void set3DMode(int m) {
        r3mode = m;
        if (fourthIsCpr) setFourth(false);
        DeskView v = views[3];
        if (m == 0) v.wlSet = false;
        else if (vol.ct) {
            double[][] w = {{0, 0}, {500, 700}, {-200, 600}, {300, 300}};
            v.setWindow(w[m][0], w[m][1]);
        } else v.setWindow(vol.defWc, vol.defWw);
        render3D(false);
    }

    void render3D(boolean fast) {
        if (fourthIsCpr || vol == null) return;
        if (layout != LAYOUT_FOUR && maximized != 3) return;
        rFast = fast;
        if (rBusy) { rDirty = true; return; }
        rBusy = true;
        double y = yaw, p = pitch;
        int mode = r3mode;
        DeskView v = views[3];
        double lo = v.wc - v.ww / 2, hi = v.wc + v.ww / 2;
        int N = fast ? 200 : Math.max(256, Math.min(640, Math.max(v.getWidth(), v.getHeight()) * 3 / 4));
        Volume vv = vol;
        RENDER.submit(() -> {
            RawImage img = null;
            try { img = vv.render3D(y, p, 1.0, N, mode == 0 ? Volume.R_MIP : mode, lo, hi, fast); } catch (Throwable ignored) { }
            RawImage fi = img;
            DeskActions.ui(() -> {
                rBusy = false;
                if (fi != null) {
                    boolean first = r3img == null;
                    r3img = fi;
                    if (!fourthIsCpr) {
                        // A MIP shows the densest structures, so the series' soft-tissue window would turn it white.
                        if (first && mode == 0) { if (vv.ct) views[3].setWindow(350, 1600); else { double[] w = fi.autoWindow(); views[3].setWindow(w[0], w[1]); } }
                        views[3].refresh();
                    }
                }
                if (rDirty) { rDirty = false; render3D(rFast); }
            });
        });
    }

    // ---------------- DeskView.Listener ----------------
    public void onActivated(DeskView v) { int k = indexOf(v); if (k >= 0 && k != active) setActive(k); }

    public void onIndexChanged(DeskView v) {
        int k = indexOf(v);
        if (updating || k < 0 || k > 2 || provs[k] == null) return;
        double t = provs[k].t(v.index);
        double[] n = N(k);
        C = Volume.add(C, Volume.mul(n, t - Volume.dot(C, n)));
        updateCross();
    }

    public void onWindowChanged(DeskView v) {
        int k = indexOf(v);
        if (k == 3 && !fourthIsCpr) {
            if (r3mode != 0) { render3D(true); full3d.restart(); }
            return;
        }
        if (!linkWindow) return;
        for (int j = 0; j < 3; j++) if (views[j] != v) views[j].setWindow(v.wc, v.ww);
        if (fourthIsCpr && k != 3) views[3].setWindow(v.wc, v.ww);
    }

    public void onImageTap(DeskView v, float ix, float iy) { }
    public void onImageReady(DeskView v) { }
    public void onMeasureEdited(DeskView v, Ann a) { if (a != null && a == v.selected && v == av()) selText.setText(v.describe(a)); }

    public void onMeasureDone(DeskView v, Ann a) {
        if (a.type != DeskView.T_ABC) return;
        String s = DeskUi.input(this, "Hematoma volume (ABC/2)", "Count the slices on which the hematoma is visible. Slice spacing here is "
                + String.format(Locale.ROOT, "%.2f mm", vol.minSp) + ", so C = slices x spacing.", "");
        int n;
        try { n = Integer.parseInt(s == null ? "" : s.trim()); } catch (Exception e) { n = 0; }
        if (n <= 0) return;
        a.text = "C=" + String.format(Locale.ROOT, "%.3f", n * vol.minSp / 10);
        v.repaint();
        String vv = Measure.abcVolume(v.img, a);
        if (!vv.isEmpty()) DeskUi.toast(this, vv + ". A volume of 30 mL or more is part of the ICH score.");
    }

    public void onInteractionEnd(DeskView v) {
        int k = indexOf(v);
        buildPresetRow();
        if (k < 0 || k > 2) return;
        interactive = false;
        fullPlanes();
    }

    public void onSelection(DeskView v, Ann a) {
        if (v != av()) return;
        if (a == null) selBar.setVisible(false); else { selBar.setVisible(true); selText.setText(v.describe(a)); }
    }

    public void onArrowCreated(DeskView v, Ann a) {
        if (a.type == DeskView.T_TEXT) {
            String t = DeskUi.input(this, "Text", "The text to show at this point on the image.", "");
            if (t == null || t.isEmpty()) { v.removeAnn(a); a.done = false; v.repaint(); } else a.text = t;
            return;
        }
        String t = DeskUi.input(this, "Arrow label", "Optional.", "");
        if (t != null && !t.isEmpty()) v.setLabel(a, t);
    }

    public void onContextMenu(DeskView v, MouseEvent e) {
        int k = indexOf(v);
        JPopupMenu m = new JPopupMenu();
        JMenu pm = DeskLibrary.menu("Window presets");
        pm.setIcon(DeskUi.icon("sliders", 18, DeskUi.TEXT));
        pm.setIconTextGap(10);
        pm.add(DeskLibrary.item("Default (from the series)", (KeyStroke) null, x -> { applyWindow(vol.defWc, vol.defWw); buildPresetRow(); }));
        pm.addSeparator();
        for (Windows.Preset p : Windows.ALL) pm.add(DeskLibrary.item(p.label(), (KeyStroke) null, x -> { applyWindow(p.level, p.width); buildPresetRow(); }));
        m.add(pm);
        m.add(DeskLibrary.item(maximized == k ? "Show all views" : "Maximize this view", "maximize", x -> maximize(maximized == k ? -1 : k)));
        m.add(DeskLibrary.item("Fit to window", "reset", x -> v.resetView()));
        m.add(DeskLibrary.item("Copy this view", "copy", x -> copyView()));
        if (k < 3) m.add(DeskLibrary.item("Save this plane as a series…", "save", x -> spacingThenSave(k)));
        m.show(v, e.getX(), e.getY());
    }

    void buildPresetRow() {
        presetRow.removeAll();
        DeskView v = av();
        JLabel lab = DeskUi.label("Window", 12.5f, DeskUi.SUB);
        lab.setBorder(new EmptyBorder(0, 4, 0, 6));
        presetRow.add(lab);
        if (vol.ct) for (String n : Windows.forType("")) {
            Windows.Preset p = Windows.get(n);
            if (p == null) continue;
            presetRow.add(DeskUi.chip(p.name, Math.abs(v.wc - p.level) < 0.5 && Math.abs(v.ww - p.width) < 0.5, e -> { applyWindow(p.level, p.width); buildPresetRow(); }).tip(p.label()));
        }
        presetRow.add(DeskUi.chip("Default", false, e -> { applyWindow(vol.defWc, vol.defWw); buildPresetRow(); }));
        presetRow.add(DeskUi.label("   Link window across planes", 12.5f, DeskUi.SUB));
        JCheckBox lw = new JCheckBox("", linkWindow);
        lw.setOpaque(false);
        lw.addActionListener(e -> linkWindow = lw.isSelected());
        presetRow.add(lw);
        presetRow.revalidate();
        presetRow.repaint();
    }

    void applyWindow(double wc, double ww) {
        if (linkWindow) for (int k = 0; k < 3; k++) views[k].setWindow(wc, ww);
        else av().setWindow(wc, ww);
        if (fourthIsCpr) views[3].setWindow(wc, ww);
    }

    // ---------------- actions ----------------
    void moreMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskViewer.check("Crosshair lines", views[0].crossVisible, b -> { for (DeskView v : views) { v.crossVisible = b; v.repaint(); } }));
        m.add(DeskViewer.check("Link window across planes", linkWindow, b -> { linkWindow = b; buildPresetRow(); }));
        m.addSeparator();
        m.add(DeskLibrary.item("Curved MPR: draw a path", "curve", e -> selectTool(DeskView.T_CURVE)));
        m.add(DeskLibrary.item("Clear curve", "close", e -> clearCurve()));
        m.add(DeskLibrary.item("Save curved MPR as a new series…", "save", e -> saveCurved()));
        m.add(DeskLibrary.item("Open in 3D VRT (Beta)", "orbit", e -> DeskVrt.open(this, series, null)));
        m.addSeparator();
        m.add(DeskLibrary.item("How MPR works here", "help", e -> help()));
        m.add(DeskLibrary.item("Guide to every tool", "book", e -> DeskGuide.open(this)));
        m.show(anchor, anchor.getWidth() - m.getPreferredSize().width, anchor.getHeight());
    }

    void exportMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Copy this view", "copy", e -> copyView()));
        m.add(DeskLibrary.item("Save this view as PNG…", "download", e -> {
            try {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                finishPlanes();
                ImageIO.write(av().snapshot(noPhi()), "png", bo);
                DeskActions.saveBytes(this, bo.toByteArray(), "insula_mpr_" + DeskActions.stamp() + ".png");
            } catch (Exception x) { DeskUi.info(this, "Couldn't save", DeskUi.friendly(x)); }
        }));
        m.add(DeskLibrary.item("Save planes as a new series…", "file", e -> saveSeriesDialog()));
        m.add(DeskLibrary.item("Save curved MPR as a new series…", "curve", e -> saveCurved()));
        m.show(anchor, anchor.getWidth() - m.getPreferredSize().width, anchor.getHeight());
    }

    boolean noPhi() { return DeskActions.prefs().getBoolean("teacher", false) || DeskActions.prefs().getBoolean("hidephi", false); }

    void copyView() {
        finishPlanes();
        BufferedImage b = av().snapshot(noPhi());
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.Transferable() {
            public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() { return new java.awt.datatransfer.DataFlavor[]{java.awt.datatransfer.DataFlavor.imageFlavor}; }
            public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor f) { return java.awt.datatransfer.DataFlavor.imageFlavor.equals(f); }
            public Object getTransferData(java.awt.datatransfer.DataFlavor f) { return b; }
        }, null);
        DeskUi.toast(this, "View copied.");
    }

    void saveSeriesDialog() {
        String[] planes = new String[3], icons = {"plane-axial", "plane-coronal", "plane-sagittal"};
        for (int k = 0; k < 3; k++) planes[k] = headers[k].text;
        int k = DeskUi.choose(this, "Which plane?", "The whole volume is reformatted along it and added to this study.", icons, planes);
        if (k >= 0) spacingThenSave(k);
    }

    void spacingThenSave(int k) {
        double[] sp = {1, 2, 3, 5};
        int w = DeskUi.choose(this, "Slice spacing", null, null, new String[]{"Every 1 mm", "Every 2 mm", "Every 3 mm", "Every 5 mm"});
        if (w >= 0) saveSeries(k, sp[w], slabMode == Volume.THIN ? 0 : slabMm);
    }

    /** Reformats the whole volume along plane k and imports the result as a new DICOM series in this study. */
    void saveSeries(int k, double spacing, double thickness) {
        double[] u = U[k].clone(), v = V[k].clone(), n = N(k);
        int mode = slabMode;
        double wc = views[k].wc, ww = views[k].ww;
        String desc = "MPR " + headers[k].text + " " + fmt(spacing) + "mm" + (mode == Volume.THIN ? "" : " " + MODES[mode] + " " + fmt(thickness) + "mm");
        DeskUi.Busy pd = new DeskUi.Busy(this, "Saving " + desc + "…");
        pd.setVisible(true);
        Volume vv = vol;
        DeskActions.bg(() -> {
            int saved = 0;
            String err = null;
            try {
                Dicom.DataSet src = Library.parsedFile(series.first().file);
                double[] r = vv.range(n);
                int count = (int) Math.floor((r[1] - r[0]) / spacing) + 1;
                if (count > 1500) throw new Exception("That would create " + count + " images. Choose a larger spacing.");
                String seriesUid = DicomWriter.newUid();
                int seriesNo = 900;
                for (Library.Series s : series.study.series) seriesNo = Math.max(seriesNo, s.number + 1);
                String cls = vv.ct ? "1.2.840.10008.5.1.4.1.1.2" : "MR".equals(series.modality) ? "1.2.840.10008.5.1.4.1.1.4" : "1.2.840.10008.5.1.4.1.1.7";
                int[] stats = new int[3];
                for (int i = 0; i < count; i++) {
                    double t = r[0] + i * spacing;
                    Volume.Plane pl = vv.planeThrough(Volume.mul(n, t), u, v, MAXPX);
                    RawImage im = vv.reslice(pl, thickness, mode);
                    DicomWriter w = new DicomWriter();
                    String sop = DicomWriter.newUid();
                    w.str(0x00080005, "CS", src.str(0x00080005));
                    w.str(0x00080008, "CS", "DERIVED\\SECONDARY\\MPR");
                    w.str(0x00080016, "UI", cls);
                    w.str(0x00080018, "UI", sop);
                    for (int tag : new int[]{0x00080020, 0x00080030, 0x00080050, 0x00080080, 0x00081030, 0x00100030, 0x00100040, 0x00101010, 0x00200010})
                        if (src.has(tag)) w.str(tag, Dicom.Dict.vr(tag), src.str(tag));
                    w.str(0x00080060, "CS", series.modality);
                    w.str(0x00080090, "PN", src.str(0x00080090));
                    w.str(0x0008103E, "LO", desc);
                    w.str(0x00100010, "PN", src.str(0x00100010));
                    w.str(0x00100020, "LO", src.str(0x00100020));
                    w.str(0x00180050, "DS", fmt(mode == Volume.THIN ? spacing : thickness));
                    w.str(0x0020000D, "UI", src.str(0x0020000D));
                    w.str(0x0020000E, "UI", seriesUid);
                    w.str(0x00200011, "IS", String.valueOf(seriesNo));
                    w.str(0x00200013, "IS", String.valueOf(i + 1));
                    w.ds(0x00200032, pl.origin);
                    w.ds(0x00200037, u[0], u[1], u[2], v[0], v[1], v[2]);
                    String fr = src.getString(0x00200052);
                    w.str(0x00200052, "UI", fr == null ? DicomWriter.newUid() : fr);
                    w.ds(0x00201041, t);
                    w.us(0x00280002, 1);
                    w.str(0x00280004, "CS", "MONOCHROME2");
                    w.us(0x00280010, im.h);
                    w.us(0x00280011, im.w);
                    w.ds(0x00280030, pl.s, pl.s);
                    w.us(0x00280100, 16); w.us(0x00280101, 16); w.us(0x00280102, 15); w.us(0x00280103, 1);
                    w.ds(0x00281050, wc);
                    w.ds(0x00281051, ww);
                    w.ds(0x00281052, 0);
                    w.ds(0x00281053, 1);
                    if (vv.ct) w.str(0x00281054, "LO", "HU");
                    short[] px = new short[im.pix.length];
                    for (int q = 0; q < px.length; q++) px[q] = (short) Math.max(-32768, Math.min(32767, im.pix[q]));
                    w.pixels16(px);
                    Library.importBytes(w.toBytes(cls, sop), stats);
                    saved = stats[0];
                    if (i % 5 == 0) pd.setMessage("Saving " + desc + ": " + (i + 1) + " of " + count + " " + ((i + 1) * 100 / count) + "%");
                }
            } catch (Throwable e) { err = DeskUi.friendly(e); }
            int fs = saved;
            String fe = err;
            Store.log(null, "file", "Saved " + desc, fe == null ? fs + " images added to the study" : "Failed: " + fe, fe == null);
            DeskActions.ui(() -> {
                pd.close();
                if (fe != null) { DeskUi.info(this, "Couldn't save", fe); return; }
                DeskViewer.studyChanged(series.study);
                DeskUi.toast(this, "Saved “" + desc + "” (" + fs + " images) to this study. It's in the viewer's series list.");
            });
        });
    }

    /** Saves the curved reformat (every sideways offset) as a series in this study. */
    void saveCurved() {
        if (curvePts.size() < 2) { DeskUi.toast(this, "Draw a curve first: choose Curve and click points along the structure."); selectTool(DeskView.T_CURVE); return; }
        double s = Math.max(vol.minSp, 0.5);
        String desc = "Curved MPR" + (slabMode == Volume.THIN ? "" : " " + MODES[slabMode] + " " + fmt(slabMm) + "mm");
        double wc = views[0].wc, ww = views[0].ww;
        List<double[]> path = new ArrayList<>(curvePts);
        double[] up = cpr != null ? cpr.up.clone() : new double[]{0, 0, 1};
        int mode = slabMode;
        double slab = slabMm;
        Volume vv = vol;
        DeskUi.Busy pd = new DeskUi.Busy(this, "Saving " + desc + "…");
        pd.setVisible(true);
        DeskActions.bg(() -> {
            int n = 0;
            String err = null;
            try { n = CurvedSave.save(series, vv, path, up, s, CPR_PAGES, slab, mode, wc, ww, desc, (d, t) -> pd.setMessage("Saving " + desc + ": " + d + " of " + t + " " + (d * 100 / t) + "%")); }
            catch (Throwable e) { err = DeskUi.friendly(e); }
            int fn = n;
            String fe = err;
            Store.log(null, "file", "Saved " + desc, fe == null ? fn + " images added to the study" : "Failed: " + fe, fe == null);
            DeskActions.ui(() -> {
                pd.close();
                if (fe != null) { DeskUi.info(this, "Couldn't save", fe); return; }
                DeskViewer.studyChanged(series.study);
                DeskUi.toast(this, "Saved “" + desc + "” (" + fn + " images) to this study.");
            });
        });
    }

    static String fmt(double d) { return Math.abs(d - Math.rint(d)) < 1e-6 ? String.valueOf((long) Math.rint(d)) : String.format(Locale.ROOT, "%.1f", d); }

    void help() {
        DeskUi.info(this, "How MPR works here",
                "Planes are true axial, coronal, and sagittal in patient space, whatever direction the series was acquired in.\n\n"
                        + "Crosshair tool: drag near the centre to move the crosshair. Drag a coloured line near its dot to rotate the other two planes around this view (oblique). Rotate in two views for double-oblique. Link in the toolbar chooses whether both other planes turn together or only the one you drag.\n\n"
                        + "Line colours match the view headers: red axial, green coronal, yellow sagittal. Dashed lines show the slab thickness.\n\n"
                        + "Mouse wheel pages through a plane, right-drag sets the window, middle-drag pans, Ctrl+wheel zooms.\n\n"
                        + "Curved MPR: choose Curve and click points along a vessel, canal, or dental arch. The fourth view shows the straightened reformat; scroll it to shift the curve sideways.\n\n"
                        + "3D: drag to rotate. Choose MIP, Bone, Soft tissue, or Vessels in the toolbar. With the Window tool, dragging the 3D view changes which densities are visible.\n\n"
                        + "Save stores the reformat as DICOM in this study, so it opens in the viewer and exports like any other series.");
    }

    // ---------------- providers ----------------
    abstract class Base implements SliceProvider {
        final Set<Integer> keys = new HashSet<>();
        public double[] position(int i) { return null; }
        public String frameOfRef() { return null; }
        public String[] patientLines() { return new String[0]; }
        public String[] studyLines() { return new String[0]; }
        public Set<Integer> keyImages() { return keys; }
        public Library.SliceRef ref(int i) { return null; }
        public int seriesNumber() { return series.number; }
        public boolean async() { return false; }
        public RawImage peek(int i) { return null; }
        public void load(int i, Library.Done cb) { }
    }

    final class PlaneProv extends Base {
        final int k;
        final LivePlane live = new LivePlane(vol);
        PlaneProv(int k) { this.k = k; }
        double step() { return vol.minSp; }
        double[] range() { return vol.range(N(k)); }
        public int count() { double[] r = range(); return Math.max(1, (int) Math.floor((r[1] - r[0]) / step()) + 1); }
        double t(int i) { return range()[0] + i * step(); }
        int indexFor(double[] p) { double[] r = range(); return Math.max(0, Math.min(count() - 1, (int) Math.round((Volume.dot(p, N(k)) - r[0]) / step()))); }
        Volume.Plane plane(int i) {
            double[] n = N(k);
            double[] p = Volume.add(C, Volume.mul(n, t(i) - Volume.dot(C, n)));
            return vol.planeThrough(p, U[k], V[k], MAXPX);
        }
        public RawImage image(int i) {
            boolean moving = interactive || views[k].touching || views[k].interacting;
            RawImage r = live.get(plane(i), slabMm, slabMode, moving);
            if (live.rough() && !moving) restPlanes.restart();
            return r;
        }
        public double[] orientation(int i) { return new double[]{U[k][0], U[k][1], U[k][2], V[k][0], V[k][1], V[k][2]}; }
        public String seriesName() { return headers[k].text; }
        public String sliceInfo(int i) {
            String s = String.format(Locale.ROOT, "%.1f mm", t(i));
            if (slabMode != Volume.THIN) s += "  " + MODES[slabMode] + " " + fmt(slabMm) + " mm";
            return s;
        }
    }

    final class Prov3D extends Base {
        public int count() { return 1; }
        public RawImage image(int i) throws Exception { if (r3img == null) throw new Exception("Rendering 3D…"); return r3img; }
        public double[] orientation(int i) { return null; }
        public String seriesName() { return "3D"; }
        public String sliceInfo(int i) { return R3[r3mode] + (r3mode == 0 ? "" : " (volume rendering)") + "   ·   drag to rotate"; }
    }

    final class CprProv extends Base {
        double[] up = {0, 0, 1};
        public int count() { return CPR_PAGES; }
        public RawImage image(int i) throws Exception {
            if (curvePts.size() < 2) throw new Exception("Click at least two points on a plane to build the curve.");
            double s = Math.max(vol.minSp, 0.5);
            return vol.curved(curvePts, up, s, (i - CPR_PAGES / 2) * s, slabMm, slabMode);
        }
        public double[] orientation(int i) { return null; }
        public String seriesName() { return "Curved MPR"; }
        public String sliceInfo(int i) {
            double s = Math.max(vol.minSp, 0.5);
            return String.format(Locale.ROOT, "Offset %+.1f mm", (i - CPR_PAGES / 2) * s) + (slabMode == Volume.THIN ? "" : "  " + MODES[slabMode] + " " + fmt(slabMm) + " mm");
        }
    }
}
