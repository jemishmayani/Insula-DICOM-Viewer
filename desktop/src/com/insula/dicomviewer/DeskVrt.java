/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/**
 * 3D volume rendering, Beta (desktop port of VrtActivity). Rendering runs on the graphics card when it passes a
 * one-time test (DeskGpu), otherwise on the processor across all cores (CpuVrt),
 * with a quick low-resolution pass while dragging and a sharp pass when the mouse is released.
 */
final class DeskVrt extends JFrame {
    static final int NAV = 0, CUT = 1, PICK = 2;
    static final String[] TIER_HELP = {
            "High quality: the volume is kept at up to 320 voxels on its longest side. Sharpest, slower to turn.",
            "Standard quality: the volume is reduced to about 256 voxels on its longest side.",
            "Low quality: about 192 voxels, so fine detail such as small vessels is softer, but it turns faster."};
    static final int[] PALETTE = {0xE0302A, 0xC8645A, 0xF2EBDA, 0xFFFFFF, 0xF2C0A6, 0xA8C4DC, 0x4CC38A, 0x4A90E2, 0xF5A623, 0xB07CE8};
    static final int ROT_FRAMES = 36;

    final ExecutorService worker = Executors.newSingleThreadExecutor(Library.daemon("insula-vrt"));
    final ExecutorService renderer = Executors.newSingleThreadExecutor(Library.daemon("insula-vrt-cpu"));
    final Library.Series series;
    final String wantPreset;
    Vol3D vol;
    VrtState st = new VrtState();
    int tier;
    boolean busyNow, spinning, cutPending;
    int tool = NAV;
    final ArrayDeque<Seg.Edit> undo = new ArrayDeque<>();
    long undoBytes;
    final Stage stage = new Stage();
    final JPanel side = new DeskViewer.TrackingPanel();
    final JScrollPane sideScroll;
    final Map<String, DeskUi.Btn> quick = new HashMap<>();
    /** Turns once in about 12 s, however fast this computer draws: each picture shows where the turn has got to. */
    final DeskTicker spin = new DeskTicker(this::spinStep);
    double spinAt;
    JPanel cutBar;

    static void open(Component parent, Library.Series se, String preset) {
        DeskVrt v = new DeskVrt(se, preset);
        v.setVisible(true);
        v.build(false);
    }

    DeskVrt(Library.Series se, String preset) {
        super("3D VRT (Beta): " + se.label());
        OPEN.incrementAndGet();
        series = se;
        wantPreset = preset;
        setIconImages(DeskMain.icons());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        tier = Math.max(0, Math.min(2, DeskActions.prefs().getInt("desk_vrt_tier", defaultTier())));
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(DeskUi.BG);
        JPanel top = new JPanel(new BorderLayout(10, 0));
        top.setBackground(DeskUi.BAR);
        top.setBorder(new EmptyBorder(6, 14, 6, 8));
        JPanel tc = DeskUi.col();
        JLabel t = DeskUi.title("3D VRT  ·  Beta", 16);
        tc.add(t);
        tc.add(DeskUi.label(se.label(), 12.5f, DeskUi.SUB));
        top.add(tc, BorderLayout.WEST);
        JPanel q = DeskUi.row(2);
        qItem(q, "presets", "sliders", "Presets", "Coronary, vessels, bones, lungs, skin…", e -> presets((Component) e.getSource()));
        qItem(q, "tissues", "tissue", "Tissues", "Show, hide, and colour each tissue class", e -> tissuesPanel());
        q.add(DeskViewer.sep());
        qItem(q, "rotate", "orbit", "Rotate", "Drag to turn the volume (R)", e -> setTool(NAV));
        qItem(q, "pick", "select", "Pick", "Click a structure to hide it, keep only it, or reclassify it (K)", e -> setTool(tool == PICK ? NAV : PICK));
        qItem(q, "cut", "scissors", "Cut", "Draw around a region to cut through the full depth (C)", e -> setTool(tool == CUT ? NAV : CUT));
        qItem(q, "clip", "crop", "Clip", "Cut slabs from each side", e -> clipPanel());
        qItem(q, "views", "cube", "Views", "Standard directions", e -> views((Component) e.getSource()));
        qItem(q, "spin", "reset", "Spin", "Turn continuously (Space)", e -> { if (spinning) stopSpin(); else startSpin(); });
        qItem(q, "display", "brightness", "Display", "Rendering mode, lighting, quality", e -> displayPanel());
        qItem(q, "undo", "undo", "Undo", "Undo the last edit (Ctrl+Z)", e -> undoLast());
        q.add(DeskViewer.sep());
        { DeskUi.Btn cb = new DeskViewer.Split("Capture", "camera", null, c -> { captureMenu(c); return null; }).tip("Save, copy, or add images to the study"); quick.put("capture", cb); q.add(cb); }
        qItem(q, "sessions", "save", "Sessions", "Save or continue a session inside the study", e -> sessions());
        qItem(q, "help", "info", "Help", "How 3D VRT works", e -> help());
        top.add(DeskUi.toolbar(q), BorderLayout.CENTER);
        root.add(top, BorderLayout.NORTH);
        root.add(stage, BorderLayout.CENTER);
        side.setOpaque(true);
        side.setBackground(DeskUi.BAR);
        side.setBorder(new EmptyBorder(6, 18, 18, 18));
        sideScroll = DeskUi.scroll(side);
        sideScroll.getVerticalScrollBar().setUnitIncrement(30);
        sideScroll.getViewport().setBackground(DeskUi.BAR);
        sideScroll.setPreferredSize(new Dimension(360, 10));
        sideScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        sideScroll.setVisible(false);
        root.add(sideScroll, BorderLayout.EAST);
        setContentPane(root);
        int mod = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_Z, mod), this::undoLast);
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), () -> { if (spinning) stopSpin(); else startSpin(); });
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), () -> { if (cutPending) hideCutBar(); else if (tool != NAV) setTool(NAV); else if (sideScroll.isVisible()) closePanel(); });
        bind(root, DeskViewer.key('R'), () -> setTool(NAV));
        bind(root, DeskViewer.key('K'), () -> setTool(PICK));
        bind(root, DeskViewer.key('C'), () -> setTool(CUT));
        bind(root, KeyStroke.getKeyStroke(KeyEvent.VK_W, mod), this::dispose);
        Rectangle b = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1360, b.width - 60), Math.min(900, b.height - 60));
        setMinimumSize(new Dimension(820, 560));
        setLocationRelativeTo(null);
        addWindowListener(new WindowAdapter() {
            public void windowClosed(WindowEvent e) {
                spin.stop(); worker.shutdownNow();
                renderer.submit(() -> { if (gpu != null) { gpu.close(); gpu = null; } if (OPEN.decrementAndGet() <= 0) DeskGpu.inUse(false); });
                renderer.shutdown();
                vol = null;
            }
        });
        updateQuick();
    }

    /** High needs about 1.2 GB of Java memory for the volume, labels, and undo; Standard about half that. */
    static int defaultTier() {
        long max = Runtime.getRuntime().maxMemory() / (1024 * 1024);
        return max >= 3000 ? 0 : max >= 1400 ? 1 : 2;
    }

    void bind(JComponent c, KeyStroke ks, Runnable r) {
        String id = "k" + ks;
        c.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(ks, id);
        c.getActionMap().put(id, new AbstractAction() { public void actionPerformed(ActionEvent e) { r.run(); } });
    }

    void qItem(JPanel q, String key, String icon, String label, String tip, ActionListener a) {
        DeskUi.Btn b = DeskUi.tool(label, icon, tip, a);
        quick.put(key, b);
        q.add(b);
    }

    void updateQuick() {
        quick.get("rotate").setOn(tool == NAV);
        quick.get("pick").setOn(tool == PICK);
        quick.get("cut").setOn(tool == CUT);
        quick.get("spin").setOn(spinning);
        quick.get("undo").setEnabled(!undo.isEmpty());
        quick.get("undo").repaint();
    }

    // ---------------- building ----------------
    void build(boolean keepState) {
        busyNow = true;
        stage.busy("Reading the series…");
        worker.submit(() -> {
            String err = null;
            Vol3D v = null;
            Seg.Params p = null;
            try {
                Volume full = Volume.shared(series, (d, t, m) -> stage.busy("Reading the series… " + (t > 0 ? d * 100 / t : 0) + "%"));
                stage.busy("Preparing the 3D volume…");
                v = Vol3D.from(full, tier);
                full = null;
                p = Seg.estimate(v);
                Seg.segment(v, p, (m, pct) -> stage.busy(m + "… " + pct + "%"));
            } catch (OutOfMemoryError oom) {
                err = "Not enough memory for this quality.";
            } catch (Throwable t) { err = DeskUi.friendly(t); }
            String fe = err;
            Vol3D fv = v;
            Seg.Params fp = p;
            DeskActions.ui(() -> {
                if (!isDisplayable()) return;
                busyNow = false;
                if (fe != null) {
                    stage.busy(null);
                    if (tier < 2 && fe.contains("memory")) { tier++; DeskUi.toast(this, "Retrying at " + Vol3D.TIER_NAMES[tier] + " quality."); build(keepState); return; }
                    DeskUi.info(this, "3D VRT isn't possible for this series", fe);
                    dispose();
                    return;
                }
                vol = fv;
                undo.clear(); undoBytes = 0;
                if (!keepState) {
                    st = new VrtState();
                    st.defaults(vol.ct, fp.vessel);
                    st.preset(defaultPreset(), vol.ct);
                    if ("bone".equals(wantPreset)) st.preset(2, vol.ct);
                    else if ("vessels".equals(wantPreset)) st.preset(1, vol.ct);
                    else if ("all".equals(wantPreset)) st.preset(3, vol.ct);
                    st.winC = vol.ct ? 300 : vol.defWc;
                    st.winW = vol.ct ? 900 : vol.defWw;
                }
                st.params = fp;
                stage.busy(null);
                redraw(false);
                updateQuick();
                if (!keepState) afterFirstBuild();
            });
        });
    }

    void afterFirstBuild() {
        betaNotice();
        if (vol.spacingNote != null) DeskUi.toast(this, vol.spacingNote);
        List<VrtStore.Saved> saved = VrtStore.states(series);
        if (!saved.isEmpty()) {
            String[] items = new String[saved.size() + 1], icons = new String[saved.size() + 1];
            items[0] = "Start fresh (automatic separation)";
            icons[0] = "reset";
            for (int i = 0; i < saved.size(); i++) { items[i + 1] = saved.get(i).name + "  ·  " + fmt(saved.get(i).created); icons[i + 1] = "save"; }
            int w = DeskUi.choose(this, "Continue a saved session?", null, icons, items);
            if (w > 0) openState(saved.get(w - 1)); else if (wantsHeart()) isolateHeart(true);
        } else if (wantsHeart()) isolateHeart(true);
        else if (st.params.summary.length() > 0) DeskUi.toast(this, st.params.summary);
    }

    /** Coronary CTA for cardiac studies, vessels for angiography, bones for head, spine, and trauma, otherwise all tissues. */
    int defaultPreset() {
        if (!vol.ct) return 3;
        String t = StudyType.detect(series.modality, series.study.desc, series.desc, "", "", "");
        if (StudyType.CARDIAC_CTA.equals(t)) return 0;
        if (StudyType.CTA.equals(t) || StudyType.CTPA.equals(t)) return 1;
        if (StudyType.BRAIN.equals(t) || StudyType.SPINE.equals(t) || StudyType.C_SPINE.equals(t) || StudyType.CVJ.equals(t) || StudyType.TRAUMA.equals(t)) return 2;
        return 3;
    }

    boolean wantsHeart() {
        if (vol == null || !vol.ct || !st.params.contrast) return false;
        if ("coronary".equals(wantPreset)) return true;
        if (wantPreset != null) return false;
        return StudyType.CARDIAC_CTA.equals(StudyType.detect(series.modality, series.study.desc, series.desc, "", "", ""));
    }

    void isolateHeart(boolean auto) {
        if (vol == null) return;
        busyNow = true;
        stage.busy("Isolating the heart…");
        work(() -> {
            Seg.IntList rm = Seg.isolateHeart(vol, (m, pct) -> stage.busy(m + "… " + pct + "%"));
            DeskActions.ui(() -> {
                busyNow = false;
                stage.busy(null);
                if (rm.size == 0) { DeskUi.toast(this, "No contrast-filled heart was found, so nothing was hidden."); return; }
                push(Seg.set(vol, "Isolate heart", rm, true, 0));
                st.preset(0, true);
                redraw(false);
                DeskUi.toast(this, auto ? "Cardiac CT recognized: the heart is isolated. Undo shows the whole chest." : "Heart isolated. Undo brings the rest back.");
            });
        });
    }

    /** Background work that says so when it fails (usually too little memory), instead of leaving the window busy for good. */
    void work(Runnable r) {
        worker.submit(() -> {
            try { r.run(); }
            catch (Throwable e) {
                DeskLog.error("3D", e);
                DeskActions.ui(() -> { busyNow = false; stage.busy(null); DeskUi.toast(this, e instanceof OutOfMemoryError ? "Not enough memory for that. Choose a lower quality in Display." : "That didn't work: " + DeskUi.friendly(e)); });
            }
        });
    }

    void betaNotice() {
        if (DeskActions.prefs().getBoolean("vrt_beta_seen", false)) return;
        DeskActions.prefs().edit().putBoolean("vrt_beta_seen", true).apply();
        DeskUi.notice(this, Notices.VRT, null);
    }

    // ---------------- rendering ----------------
    void redraw(boolean dragging) { stage.request(dragging); }

    // GPU renderer (DeskGpu): created and used only on the renderer thread; null means the processor renders.
    /** 3D windows open now (the GPU crash marker is cleared when the last one closes). */
    static final java.util.concurrent.atomic.AtomicInteger OPEN = new java.util.concurrent.atomic.AtomicInteger();
    static int openCount() { return OPEN.get(); }

    volatile DeskGpu.Renderer gpu;
    volatile String gpuName;
    boolean gpuTried;

    int[] gpuRender(Vol3D v, VrtState s, int w, int h, double step) {
        if (!gpuTried) {
            gpuTried = true;
            if (DeskGpu.wanted() && DeskGpu.check() != null) {
                try { gpu = DeskGpu.create(); gpuName = gpu.name(); DeskGpu.inUse(true); }
                catch (Throwable t) { gpu = null; DeskActions.ui(() -> DeskUi.toast(this, "The graphics card couldn't start, so 3D uses the processor.")); }
            }
        }
        DeskGpu.Renderer r = gpu;
        if (r == null) return null;
        try { return r.render(v, s, w, h, step); }
        catch (Throwable t) {
            r.close(); gpu = null; gpuName = null;
            String m = t.getMessage();
            DeskActions.ui(() -> DeskUi.toast(this, "Graphics card stopped (" + (m == null ? "error" : m) + "). 3D switched to the processor."));
            return null;
        }
    }

    /** Turns the GPU on or off for this window (on the renderer thread), then redraws. */
    void setGpu(boolean on) {
        DeskActions.prefs().edit().putBoolean(DeskGpu.PREF, on).apply();
        renderer.submit(() -> {
            if (gpu != null) { gpu.close(); gpu = null; gpuName = null; }
            gpuTried = !on;
            if (on) { DeskGpu.forget(); if (vol != null) gpuRender(vol, snapshot(), 64, 64, 1.0); }
            DeskActions.ui(() -> { redraw(false); if (sideScroll.isVisible()) displayPanel(); });
        });
    }

    VrtState snapshot() { VrtState s = VrtState.fromJson(safeJson(st)); s.params = st.params; return s; }

    static org.json.JSONObject safeJson(VrtState s) { try { return s.json(); } catch (Exception e) { return new org.json.JSONObject(); } }

    /** One picture for the renderer: the volume, the view as it was when drawing began, and the size. */
    static final class Job { Vol3D v; VrtState s; int w, h; boolean fast; }

    final class Stage extends JComponent {
        BufferedImage shown;
        /** The camera of the picture on screen, for the direction letters. */
        VrtState.Camera shownCam = st.cam;
        String busyText;
        final List<float[]> pts = new ArrayList<>();
        float lx, ly;
        int button;

        Stage() {
            setOpaque(true);
            MouseAdapter ma = new MouseAdapter() {
                public void mousePressed(MouseEvent e) {
                    if (vol == null || busyNow) return;
                    lx = e.getX(); ly = e.getY(); button = e.getButton();
                    if (tool == CUT && SwingUtilities.isLeftMouseButton(e)) { hideCutBar(); pts.clear(); pts.add(new float[]{lx, ly}); }
                    else if (spinning) stopSpin();
                }
                public void mouseDragged(MouseEvent e) {
                    if (vol == null || busyNow) return;
                    float x = e.getX(), y = e.getY();
                    if (tool == CUT && button == MouseEvent.BUTTON1) { pts.add(new float[]{x, y}); repaint(); return; }
                    if (tool == PICK && button == MouseEvent.BUTTON1) return;
                    if (button == MouseEvent.BUTTON2 || button == MouseEvent.BUTTON3 || e.isShiftDown()) {
                        double aspect = getWidth() / (double) Math.max(1, getHeight());
                        st.cam.panX += 2 * (x - lx) / getWidth() * aspect / st.cam.zoom;
                        st.cam.panY -= 2 * (y - ly) / getHeight() / st.cam.zoom;
                    } else st.cam.rotate(-(x - lx) / getWidth() * Math.PI, -(y - ly) / getHeight() * Math.PI);
                    lx = x; ly = y;
                    redraw(true);
                }
                public void mouseReleased(MouseEvent e) {
                    if (vol == null || busyNow) return;
                    if (tool == CUT && button == MouseEvent.BUTTON1) {
                        if (pts.size() >= 4) showCutBar(toArray(pts)); else pts.clear();
                        repaint();
                        return;
                    }
                    if (tool == PICK && button == MouseEvent.BUTTON1) { pick(e.getX(), e.getY()); return; }
                    redraw(false);
                }
                public void mouseClicked(MouseEvent e) {
                    if (vol == null || busyNow || tool != NAV || e.getClickCount() != 2) return;
                    st.cam.anterior(); st.cam.zoom = 1.25; st.cam.panX = st.cam.panY = 0;
                    redraw(false);
                }
                public void mouseWheelMoved(MouseWheelEvent e) {
                    if (vol == null || busyNow) return;
                    st.cam.zoom = Math.max(0.3, Math.min(10, st.cam.zoom * Math.pow(1.1, -e.getPreciseWheelRotation())));
                    redraw(true);
                    sharpLater.restart();
                }
            };
            addMouseListener(ma);
            addMouseMotionListener(ma);
            addMouseWheelListener(ma);
            addComponentListener(new ComponentAdapter() { public void componentResized(ComponentEvent e) { request(false); } });
        }

        final javax.swing.Timer sharpLater = new javax.swing.Timer(260, e -> request(false));
        { sharpLater.setRepeats(false); }

        void busy(String m) { SwingUtilities.invokeLater(() -> { busyText = m; repaint(); }); }

        /** Size of the pictures drawn while turning, chosen from how long the last ones took. */
        final Motion.Pace pace = new Motion.Pace(40), gpuPace = new Motion.Pace(20);
        final LiveRender<Job, BufferedImage> live = new LiveRender<Job, BufferedImage>(renderer) {
            Job prepare(boolean fast) {
                if (vol == null || getWidth() == 0) { repaint(); return null; }
                Job j = new Job();
                boolean onGpu = gpu != null;
                double full = (double) getWidth() * getHeight();
                double f = onGpu ? (fast ? gpuPace.scale(full, 0.25, 1, 0.6) : 1.0) : fast ? pace.scale(full, 0.15, 0.6, 0.24) : 0.6;
                j.v = vol; j.s = snapshot(); j.fast = fast;
                j.w = Math.max(64, Math.min(onGpu ? 1600 : 760, (int) (getWidth() * f)));
                j.h = Math.max(64, (int) Math.round(j.w * getHeight() / (double) getWidth()));
                return j;
            }

            BufferedImage draw(Job j) {
                long t = System.nanoTime();
                int[] px = gpuRender(j.v, j.s, j.w, j.h, j.fast ? 1.5 : 1.0);
                boolean onGpu = px != null;
                if (px == null) px = new CpuVrt(j.v, j.s).render(j.w, j.h, j.fast ? 2.0 : 1.0, this::stopped);
                if (px == null) return null;
                if (j.fast) (onGpu ? gpuPace : pace).took((System.nanoTime() - t) / 1e6, (double) j.w * j.h);
                BufferedImage b = new BufferedImage(j.w, j.h, BufferedImage.TYPE_INT_RGB);
                System.arraycopy(px, 0, ((java.awt.image.DataBufferInt) b.getRaster().getDataBuffer()).getData(), 0, px.length);
                return b;
            }

            void show(Job j, BufferedImage b) { shown = b; shownCam = j.s.cam; repaint(); }
            void ui(Runnable r) { SwingUtilities.invokeLater(r); }
        };

        void request(boolean dragging) { if (vol == null) repaint(); live.request(dragging); }

        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setColor(new Color(st.bg));
            g.fillRect(0, 0, getWidth(), getHeight());
            if (shown != null) {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(shown, 0, 0, getWidth(), getHeight(), null);
            }
            DeskUi.aa(g);
            g.setFont(DeskUi.font(15, Font.BOLD));
            FontMetrics fm = g.getFontMetrics();
            Color lab = (st.bg & 0xFFFFFF) == 0xFFFFFF ? new Color(0x333333) : new Color(255, 255, 255, 220);
            if (vol != null) {
                double[] R = shownCam.R;
                String r = dirLetter(R[0], R[1], R[2]), u = dirLetter(R[3], R[4], R[5]);
                String l = dirLetter(-R[0], -R[1], -R[2]), d = dirLetter(-R[3], -R[4], -R[5]);
                g.setColor(lab);
                int pad = 12;
                g.drawString(r, getWidth() - pad - fm.stringWidth(r), getHeight() / 2 + fm.getAscent() / 3);
                g.drawString(l, pad, getHeight() / 2 + fm.getAscent() / 3);
                g.drawString(u, (getWidth() - fm.stringWidth(u)) / 2, pad + fm.getAscent());
                g.drawString(d, (getWidth() - fm.stringWidth(d)) / 2, getHeight() - pad);
                g.setFont(DeskUi.font(12, Font.PLAIN));
                String badge = Vol3D.TIER_NAMES[tier] + (gpuName != null ? " · GPU · " : " · CPU · ") + vol.nx + "×" + vol.ny + "×" + vol.nz;
                int bw = g.getFontMetrics().stringWidth(badge) + 20;
                g.setColor(new Color(0, 0, 0, 0x88));
                g.fillRoundRect(10, 10, bw, 26, 12, 12);
                g.setColor(new Color(255, 255, 255, 0xCC));
                g.drawString(badge, 20, 27);
                g.setFont(DeskUi.font(15, Font.BOLD));
            }
            if (pts.size() >= 2) {
                Path2D.Float pa = new Path2D.Float();
                pa.moveTo(pts.get(0)[0], pts.get(0)[1]);
                for (int i = 1; i < pts.size(); i++) pa.lineTo(pts.get(i)[0], pts.get(i)[1]);
                pa.closePath();
                g.setColor(new Color(0x33FFC266, true));
                g.fill(pa);
                g.setColor(DeskUi.WARN);
                g.setStroke(new BasicStroke(2.5f));
                g.draw(pa);
            }
            if (tool != NAV && vol != null && busyText == null) {
                String hint = tool == CUT ? (cutPending ? "Choose what to do with the outlined region" : "Drag around what to cut. Turn the volume first to choose the direction.") : "Click a structure";
                g.setColor(lab);
                g.drawString(hint, (getWidth() - fm.stringWidth(hint)) / 2, getHeight() - (cutPending ? 90 : 30));
            }
            if (busyText != null) {
                g.setFont(DeskUi.font(15, Font.PLAIN));
                fm = g.getFontMetrics();
                int w = fm.stringWidth(busyText) + 44, h = 54;
                int x = (getWidth() - w) / 2, y = (getHeight() - h) / 2;
                g.setColor(DeskUi.alpha(DeskUi.BAR, 0xDD));
                g.fillRoundRect(x, y, w, h, 16, 16);
                g.setColor(DeskUi.TEXT);
                g.drawString(busyText, x + 22, y + (h - fm.getHeight()) / 2 + fm.getAscent());
            }
            g.dispose();
        }
    }

    static float[] toArray(List<float[]> l) { float[] a = new float[l.size() * 2]; for (int i = 0; i < l.size(); i++) { a[2 * i] = l.get(i)[0]; a[2 * i + 1] = l.get(i)[1]; } return a; }

    static String dirLetter(double x, double y, double z) {
        double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        if (ax >= ay && ax >= az) return x > 0 ? "L" : "R";
        if (ay >= az) return y > 0 ? "P" : "A";
        return z > 0 ? "H" : "F";
    }

    static String fmt(long t) { return t == 0 ? "" : new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(t)); }

    // ---------------- tools ----------------
    void setTool(int t) {
        tool = t;
        if (t != NAV) stopSpin();
        if (t != CUT) hideCutBar();
        stage.setCursor(t == NAV ? Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR) : Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        updateQuick();
        stage.repaint();
    }

    void startSpin() { if (vol == null) return; spinning = true; tool = NAV; spinAt = DeskTicker.now(); spin.start(); updateQuick(); }

    void spinStep() {
        if (!spinning || stage.live.busy()) return;
        double now = DeskTicker.now();
        st.cam.spin(0.0005 * Math.min(250, now - spinAt));
        spinAt = now;
        redraw(true);
    }
    void stopSpin() { if (!spinning) return; spinning = false; spin.stop(); redraw(false); updateQuick(); }

    void push(Seg.Edit e) {
        undo.push(e);
        undoBytes += e.bytes();
        while (undoBytes > 400L * 1024 * 1024 && undo.size() > 1) undoBytes -= undo.removeLast().bytes();
        redraw(false);
        updateQuick();
    }

    void undoLast() {
        if (undo.isEmpty()) { DeskUi.toast(this, "Nothing to undo."); return; }
        Seg.Edit e = undo.pop();
        undoBytes -= e.bytes();
        Seg.undo(vol, e);
        redraw(false);
        updateQuick();
        DeskUi.toast(this, "Undone: " + e.what);
    }

    void pick(int x, int y) {
        int w = stage.getWidth(), hh = stage.getHeight();
        stage.busy("Finding the structure…");
        VrtState s = snapshot();
        worker.execute(() -> {
            try {
                int seed = new CpuVrt(vol, s).pick(x, y, w, hh);
                Seg.IntList comp = seed < 0 ? null : Seg.component(vol, seed);
                int cls = seed < 0 ? -1 : vol.labels[seed] & 0x7F;
                DeskActions.ui(() -> {
                    stage.busy(null);
                    if (comp == null || comp.size == 0) { DeskUi.toast(this, "Nothing visible there. Click directly on a structure."); return; }
                    pickMenu(comp, cls);
                });
            } catch (Throwable e) {
                DeskLog.error("3D pick", e);
                DeskActions.ui(() -> { stage.busy(null); DeskUi.toast(this, e instanceof OutOfMemoryError ? "Not enough memory to find that structure." : "Couldn't find that structure."); });
            }
        });
    }

    void pickMenu(Seg.IntList comp, int cls) {
        double cm3 = comp.size * vol.sx * vol.sy * vol.sz / 1000.0;
        String title = VrtState.CLASS_NAMES[cls] + String.format(Locale.getDefault(), " · %.1f cm³", cm3);
        String[] items = {"Hide this structure", "Show only this (hide the rest of " + VrtState.CLASS_NAMES[cls].toLowerCase(Locale.getDefault()) + ")", "Move it to another tissue class…"};
        int w = DeskUi.choose(this, title, null, new String[]{"eye", "keepin", "recolor"}, items);
        if (w == 0) push(Seg.set(vol, "Hide structure", comp, true, 0));
        else if (w == 1) push(Seg.set(vol, "Show only this", Seg.othersOfClass(vol, comp, cls), true, 0));
        else if (w == 2) {
            int c = chooseClass("Move to");
            if (c > 0) {
                push(Seg.set(vol, "Move to " + VrtState.CLASS_NAMES[c], comp, false, c));
                if (!st.cls[c].visible) { st.cls[c].visible = true; redraw(false); }
            }
        }
    }

    int chooseClass(String title) {
        String[] names = new String[7], icons = new String[7];
        for (int i = 1; i < 8; i++) { names[i - 1] = VrtState.CLASS_NAMES[i]; icons[i - 1] = "tissue"; }
        int w = DeskUi.choose(this, title, null, icons, names);
        return w < 0 ? -1 : w + 1;
    }

    void showCutBar(float[] poly) {
        hideCutBar();
        cutPending = true;
        JPanel bar = new DeskUi.Card(new FlowLayout(FlowLayout.CENTER, 6, 6), DeskUi.alpha(DeskUi.BAR, 0xEE), 18);
        bar.add(DeskUi.btn("Remove inside", "scissors", e -> { hideCutBar(); runCut(poly, true, -1); }).tip("Remove what's inside the outline"));
        bar.add(DeskUi.btn("Keep inside", "keepin", e -> { hideCutBar(); runCut(poly, false, -1); }).tip("Keep only what's inside the outline"));
        bar.add(DeskUi.btn("Reclassify", "recolor", e -> { hideCutBar(); int c = chooseClass("Move inside to"); if (c > 0) runCut(poly, true, c); }).tip("Move visible tissue inside to a tissue class"));
        bar.add(DeskUi.ghost("close", "Cancel (Esc)", e -> hideCutBar()));
        stage.setLayout(null);
        Dimension d = bar.getPreferredSize();
        bar.setBounds((stage.getWidth() - d.width) / 2, stage.getHeight() - d.height - 24, d.width, d.height);
        stage.add(bar);
        cutBar = bar;
        stage.revalidate();
        stage.repaint();
    }

    void hideCutBar() {
        if (cutBar != null) { stage.remove(cutBar); cutBar = null; }
        if (cutPending) { cutPending = false; stage.pts.clear(); }
        stage.repaint();
    }

    void runCut(float[] poly, boolean inside, int cls) {
        int w = stage.getWidth(), hh = stage.getHeight();
        stage.busy("Cutting…");
        VrtState s = snapshot();
        work(() -> {
            Seg.IntList sel = Seg.cut(vol, s.cam, poly, w, hh, inside);
            if (cls >= 0) {
                Seg.IntList vis = new Seg.IntList(sel.size + 1);
                for (int i = 0; i < sel.size; i++) if (st.cls[vol.labels[sel.a[i]] & 0x7F].visible) vis.add(sel.a[i]);
                sel = vis;
            }
            Seg.IntList fs = sel;
            DeskActions.ui(() -> {
                stage.busy(null);
                if (fs.size == 0) { DeskUi.toast(this, "Nothing to cut there."); return; }
                push(cls >= 0 ? Seg.set(vol, "Move to " + VrtState.CLASS_NAMES[cls], fs, false, cls) : Seg.set(vol, inside ? "Cut inside" : "Keep inside", fs, true, 0));
                if (cls >= 0 && !st.cls[cls].visible) { st.cls[cls].visible = true; redraw(false); }
            });
        });
    }

    // ---------------- side panels ----------------
    JPanel panel(String title) {
        side.removeAll();
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(DeskUi.title(title, 17), BorderLayout.WEST);
        head.add(DeskUi.ghost("close", "Close panel", e -> closePanel()), BorderLayout.EAST);
        head.setAlignmentX(0);
        head.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        side.add(head);
        sideScroll.setVisible(true);
        getContentPane().revalidate();
        return side;
    }

    void done() { for (Component c : side.getComponents()) ((JComponent) c).setAlignmentX(0); side.revalidate(); side.repaint(); }

    void closePanel() { sideScroll.setVisible(false); getContentPane().revalidate(); }

    void note(JPanel c, String s) {
        JLabel n = new JLabel("<html><div style='width:240px'>" + DeskUi.esc(s) + "</div></html>");
        n.setFont(DeskUi.font(13, Font.PLAIN));
        n.setForeground(DeskUi.SUB);
        n.setBorder(new EmptyBorder(4, 0, 6, 0));
        c.add(n);
    }

    JComponent action(String icon, String label, Runnable r) {
        DeskUi.Row row = new DeskUi.Row(icon, label, null, r);
        row.setAlignmentX(0);
        return row;
    }

    void tissuesPanel() {
        if (vol == null) return;
        JPanel c = panel("Tissues");
        note(c, st.params.summary);
        c.add(DeskUi.heading("Automatic separation"));
        int[] thr = {(int) Math.round(st.params.vessel), (int) Math.round(Math.min(3000, st.params.boneSeed))};
        if (vol.ct) {
            c.add(DeskUi.slider("Vessel threshold", 60, 500, thr[0], "HU", v -> thr[0] = v));
            c.add(DeskUi.slider("Bone threshold", 300, 1500, thr[1], "HU", v -> thr[1] = v));
        } else c.add(DeskUi.slider("Bright-structure threshold", vol.huMin, vol.huMax, thr[0], "", v -> thr[0] = v));
        c.add(action("reset", "Run automatic separation again", () -> {
            if (DeskUi.confirm(this, "Separate again?", "This replaces the tissue map, including your cuts and moved structures. View settings are kept.", "Separate")) resegment(thr[0], thr[1]);
        }));
        if (vol.ct) {
            c.add(DeskUi.heading("Cardiac CT"));
            c.add(action("cube", "Isolate heart", () -> isolateHeart(false)));
            note(c, "Keeps the contrast-filled heart, great vessels, coronary arteries, and myocardium; hides chest wall, spine, ribs, lungs, and pulmonary vessels. Undo reverses it.");
        }
        for (int i = 1; i < 8; i++) classCard(c, i);
        done();
    }

    void classCard(JPanel c, int i) {
        VrtState.Cls k = st.cls[i];
        c.add(DeskUi.heading(VrtState.CLASS_NAMES[i]));
        JPanel row = new JPanel(new BorderLayout(12, 0));
        row.setOpaque(false);
        JComponent sw = new JComponent() {
            protected void paintComponent(Graphics g0) { Graphics2D g = (Graphics2D) g0.create(); DeskUi.aa(g); g.setColor(new Color(k.rgb())); g.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10); g.dispose(); }
        };
        sw.setPreferredSize(new Dimension(30, 30));
        sw.setToolTipText("Change colour");
        sw.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        sw.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 || e.isShiftDown()) {
                    Color ch = JColorChooser.showDialog(DeskVrt.this, "Colour for " + VrtState.CLASS_NAMES[i], new Color(k.rgb()));
                    if (ch != null) k.setRgb(ch.getRGB());
                } else {
                    int cur = k.rgb() & 0xFFFFFF, n = 0;
                    for (int p = 0; p < PALETTE.length; p++) if (PALETTE[p] == cur) n = p + 1;
                    k.setRgb(PALETTE[n % PALETTE.length]);
                }
                sw.repaint();
                redraw(false);
            }
        });
        row.add(sw, BorderLayout.WEST);
        sw.setToolTipText("Click for the next colour, double-click to choose any colour");
        row.add(DeskUi.label("Colour (click to change)", 12.5f, DeskUi.SUB), BorderLayout.CENTER);
        row.add(new DeskUi.Toggle(k.visible, on -> { k.visible = on; redraw(false); }), BorderLayout.EAST);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        c.add(row);
        c.add(DeskUi.slider("Opacity", 0, 100, Math.round(k.opacity * 100), "%", v -> { k.opacity = v / 100f; redraw(false); }));
        int lo = vol.ct ? -1000 : vol.huMin, hi = vol.ct ? 2000 : vol.huMax;
        String unit = vol.ct ? "HU" : "";
        c.add(DeskUi.slider("Starts at", lo, hi, Math.round(k.lo), unit, v -> { k.lo = v; redraw(false); }));
        c.add(DeskUi.slider("Fully shown from", lo, hi, Math.round(k.hi), unit, v -> { k.hi = v; redraw(false); }));
    }

    void resegment(int vesselThr, int boneThr) {
        busyNow = true;
        stage.busy("Separating tissues…");
        work(() -> {
            Seg.Params p = st.params;
            p.vessel = vesselThr;
            if (vol.ct) { p.boneSeed = boneThr; p.calcium = Math.max(boneThr, p.calcium); }
            Seg.segment(vol, p, (m, pct) -> stage.busy(m + "… " + pct + "%"));
            DeskActions.ui(() -> {
                busyNow = false;
                stage.busy(null);
                undo.clear(); undoBytes = 0;
                st.cls[Seg.VESSEL].lo = vesselThr - 60; st.cls[Seg.VESSEL].hi = vesselThr + 160;
                redraw(false);
                updateQuick();
            });
        });
    }

    void clipPanel() {
        if (vol == null) return;
        JPanel c = panel("Clip");
        note(c, "Cut away slabs of the volume from each side. Use Views to look straight at the cut.");
        String[][] names = {{"From the right", "From the left"}, {"From the front", "From the back"}, {"From the feet", "From the head"}};
        for (int a = 0; a < 3; a++) {
            int ax = a;
            c.add(DeskUi.slider(names[a][0], 0, 95, Math.round(st.clipLo[a] * 100), "%", v -> { st.clipLo[ax] = Math.min(v / 100f, st.clipHi[ax] - 0.05f); redraw(true); stage.sharpLater.restart(); }));
            c.add(DeskUi.slider(names[a][1], 0, 95, Math.round((1 - st.clipHi[a]) * 100), "%", v -> { st.clipHi[ax] = Math.max(1 - v / 100f, st.clipLo[ax] + 0.05f); redraw(true); stage.sharpLater.restart(); }));
        }
        c.add(DeskUi.heading("Quick slab"));
        note(c, "Keep only a slab across the volume: pick a direction, then move it and set its thickness.");
        String[] slabNames = {"Sagittal slab", "Coronal slab", "Axial slab"};
        JPanel sr = DeskUi.row(6);
        for (int a = 0; a < 3; a++) { int ax = a; sr.add(DeskUi.btn(slabNames[a].replace(" slab", ""), null, e -> { slabAxis = ax; slab(0.5f, 0.2f); clipPanel(); })); }
        c.add(sr);
        if (slabAxis >= 0) {
            float mid = (st.clipLo[slabAxis] + st.clipHi[slabAxis]) / 2, th = st.clipHi[slabAxis] - st.clipLo[slabAxis];
            double mm = (slabAxis == 0 ? vol.nx * vol.sx : slabAxis == 1 ? vol.ny * vol.sy : vol.nz * vol.sz);
            c.add(DeskUi.slider(slabNames[slabAxis] + ": position", 0, 100, Math.round(mid * 100), "%", v -> { float t = st.clipHi[slabAxis] - st.clipLo[slabAxis]; slab(v / 100f, t); redraw(true); stage.sharpLater.restart(); }));
            c.add(DeskUi.slider("Thickness", 2, (int) Math.max(10, Math.round(mm)), (int) Math.round(th * mm), " mm", v -> { float m0 = (st.clipLo[slabAxis] + st.clipHi[slabAxis]) / 2; slab(m0, (float) (v / mm)); redraw(true); stage.sharpLater.restart(); }));
        }
        c.add(DeskUi.heading("Oblique cut"));
        note(c, "Turn the volume to the angle you want, then set a plane facing you and move it to cut away what's in front. The cut stays fixed to the volume when you turn it again.");
        JPanel pr = DeskUi.row(6);
        pr.add(DeskUi.btn("Set plane facing me", "crop", e -> { st.plane[0] = (float) st.cam.R[6]; st.plane[1] = (float) st.cam.R[7]; st.plane[2] = (float) st.cam.R[8]; st.plane[3] = 1.8f; redraw(false); clipPanel(); }));
        if (st.planeOn()) {
            pr.add(DeskUi.btn("Flip", null, e -> { for (int i = 0; i < 4; i++) st.plane[i] = -st.plane[i]; redraw(false); }));
            pr.add(DeskUi.btn("Remove", null, e -> { java.util.Arrays.fill(st.plane, 0); redraw(false); clipPanel(); }));
        }
        c.add(pr);
        if (st.planeOn()) c.add(DeskUi.slider("Cut depth", 0, 100, Math.round((1.8f - st.plane[3]) / 3.6f * 100), "%", v -> { st.plane[3] = 1.8f - 3.6f * v / 100f; redraw(true); stage.sharpLater.restart(); }));
        c.add(action("reset", "Reset clipping", () -> { for (int a = 0; a < 3; a++) { st.clipLo[a] = 0; st.clipHi[a] = 1; } java.util.Arrays.fill(st.plane, 0); slabAxis = -1; redraw(false); clipPanel(); }));
        done();
    }

    int slabAxis = -1;

    /** Keeps a slab of the given centre and thickness (fractions of the volume) along slabAxis; other axes are reset. */
    void slab(float centre, float thick) {
        for (int a = 0; a < 3; a++) { st.clipLo[a] = 0; st.clipHi[a] = 1; }
        float t = Math.max(0.01f, Math.min(1, thick)), c0 = Math.max(t / 2, Math.min(1 - t / 2, centre));
        st.clipLo[slabAxis] = c0 - t / 2;
        st.clipHi[slabAxis] = c0 + t / 2;
    }

    void displayPanel() {
        if (vol == null) return;
        JPanel c = panel("Display");
        c.add(DeskUi.heading("Rendering"));
        JComboBox<String> mode = new JComboBox<>(VrtState.MODE_NAMES);
        mode.setSelectedIndex(st.mode);
        mode.addActionListener(e -> { st.mode = mode.getSelectedIndex(); redraw(false); displayPanel(); });
        c.add(DeskUi.settingRow("Mode", null, mode));
        if (st.mode == VrtState.MIP || st.mode == VrtState.MINIP) {
            c.add(DeskUi.slider("Window level", vol.ct ? -1000 : vol.huMin, vol.ct ? 2000 : Math.max(vol.huMin + 1, vol.huMax), (int) st.winC, "", v -> { st.winC = v; redraw(true); stage.sharpLater.restart(); }));
            c.add(DeskUi.slider("Window width", vol.ct ? 10 : 1, vol.ct ? 4000 : Math.max(2, vol.huMax - vol.huMin), (int) st.winW, "", v -> { st.winW = v; redraw(true); stage.sharpLater.restart(); }));
        }
        c.add(DeskUi.heading("Lighting"));
        c.add(DeskUi.slider("Ambient", 0, 100, Math.round(st.ka * 100), "%", v -> { st.ka = v / 100f; redraw(true); stage.sharpLater.restart(); }));
        c.add(DeskUi.slider("Diffuse", 0, 100, Math.round(st.kd * 100), "%", v -> { st.kd = v / 100f; redraw(true); stage.sharpLater.restart(); }));
        c.add(DeskUi.slider("Shine", 0, 100, Math.round(st.ks * 100), "%", v -> { st.ks = v / 100f; redraw(true); stage.sharpLater.restart(); }));
        JComboBox<String> bg = new JComboBox<>(new String[]{"Black", "Grey", "White"});
        bg.setSelectedIndex(st.bg == 0xFF000000 ? 0 : st.bg == 0xFFFFFFFF ? 2 : 1);
        bg.addActionListener(e -> { st.bg = bg.getSelectedIndex() == 0 ? 0xFF000000 : bg.getSelectedIndex() == 1 ? 0xFF505055 : 0xFFFFFFFF; redraw(false); });
        c.add(DeskUi.settingRow("Background", null, bg));
        c.add(DeskUi.heading("Graphics card"));
        c.add(DeskUi.settingRow("Use the graphics card (GPU)", "When the computer has one that works; otherwise the processor.", new DeskUi.Toggle(DeskGpu.wanted(), this::setGpu)));
        note(c, gpuName != null ? "Rendering on " + gpuName + ": sharper and smoother while turning."
                : DeskGpu.wanted() ? DeskGpu.status() + " The processor renders the same picture, a little slower."
                : "Off: the processor renders, using all cores.");
        c.add(DeskUi.heading("Quality"));
        note(c, "Now: " + Vol3D.TIER_NAMES[tier] + ". " + TIER_HELP[tier] + (gpuName != null ? "" : " Rendering uses all processor cores; images sharpen when you let go."));
        JComboBox<String> q = new JComboBox<>(new String[]{"High", "Standard", "Low"});
        q.setSelectedIndex(tier);
        q.addActionListener(e -> {
            int t = q.getSelectedIndex();
            DeskActions.prefs().edit().putInt("desk_vrt_tier", t).apply();
            if (t == tier) return;
            tier = t;
            closePanel();
            build(true);
        });
        c.add(DeskUi.settingRow("Quality", "Changing it rebuilds the volume; edits are reset.", q));
        done();
    }

    void presets(Component anchor) {
        if (vol == null) return;
        JPopupMenu m = new JPopupMenu();
        for (int i = 0; i < VrtState.PRESETS.length; i++) {
            int k = i;
            m.add(DeskLibrary.item(VrtState.PRESETS[i], (KeyStroke) null, e -> { st.preset(k, vol.ct); redraw(false); if (sideScroll.isVisible()) tissuesPanel(); }));
        }
        m.show(anchor, 0, anchor.getHeight());
    }

    void views(Component anchor) {
        if (vol == null) return;
        String[] v = {"Front (anterior)", "Back (posterior)", "Patient's left", "Patient's right", "From the head", "From the feet"};
        JPopupMenu m = new JPopupMenu();
        for (int i = 0; i < v.length; i++) {
            int w = i;
            m.add(DeskLibrary.item(v[i], (KeyStroke) null, e -> {
                VrtState.Camera c = st.cam;
                if (w == 0) c.anterior(); else if (w == 1) c.posterior(); else if (w == 2) c.leftSide(); else if (w == 3) c.rightSide(); else if (w == 4) c.superior(); else c.inferior();
                redraw(false);
            }));
        }
        m.show(anchor, 0, anchor.getHeight());
    }

    // ---------------- captures ----------------
    int[] captureSize() {
        int w = Math.min(1280, Math.max(512, stage.getWidth())), hh = Math.round(w * stage.getHeight() / (float) Math.max(1, stage.getWidth()));
        return new int[]{w, hh};
    }

    void captureMenu(Component anchor) {
        if (vol == null) return;
        JPopupMenu m = new JPopupMenu();
        m.add(DeskLibrary.item("Save image as PNG…", "download", e -> capture(0)));
        m.add(DeskLibrary.item("Copy image", "copy", e -> capture(1)));
        m.add(DeskLibrary.item("Add image to the study", "file", e -> capture(2)));
        m.add(DeskLibrary.item("Add a 36-view rotation series to the study", "orbit", e -> rotationSeries()));
        m.addSeparator();
        m.add(DeskLibrary.item("Video: add this view as a keyframe" + (keys.isEmpty() ? "" : " (" + keys.size() + " so far)"), "plus", e -> {
            keys.add(Movie.key(st.cam));
            DeskUi.toast(this, keys.size() == 1 ? "Keyframe 1. Turn, zoom, or move the view and add more; the video moves smoothly between them. One keyframe makes a full turn." : "Keyframe " + keys.size() + ".");
        }));
        if (!keys.isEmpty()) m.add(DeskLibrary.item("Video: clear keyframes", "close", e -> { keys.clear(); DeskUi.toast(this, "Keyframes cleared."); }));
        m.add(DeskLibrary.item("Save video (AVI)…", "movie", e -> saveVideo()));
        m.addSeparator();
        m.add(DeskLibrary.item("Export 3D model for printing (STL)…", "export", e -> exportStl()));
        m.show(anchor, anchor.getWidth() - m.getPreferredSize().width, anchor.getHeight());
    }

    /** The tissues shown (not the faint ones), minus cuts, clipping, and removed parts, as an STL surface in mm. */
    void exportStl() {
        boolean[] cls = Stl.defaultClasses(st);
        StringBuilder names = new StringBuilder();
        for (int i = 1; i < 8; i++) if (cls[i]) names.append(names.length() == 0 ? "" : ", ").append(VrtState.CLASS_NAMES[i]);
        if (names.length() == 0) { DeskUi.info(this, "Export 3D model", "Show at least one tissue (Tissues panel) with an opacity of 20% or more."); return; }
        int w = DeskUi.choose(this, "Export 3D model (STL)", "Includes: " + names + ". Cuts and clipping apply. Coordinates in mm.",
                new String[]{"cube", "cube"}, new String[]{"Full detail (larger file)", "Half detail (about a quarter of the size)"});
        if (w < 0) return;
        File to = DeskActions.saveDialog(this, "Save 3D model", "insula_" + names.toString().toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", "_") + ".stl");
        if (to == null) return;
        int step = w == 0 ? 1 : 2;
        VrtState snap = snapshot();
        Vol3D v = vol;
        DeskUi.Busy pd = new DeskUi.Busy(this, "Building the 3D model…");
        pd.setVisible(true);
        worker.submit(() -> {
            long n = 0;
            String err = null;
            try { n = Stl.export(v, snap, cls, step, to, pct -> pd.setMessage("Building the 3D model " + pct + "%")); }
            catch (OutOfMemoryError oom) { err = "Not enough memory at full detail. Choose Half detail."; }
            catch (Exception ex) { err = ex.getMessage(); }
            long fn = n;
            String fe = err;
            Store.log(null, "share", "3D model (STL)", fe == null ? fn + " triangles, " + Library.fmtSize(to.length()) : "Failed: " + fe, fe == null);
            DeskActions.ui(() -> {
                pd.close();
                if (fe != null) { to.delete(); DeskUi.info(this, "Couldn't export", fe); return; }
                DeskUi.toast(this, "Saved " + to.getName() + " (" + fn + " triangles, " + Library.fmtSize(to.length()) + ").");
            });
        });
    }

    void capture(int kind) {
        int[] s = captureSize();
        int w = s[0], hh = s[1];
        VrtState snap = snapshot();
        stage.busy("Rendering…");
        work(() -> {
            int[] px = new CpuVrt(vol, snap).render(w, hh, 1.0);
            if (kind == 2) {
                String err = null;
                try {
                    String ser = VrtStore.capturesSeries(series.study);
                    VrtStore.saveCapture(series, px, w, hh, ser, VrtStore.CAPTURES_DESC, 9902, VrtStore.nextInstance(series.study, ser));
                } catch (Exception e) { err = DeskUi.friendly(e); }
                String fe = err;
                DeskActions.ui(() -> {
                    stage.busy(null);
                    if (fe == null) DeskViewer.studyChanged(series.study);
                    DeskUi.toast(this, fe == null ? "Added to the study as “" + VrtStore.CAPTURES_DESC + "”." : "Couldn't add the image: " + fe);
                });
                return;
            }
            BufferedImage b = new BufferedImage(w, hh, BufferedImage.TYPE_INT_RGB);
            b.setRGB(0, 0, w, hh, px, 0, w);
            DeskActions.ui(() -> {
                stage.busy(null);
                if (kind == 1) {
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.Transferable() {
                        public java.awt.datatransfer.DataFlavor[] getTransferDataFlavors() { return new java.awt.datatransfer.DataFlavor[]{java.awt.datatransfer.DataFlavor.imageFlavor}; }
                        public boolean isDataFlavorSupported(java.awt.datatransfer.DataFlavor f) { return java.awt.datatransfer.DataFlavor.imageFlavor.equals(f); }
                        public Object getTransferData(java.awt.datatransfer.DataFlavor f) { return b; }
                    }, null);
                    DeskUi.toast(this, "Image copied.");
                    return;
                }
                try {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    ImageIO.write(b, "png", bo);
                    DeskActions.saveBytes(this, bo.toByteArray(), "insula_3d_" + DeskActions.stamp() + ".png");
                } catch (Exception e) { DeskUi.info(this, "Couldn't save", DeskUi.friendly(e)); }
            });
        });
    }

    final java.util.List<Movie.Key> keys = new java.util.ArrayList<>();

    /** Renders the keyframe animation (or a full turn) and saves it as an MJPEG AVI. */
    void saveVideo() {
        stopSpin();
        java.util.List<Movie.Key> ks = new java.util.ArrayList<>(keys);
        if (ks.isEmpty()) ks.add(Movie.key(st.cam));
        int w0 = DeskUi.choose(this, "Video", ks.size() == 1 ? "A full turn around the patient from this view." : ks.size() + " keyframes, moving smoothly from one to the next.",
                new String[]{"movie", "movie", "movie"}, ks.size() == 1 ? new String[]{"Quick turn (4 s)", "Smooth turn (8 s)", "Slow turn (12 s)"} : new String[]{"2 s per move", "4 s per move", "6 s per move"});
        if (w0 < 0) return;
        double secs = ks.size() == 1 ? new double[]{4, 8, 12}[w0] : new double[]{2, 4, 6}[w0];
        int fps = 25;
        int n = Movie.frames(ks.size(), secs, fps);
        int[] s = captureSize();
        int vw = s[0] & ~1, vh = s[1] & ~1;
        busyNow = true;
        VrtState base = snapshot();
        File out = new File(Library.exportDir, "Insula 3D video.avi");
        work(() -> {
            String err = null;
            try (Movie.Avi avi = new Movie.Avi(out, vw, vh, fps)) {
                java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(vw, vh, java.awt.image.BufferedImage.TYPE_INT_RGB);
                javax.imageio.ImageWriter jw = javax.imageio.ImageIO.getImageWritersByFormatName("jpeg").next();
                javax.imageio.ImageWriteParam pr = jw.getDefaultWriteParam();
                pr.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
                pr.setCompressionQuality(0.9f);
                for (int i = 0; i < n; i++) {
                    if (i % 5 == 0) stage.busy("Rendering frame " + (i + 1) + " of " + n + "…");
                    Movie.at(ks, i, n, base.cam);
                    int[] px = new CpuVrt(vol, base).render(vw, vh, 1.0);
                    bi.setRGB(0, 0, vw, vh, px, 0, vw);
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    try (javax.imageio.stream.ImageOutputStream ios = javax.imageio.ImageIO.createImageOutputStream(bo)) {
                        jw.setOutput(ios);
                        jw.write(null, new javax.imageio.IIOImage(bi, null, null), pr);
                    }
                    avi.add(bo.toByteArray());
                }
                jw.dispose();
            } catch (Exception e) { err = DeskUi.friendly(e); }
            String fe = err;
            DeskActions.ui(() -> {
                busyNow = false;
                stage.busy(null);
                redraw(false);
                if (fe != null) { DeskUi.info(this, "Couldn't make the video", fe); return; }
                DeskActions.saveExport(this, out, "Insula 3D video.avi");
            });
        });
    }

    void rotationSeries() {
        stopSpin();
        String rotSeries = DicomWriter.newUid();
        double[] rotCam = st.cam.R.clone();
        int[] s = captureSize();
        busyNow = true;
        VrtState base = snapshot();
        work(() -> {
            String err = null;
            int done = 0;
            try {
                for (int i = 0; i < ROT_FRAMES; i++) {
                    stage.busy("Rendering view " + (i + 1) + " of " + ROT_FRAMES + "…");
                    int[] px = new CpuVrt(vol, base).render(s[0], s[1], 1.0);
                    VrtStore.saveCapture(series, px, s[0], s[1], rotSeries, "3D VRT rotation (" + ROT_FRAMES + " views)", 9903, i + 1);
                    base.cam.spin(2 * Math.PI / ROT_FRAMES);
                    done++;
                }
            } catch (Exception e) { err = DeskUi.friendly(e); }
            String fe = err;
            int fd = done;
            DeskActions.ui(() -> {
                System.arraycopy(rotCam, 0, st.cam.R, 0, 9);
                busyNow = false;
                stage.busy(null);
                redraw(false);
                if (fd > 0) DeskViewer.studyChanged(series.study);
                DeskUi.toast(this, fe == null ? "Rotation series added to the study (" + ROT_FRAMES + " images). Scroll through it in the viewer like any series." : "Stopped: " + fe);
            });
        });
    }

    // ---------------- sessions ----------------
    void sessions() {
        if (vol == null) return;
        List<VrtStore.Saved> saved = VrtStore.states(series);
        String[] items = new String[saved.size() + 1], icons = new String[saved.size() + 1];
        items[0] = "Save this session…";
        icons[0] = "plus";
        for (int i = 0; i < saved.size(); i++) { items[i + 1] = saved.get(i).name + "  ·  " + fmt(saved.get(i).created); icons[i + 1] = "save"; }
        int w = DeskUi.choose(this, "Sessions", saved.isEmpty() ? "Sessions are saved inside the study, so they travel with study-set exports." : null, icons, items);
        if (w == 0) saveSession();
        else if (w > 0) sessionMenu(saved.get(w - 1));
    }

    void saveSession() {
        String n = DeskUi.input(this, "Save session", "A name, for example Coronary review.",
                st.name.isEmpty() ? "3D session " + new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new Date()) : st.name);
        if (n == null) return;
        VrtState s = snapshot();
        s.name = n.isEmpty() ? "3D session" : n;
        s.created = System.currentTimeMillis();
        st.name = s.name;
        stage.busy("Saving into the study…");
        work(() -> {
            String err = null;
            try { VrtStore.saveState(series, s, vol); } catch (Exception e) { err = DeskUi.friendly(e); }
            String fe = err;
            DeskActions.ui(() -> {
                stage.busy(null);
                if (fe == null) DeskViewer.studyChanged(series.study);
                DeskUi.toast(this, fe == null ? "Session saved in the study." : "Couldn't save: " + fe);
            });
        });
    }

    void sessionMenu(VrtStore.Saved s) {
        int w = DeskUi.dialog(this, s.name, (JComponent) DeskUi.wrap("Saved " + fmt(s.created)), "Open", "Delete", "Cancel");
        if (w == 0) openState(s);
        else if (w == 1 && DeskUi.confirm(this, "Delete this session?", "It's removed from the study on this computer.", "Delete")) {
            VrtStore.delete(s);
            DeskUi.toast(this, "Session deleted.");
        }
    }

    void openState(VrtStore.Saved s) {
        busyNow = true;
        stage.busy("Opening " + s.name + "…");
        work(() -> {
            String err = null;
            try { VrtStore.loadLabels(s, vol); } catch (Exception e) { err = DeskUi.friendly(e); }
            String fe = err;
            DeskActions.ui(() -> {
                busyNow = false;
                stage.busy(null);
                if (fe != null) { DeskUi.toast(this, "Couldn't open the session: " + fe); return; }
                Seg.Params p = st.params;
                st = VrtState.fromJson(s.json);
                if (st.params == null) st.params = p;
                undo.clear(); undoBytes = 0;
                redraw(false);
                updateQuick();
                DeskUi.toast(this, "Opened “" + s.name + "”.");
            });
        });
    }

    void help() {
        DeskUi.info(this, "3D VRT (Beta)", "Insula separates the scan into tissue classes automatically, then lets you refine them.\n\n"
                + "Rotate: drag. Zoom: mouse wheel. Move: right-drag, middle-drag, or Shift+drag. Double-click: front view.\n\n"
                + "Presets: coronary CTA, vessels, bones, all tissues, lungs, vessel MIP, skin.\n"
                + "Tissues: show or hide each class, set its colour, opacity, and density range, or rerun the automatic separation with other thresholds.\n"
                + "Pick: click a structure to hide it, keep only it, or move it to another class (for example, move the heart chambers out of Vessels).\n"
                + "Cut: drag around a region to remove it, keep only it, or reclassify it, through the full depth as seen from the current view.\n"
                + "Clip: cut slabs from each side. Views: standard directions. Spin: turn continuously (Space). Undo: Ctrl+Z.\n\n"
                + "Capture: save or copy an image, add it to the study, or add a 36-view rotation series.\n"
                + "Sessions: store everything, including your cuts, inside the study and continue later (also on the phone app, through a study set).\n\n"
                + "Automatic separation is designed for contrast CT (for example coronary CTA). It separates tissue types, not individual organs, and can mislabel structures such as dense contrast in veins or unusual anatomy: check the result and correct it with Pick and Cut. MR and other scans use simple intensity bands.\n\n"
                + "On a computer, 3D is drawn by the processor using all its cores. Quality: " + Vol3D.TIER_NAMES[tier] + " (Display › Quality).\n\nNot for primary diagnosis.");
    }
}
