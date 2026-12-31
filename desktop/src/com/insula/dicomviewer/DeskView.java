/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.swing.*;

/**
 * One image viewport (desktop port of the Android DicomView). Mouse: wheel scrolls slices, Ctrl+wheel zooms at the
 * pointer, the left button uses the chosen tool, the right button drags window/level, the middle button pans, and a
 * double-click fits the image. Measurements and annotations are shared with the Android app through AnnStore.
 */
class DeskView extends JComponent {
    static final int T_WL = Ann.T_WL, T_PAN = Ann.T_PAN, T_SCROLL = Ann.T_SCROLL, T_ZOOM = Ann.T_ZOOM, T_LENGTH = Ann.T_LENGTH,
            T_ANGLE = Ann.T_ANGLE, T_COBB = Ann.T_COBB, T_ELLIPSE = Ann.T_ELLIPSE, T_RECT = Ann.T_RECT, T_PROBE = Ann.T_PROBE,
            T_ARROW = Ann.T_ARROW, T_CROSS = Ann.T_CROSS, T_ERASE = Ann.T_ERASE, T_ORBIT = Ann.T_ORBIT, T_CURVE = Ann.T_CURVE,
            T_SELECT = Ann.T_SELECT, T_PTLINE = Ann.T_PTLINE, T_ABC = Ann.T_ABC, T_CIRCLE = Ann.T_CIRCLE, T_FREEHAND = Ann.T_FREEHAND,
            T_PATH = Ann.T_PATH, T_RATIO = Ann.T_RATIO, T_TEXT = Ann.T_TEXT, T_TRI = Ann.T_TRI, T_MAGNIFY = Ann.T_MAGNIFY;
    /** Free rotation: drag round the centre of the viewport (Shift snaps to 15°). */
    static final int T_ROTATE = 40;

    interface Listener {
        /** Another slice is on screen (its picture and number together). */
        void onIndexChanged(DeskView v);
        /** Another slice was asked for (v.target); it's on screen now or once it has been read. */
        default void onIndexRequested(DeskView v) { }
        void onActivated(DeskView v);
        void onWindowChanged(DeskView v);
        void onImageTap(DeskView v, float ix, float iy);
        void onArrowCreated(DeskView v, Ann a);
        void onMeasureDone(DeskView v, Ann a);
        void onMeasureEdited(DeskView v, Ann a);
        void onSelection(DeskView v, Ann a);
        void onImageReady(DeskView v);
        void onContextMenu(DeskView v, MouseEvent e);
        void onInteractionEnd(DeskView v);
        /** One of the A / C / S plane buttons on the viewport was clicked (PlaneProvider.AXIAL…SAGITTAL). */
        default void onPlaneChip(DeskView v, int plane) { }
    }

    /** Raw pointer phases (0 down, 1 move, 2 up) for crosshair, orbit, and curve tools. */
    interface Hook { void onHook(DeskView v, int phase, float ix, float iy, float sx, float sy); }
    Hook hook;
    /** While set, the left button drags the DSA mask (pixel shift) instead of using the tool. */
    Hook shiftHook;

    static final class CrossLine { float x, y, dx, dy, slabHalf; Color color; int plane = -1; }
    final List<CrossLine> crossLines = new ArrayList<>();
    boolean crossVisible = true;
    float[] curve;
    Color accent = DeskUi.ACCENT;
    boolean wlOnRgb;

    SliceProvider prov;
    /** The slice on screen. Its picture, number, position and measurements always belong together. */
    int index;
    /** The slice asked for: the same as index, except while its picture is being read. */
    int target;
    private int shownToken;
    private double loadingSince;
    RawImage img;
    String error;
    BufferedImage bmp, preview;
    double wc = 0, ww = 1;
    boolean wlSet;
    /** The file's VOI LUT in use (index into the image's voiLuts), or -1 for the window wc / ww. */
    int voiLut = -1;
    boolean invert, flipH, flipV, overlay = true, hidePhi, active, showBorder, exporting, cornerInfo = true;
    /** Rotation in degrees, any angle (the Rotate tool turns freely; menus turn by 90°). */
    double rot, rotFree;
    boolean chipPress;
    boolean shiftDown;
    float zoom = 1, panX, panY;
    int tool = T_SCROLL;
    Listener listener;
    String emptyText = "No series loaded. Choose one from the series list.";
    String label;
    String nextText = "";
    final Map<Integer, List<Ann>> anns = new HashMap<>();
    Ann pending;
    int phase;
    Ann selected;
    int dragIdx = -1;
    boolean dragBody, editing, createUndo;
    float[] lastImg;
    static final class Undo { List<Ann> list; List<Ann> copy; }
    final java.util.ArrayDeque<Undo> undo = new java.util.ArrayDeque<>();
    float crossX = Float.NaN, crossY = Float.NaN;
    /** Triangulation marker (image coordinates), or null. */
    float[] triMark;
    /** Magnifier: screen point being magnified while the button is held, or null. */
    float[] magnifyAt;
    float magnifyFactor = 2.5f;
    /** A 1 cm grid over calibrated images. */
    boolean grid;
    /** A vertical scale bar at the right edge of calibrated images (part of the overlay). */
    boolean scaleBar = true;
    /** DICOM overlay planes (60xx) drawn over the image. */
    boolean showOverlays = true;
    /** Automatic vertebra and rib labels for this series (assistive), or null. */
    Spine.Result spine;
    /** Plane buttons (axial, coronal, sagittal) on stacks that can be reformatted; set by the viewer. */
    boolean planeChips;
    /** Current plane: the acquired plane for a series, the reformatted one for MPR; -1 when unknown. */
    int planeNow = -1, planeAcquired = -1;
    final java.awt.geom.Rectangle2D.Float[] chipRects = new java.awt.geom.Rectangle2D.Float[3];
    BufferedImage ovImg;
    RawImage ovFor;

    BufferedImage overlayImage() {
        if (ovFor != img) {
            ovFor = img;
            ovImg = new BufferedImage(img.w, img.h, BufferedImage.TYPE_INT_ARGB);
            int[] px = new int[img.w * img.h];
            for (int i = 0; i < px.length && i < img.overlay.length; i++) if (img.overlay[i] != 0) px[i] = 0xFFFFF59D;
            ovImg.setRGB(0, 0, img.w, img.h, px, 0, img.w);
        }
        return ovImg;
    }
    volatile int loadToken;
    boolean loading, interacting, dirty, touching;
    int scrollDir = 1;
    int previewStep = 1;
    long lastScrollMs;
    boolean scrubbing, scrubEnabled = true;
    boolean showAnnotations = true, showMeasures = true;
    float topInset;
    final List<float[]> refLines = new ArrayList<>();
    final AffineTransform m = new AffineTransform();
    AffineTransform inv = new AffineTransform();
    final float dp = 1f;
    Font text = DeskUi.font(13.5f, Font.BOLD), orientF = DeskUi.font(13f, Font.BOLD);
    static final Color TEXT_C = new Color(0xF2F5F7), ORIENT_C = new Color(0xCC, 0xFF, 0xD2, 0x7A), LINE_C = new Color(0xFFD000),
            SEL_C = new Color(0x4FC3F7), REF_C = new Color(0xFF, 0xD5, 0x4F, 0xDD), CROSS_C = new Color(0x4F, 0xD1, 0xFF, 0xCC), BOX_C = new Color(0, 0, 0, 0xB0);
    // pointer state
    int button;
    float lastX, lastY, scrollAcc, pressX, pressY;
    int dragMode; // 0 tool, 1 window (right), 2 pan (middle)

    DeskView() {
        setOpaque(true);
        setBackground(Color.BLACK);
        setFocusable(true);
        MouseAdapter ma = new MouseAdapter() {
            public void mousePressed(MouseEvent e) { press(e); }
            public void mouseDragged(MouseEvent e) { drag(e); }
            public void mouseReleased(MouseEvent e) { release(e); }
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && tool == T_FREEHAND && pending != null && phase == 1) { finishPolygon(); return; }
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && (tool <= T_ZOOM || tool == T_CROSS || tool == T_SELECT && selected == null)) resetView();
            }
            public void mouseWheelMoved(MouseWheelEvent e) { wheel(e); }
            public void mouseMoved(MouseEvent e) {
                boolean in = inScrubZone(e.getX(), e.getY());
                setCursor(in ? DeskCursors.arrow() : shiftHook != null ? DeskCursors.hand() : cursorFor(tool));
            }
        };
        addMouseListener(ma);
        addMouseMotionListener(ma);
        addMouseWheelListener(ma);
    }

    static Cursor cursorFor(int t) {
        if (t == T_PAN) return DeskCursors.hand();
        if (t == T_WL) return DeskCursors.badge("brightness");
        if (t == T_ZOOM) return DeskCursors.badge("search");
        if (t == T_MAGNIFY) return DeskCursors.badge("magnify");
        if (t == T_ROTATE) return DeskCursors.badge("rotate");
        if (t == T_ERASE) return DeskCursors.badge("eraser");
        if (isDrawTool(t) || t == T_CROSS || t == T_TRI) return DeskCursors.cross();
        return DeskCursors.arrow();   // Stack, Select, and the rest: the plain arrow
    }

    // ---------- data ----------
    void setProvider(SliceProvider p, int start) {
        prov = p;
        // a fused series is drawn in patient coordinates: over another scan it would show uptake that isn't there
        if (fusion != null && !fusion.fits(p)) fusion = null;
        anns.clear();
        pending = null;
        wlSet = false;
        zoom = 1; panX = panY = 0; rot = 0; flipH = flipV = invert = false;
        index = target = 0;
        loadToken++;
        loading = false;
        glide.on = false;
        img = null;
        error = null;
        if (p != null && p.count() > 0) setIndex(start);
        else { error = p != null ? "This series has no viewable images." : null; repaint(); }
    }

    /** Shows another provider for the same images (for example subtracted ones), keeping the frame, zoom and pan. */
    void swapProvider(SliceProvider p, boolean keepWindow) {
        prov = p;
        if (!keepWindow) wlSet = false;
        refresh();
    }

    int count() { return prov == null ? 0 : prov.count(); }

    void setIndex(int i) {
        if (prov == null || prov.count() == 0) return;
        if (i < 0) i = 0;
        if (i >= prov.count()) i = prov.count() - 1;
        if (i != target) { scrollDir = i > target ? 1 : -1; lastScrollMs = System.currentTimeMillis(); }
        target = i;
        dropUnfinished();
        final int tok = ++loadToken;
        if (prov.async()) {
            RawImage r = prov.peek(i);
            if (r != null) { loading = false; show(i, tok, r, null); }
            else {
                if (img == null) index = i;
                if (!loading) loadingSince = DeskTicker.now();
                loading = true;
                final int asked = i;
                final SliceProvider from = prov;
                prov.load(i, new Pending(tok) {
                    public void done(final RawImage r, final Throwable err) {
                        SwingUtilities.invokeLater(() -> {
                            // A slice that was passed while it was read is still shown, under its own number, unless a
                            // later one is already up: a long scroll then keeps moving instead of standing still.
                            if (from != prov || tok <= shownToken || (tok != loadToken && err != null)) return;
                            if (tok == loadToken) loading = false;
                            show(asked, tok, r, err);
                            if (listener != null) listener.onImageReady(DeskView.this);
                        });
                    }
                });
                javax.swing.Timer t = new javax.swing.Timer(SLOW_MS + 20, e -> { if (loading) repaint(); });
                t.setRepeats(false);
                t.start();
            }
        } else {
            loading = false;
            RawImage r = null;
            Throwable err = null;
            try { r = prov.image(i); } catch (Throwable t) { err = t; }
            show(i, tok, r, err);
        }
        repaint();
        if (listener != null) listener.onIndexRequested(this);
    }

    /** A slice that takes longer than this to read is announced on the image. */
    static final int SLOW_MS = 300;

    /** Puts slice i on screen: the one place where the picture and the slice number change, together. */
    private void show(int i, int tok, RawImage r, Throwable err) {
        if (i != index) dropUnfinished();   // belongs to the slice it was being drawn on
        index = i;
        shownToken = tok;
        if (err != null) { img = null; error = DeskUi.friendly(err); dirty = true; }
        else apply(r);
        repaint();
        if (listener != null) listener.onIndexChanged(this);
    }

    /** The same picture in full quality (MPR after a move): nothing else about the view changes. */
    void improve(RawImage rough, RawImage full) {
        if (img != rough) return;
        img = full;
        dirty = true;
        repaint();
    }

    /** Ends a measurement being drawn or edited, before the slice under it changes. */
    private void dropUnfinished() {
        if (pending != null && !pending.done) { removeAnn(pending); pending = null; }
        if (selected != null) { selected = null; notifySel(); }
    }

    abstract class Pending implements Library.Done, Library.Wanted {
        final int tok;
        Pending(int tok) { this.tok = tok; }
        public boolean wanted() { return tok == loadToken; }
    }

    void apply(RawImage r) {
        img = r;
        error = null;
        if (img != null && !wlSet) { double[] d = img.defaultWindow(); wc = d[0]; ww = d[1]; voiLut = img.defaultVoiLut(); wlSet = true; }
        dirty = true;
    }

    void endInteraction() {
        boolean was = interacting;
        interacting = false;
        if (was && previewStep > 1) { dirty = true; repaint(); }
        if (listener != null) listener.onInteractionEnd(this);
    }

    void refresh() { if (prov != null) setIndex(target); }

    void setIndexNow(int i) {
        if (prov == null || prov.count() == 0) return;
        i = Math.max(0, Math.min(prov.count() - 1, i));
        index = target = i;
        shownToken = ++loadToken;
        loading = false;
        try { apply(prov.image(i)); } catch (Throwable t) { img = null; error = t.getMessage(); dirty = true; }
        if (dirty) doRender();
    }

    void setWindow(double c, double w) { wc = c; ww = Math.max(img != null ? img.minWindow() : 1, w); voiLut = -1; wlSet = true; dirty = true; repaint(); }
    void autoWindow() { if (img == null) return; double[] d = img.autoWindow(); setWindow(d[0], d[1]); }
    void defaultWindow() { if (img == null) return; double[] d = img.defaultWindow(); setWindow(d[0], d[1]); voiLut = img.defaultVoiLut(); }
    /** Shows the file's k-th VOI LUT (curve) instead of a window. */
    void useVoiLut(int k) { if (img == null || img.voiLut(k) == null) return; double[] d = img.defaultWindow(); wc = d[0]; ww = d[1]; voiLut = k; wlSet = true; dirty = true; repaint(); }
    /** The VOI LUT to render with: the chosen one when this image has it, else none (the window). */
    GrayLut activeVoiLut(RawImage im) { return im == null ? null : im.voiLut(voiLut); }
    void resetView() {
        // A turned or mirrored image goes straight back: only zoom and pan can be followed by eye.
        if (rot != 0 || flipH || flipV) { glide.on = false; zoom = 1; panX = panY = 0; }
        rot = 0; flipH = flipV = false;
        glideTo(1, 0, 0);
    }

    // ---------- moving to another zoom ----------
    final Motion.Glide glide = new Motion.Glide();
    private final DeskTicker glideTick = new DeskTicker(this::glideStep);

    /** Moves the image to this zoom and pan, over a moment when the system allows motion. */
    void glideTo(float z, float x, float y) {
        if (Motion.reduced || !isShowing()) { glide.on = false; zoom = z; panX = x; panY = y; repaint(); return; }
        glide.begin(DeskTicker.now(), zoom, panX, panY, z, x, y);
        if (glide.on) glideTick.start();
        else { zoom = z; panX = x; panY = y; }
        repaint();
    }

    private void glideStep() {
        if (!glide.on) { glideTick.stop(); return; }
        double[] g = glide.at(DeskTicker.now());
        zoom = (float) g[0]; panX = (float) g[1]; panY = (float) g[2];
        if (!glide.on) glideTick.stop();
        repaint();
    }

    /** Ends the movement at its destination (before a picture is exported). */
    void glideNow() { if (glide.on) { glide.on = false; glideTick.stop(); zoom = (float) glide.z1; panX = (float) glide.x1; panY = (float) glide.y1; } }
    void render() { dirty = true; repaint(); }

    static BufferedImage ensure(BufferedImage b, int w, int h) {
        return b != null && b.getWidth() == w && b.getHeight() == h ? b : new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    }

    /** Windows the image into a bitmap; a reduced preview while the user drags on very large images. */
    void doRender() {
        dirty = false;
        if (img == null) { bmp = null; return; }
        RawImage img = shown();
        long n = (long) img.w * img.h;
        int step = !interacting ? 1 : n > 10_000_000 ? 3 : n > 2_500_000 ? 2 : 1;
        previewStep = step;
        if (step > 1) {
            int pw = Math.max(1, img.w / step), ph = Math.max(1, img.h / step);
            preview = ensure(preview, pw, ph);
            img.render(((DataBufferInt) preview.getRaster().getDataBuffer()).getData(), wc, ww, invert, step, activeVoiLut(img));
            fuse(((DataBufferInt) preview.getRaster().getDataBuffer()).getData(), step);
            return;
        }
        bmp = ensure(bmp, img.w, img.h);
        img.render(((DataBufferInt) bmp.getRaster().getDataBuffer()).getData(), wc, ww, invert, 1, activeVoiLut(img));
        fuse(((DataBufferInt) bmp.getRaster().getDataBuffer()).getData(), 1);
    }

    /** A second series (PET, SPECT…) drawn in colour over this one, or null. */
    Fusion fusion;

    /** "  ·  SUV 4.2" for the fused series at image point (x, y), or "". */
    String fusedValue(float x, float y) {
        if (fusion == null || prov == null) return "";
        double[] p = prov.position(index), o = prov.orientation(index);
        if (p == null || o == null) return "";
        double[] sp = Triangulate.spacing(prov, index, img.colSp, img.rowSp);
        if (sp == null) return "";
        double rx = (x - 0.5) * sp[0], ry = (y - 0.5) * sp[1];   // a pixel's centre is half a pixel in
        try { String v = fusion.valueAt(p[0] + o[0] * rx + o[3] * ry, p[1] + o[1] * rx + o[4] * ry, p[2] + o[2] * rx + o[5] * ry); return v == null ? "" : "  ·  " + v; }
        catch (Exception e) { return ""; }
    }

    void fuse(int[] px, int step) {
        if (fusion == null || prov == null || img == null || img.rgb) return;
        double[] sp = Triangulate.spacing(prov, index, img.colSp, img.rowSp);
        if (sp == null) return;
        try { fusion.blend(px, img.w, img.h, step, prov.position(index), prov.orientation(index), sp[1], sp[0]); } catch (Exception ignored) { }
    }

    /** Display filter (Filters.SMOOTH, SHARPEN, EDGE); measurements always use the original pixels. */
    public int filter;
    RawImage filtSrc, filtOut;
    int filtKind;

    /** The image to draw: the original, or a filtered copy (cached for the current image). */
    RawImage shown() {
        if (filter == 0 || img == null || img.rgb) return img;
        if (filtSrc != img || filtKind != filter) { filtOut = Filters.apply(img, filter); filtSrc = img; filtKind = filter; }
        return filtOut;
    }

    public void setFilter(int f) { filter = f; render(); }

    List<Ann> annotations() {
        Library.SliceRef r = prov == null ? null : prov.ref(index);
        if (r != null) return AnnStore.list(AnnStore.key(r));
        List<Ann> l = anns.get(index);
        if (l == null) { l = new ArrayList<>(); anns.put(index, l); }
        return l;
    }

    void persist() { Library.SliceRef r = prov == null ? null : prov.ref(index); if (r != null) AnnStore.changed(); }
    void notifySel() { if (listener != null) listener.onSelection(this, selected); }
    void removeAnn(Ann a) { for (List<Ann> l : anns.values()) l.remove(a); annotations().remove(a); }
    void clearAnnotations() { anns.clear(); pending = null; undo.clear(); if (selected != null) { selected = null; notifySel(); } repaint(); }

    static boolean isAnnTool(int t) { return isDrawTool(t) || t == T_SELECT || t == T_ERASE; }
    static boolean isDrawTool(int t) { return (t >= T_LENGTH && t <= T_ARROW) || t == T_PTLINE || t == T_ABC || (t >= T_CIRCLE && t <= T_TEXT); }

    void pushUndo() {
        Undo u = new Undo();
        u.list = annotations();
        u.copy = new ArrayList<>();
        for (Ann a : u.list) if (a.done) u.copy.add(a.copy());
        undo.push(u);
        while (undo.size() > 40) undo.removeLast();
    }

    boolean undo() {
        if (undo.isEmpty()) return false;
        Undo u = undo.pop();
        u.list.clear();
        u.list.addAll(u.copy);
        pending = null; phase = 0;
        selected = null;
        notifySel();
        persist();
        repaint();
        return true;
    }

    void deleteSelected() {
        if (selected == null) return;
        pushUndo();
        annotations().remove(selected);
        selected = null;
        notifySel(); persist(); repaint();
    }

    void duplicateSelected() {
        if (selected == null) return;
        pushUndo();
        Ann a = selected.copy();
        float off = img != null ? Math.max(img.w, img.h) * 0.04f : 10;
        for (int k = 0; k + 1 < a.p.length; k += 2) if (!Float.isNaN(a.p[k])) { a.p[k] += off; a.p[k + 1] += off; }
        annotations().add(a);
        selected = a;
        notifySel(); persist(); repaint();
    }

    void setLabel(Ann a, String t) { pushUndo(); a.text = t == null ? "" : t; persist(); notifySel(); repaint(); }

    void clearSlice() {
        if (annotations().isEmpty()) return;
        pushUndo();
        annotations().clear();
        selected = null;
        notifySel(); persist(); repaint();
    }

    String describe(Ann a) { return Measure.describe(img, a); }
    boolean visible(Ann a) { return Ann.isLabel(a.type) ? showAnnotations : showMeasures; }

    /** Screen pixels per image pixel when the image fits the viewport (zoom 1). */
    float fitScale() {
        if (img == null || getWidth() == 0) return 1;
        float iw = img.w, ih = img.h, a = aspect();
        double rr = Math.toRadians(rot), cs = Math.abs(Math.cos(rr)), sn = Math.abs(Math.sin(rr));
        float dw = (float) (iw * cs + ih * a * sn), dh = (float) (iw * sn + ih * a * cs);
        return Math.min(getWidth() / dw, getHeight() / dh);
    }

    /** Zooms so one image pixel covers f screen pixels (1 = actual pixels), keeping the centre. */
    void setPixelZoom(float f) {
        if (img == null) return;
        float nz = Math.max(0.1f, Math.min(60f, f / fitScale()));
        float k = nz / zoom;
        glideTo(nz, panX * k, panY * k);
    }

    float[] map(float[] p) { float[] q = p.clone(); m.transform(q, 0, q, 0, q.length / 2); return q; }
    float mapRadius() { return (float) Math.sqrt(Math.abs(m.getDeterminant())); }

    int[] hitHandle(float sx, float sy) {
        computeMatrix();
        List<Ann> l = annotations();
        int[] best = null;
        double bd = 12 * dp;
        for (int i = l.size() - 1; i >= 0; i--) {
            Ann a = l.get(i);
            if (!a.done || !visible(a) || a.type == T_FREEHAND || a.type == T_PATH) continue;
            float[] q = mapNaN(a.p);
            for (int k = 0; k + 1 < q.length; k += 2) {
                if (Float.isNaN(q[k])) continue;
                double d = Math.hypot(q[k] - sx, q[k + 1] - sy) - (a == selected ? 4 * dp : 0);
                if (d < bd) { bd = d; best = new int[]{i, k / 2}; }
            }
        }
        return best;
    }

    /** Maps points, keeping NaN placeholders as NaN. */
    float[] mapNaN(float[] p) {
        float[] q = new float[p.length];
        for (int k = 0; k + 1 < p.length; k += 2) {
            if (Float.isNaN(p[k])) { q[k] = q[k + 1] = Float.NaN; continue; }
            Point2D r = m.transform(new Point2D.Float(p[k], p[k + 1]), null);
            q[k] = (float) r.getX(); q[k + 1] = (float) r.getY();
        }
        return q;
    }

    static double segDist(float px, float py, float ax, float ay, float bx, float by) {
        double dx = bx - ax, dy = by - ay, L = dx * dx + dy * dy;
        double t = L < 1e-6 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / L));
        return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
    }

    Ann hitBody(float sx, float sy) {
        computeMatrix();
        List<Ann> l = annotations();
        float tol = 8 * dp;
        for (int i = l.size() - 1; i >= 0; i--) {
            Ann a = l.get(i);
            if (!a.done || !visible(a)) continue;
            float[] q = mapNaN(a.p);
            switch (a.type) {
                case T_LENGTH: case T_ARROW: if (segDist(sx, sy, q[0], q[1], q[2], q[3]) < tol) return a; break;
                case T_ANGLE: if (segDist(sx, sy, q[0], q[1], q[2], q[3]) < tol || segDist(sx, sy, q[2], q[3], q[4], q[5]) < tol) return a; break;
                case T_COBB: case T_ABC: if (segDist(sx, sy, q[0], q[1], q[2], q[3]) < tol || (!Float.isNaN(q[4]) && segDist(sx, sy, q[4], q[5], q[6], q[7]) < tol)) return a; break;
                case T_PTLINE: if (segDist(sx, sy, q[0], q[1], q[2], q[3]) < tol || (!Float.isNaN(q[4]) && Math.hypot(q[4] - sx, q[5] - sy) < tol * 1.3f)) return a; break;
                case T_PROBE: case T_TEXT: if (Math.hypot(q[0] - sx, q[1] - sy) < tol * 1.6f) return a; break;
                case T_RATIO: if (segDist(sx, sy, q[0], q[1], q[2], q[3]) < tol || (!Float.isNaN(q[4]) && segDist(sx, sy, q[4], q[5], q[6], q[7]) < tol)) return a; break;
                case T_PATH: for (int k = 0; k + 3 < q.length; k += 2) if (segDist(sx, sy, q[k], q[k + 1], q[k + 2], q[k + 3]) < tol) return a; break;
                case T_FREEHAND: {
                    float[] ip = toImage(sx, sy);
                    if (Measure.inside(a.p, ip[0], ip[1])) return a;
                    for (int k = 0; k + 1 < q.length; k += 2) { int j = (k + 2) % q.length; if (segDist(sx, sy, q[k], q[k + 1], q[j], q[j + 1]) < tol) return a; }
                    break;
                }
                case T_CIRCLE: {
                    float[] c = mapNaN(new float[]{a.p[0], a.p[1]});
                    float r = (float) Math.hypot(q[2] - q[0], q[3] - q[1]);
                    if (Math.hypot(sx - c[0], sy - c[1]) < r + tol) return a;
                    break;
                }
                case T_ELLIPSE: case T_RECT: {
                    float[] ip = toImage(sx, sy);
                    float pad = tol / Math.max(1e-3f, mapRadius());
                    if (ip[0] >= Math.min(a.p[0], a.p[2]) - pad && ip[0] <= Math.max(a.p[0], a.p[2]) + pad
                            && ip[1] >= Math.min(a.p[1], a.p[3]) - pad && ip[1] <= Math.max(a.p[1], a.p[3]) + pad) return a;
                    break;
                }
            }
        }
        return null;
    }

    void setTool(int t) {
        if (pending != null && !pending.done) { removeAnn(pending); if (createUndo && !undo.isEmpty()) undo.pop(); }
        pending = null; phase = 0; createUndo = false;
        if (!isAnnTool(t) && selected != null) { selected = null; notifySel(); }
        tool = t;
        setCursor(cursorFor(t));
        repaint();
    }

    /** Cancels a measurement being drawn, or deselects. Returns true if something was cancelled. */
    boolean cancel() {
        if (pending != null && !pending.done) { removeAnn(pending); if (createUndo && !undo.isEmpty()) undo.pop(); pending = null; phase = 0; createUndo = false; repaint(); return true; }
        if (selected != null) { selected = null; notifySel(); repaint(); return true; }
        return false;
    }

    // ---------- geometry ----------
    float aspect() { return img != null ? (float) img.aspect() : 1f; }

    void computeMatrix() {
        m.setToIdentity();
        if (img == null || getWidth() == 0) { inv = new AffineTransform(); return; }
        float iw = img.w, ih = img.h, a = aspect();
        double rr = Math.toRadians(rot), cs = Math.abs(Math.cos(rr)), sn = Math.abs(Math.sin(rr));
        float dw = (float) (iw * cs + ih * a * sn), dh = (float) (iw * sn + ih * a * cs);
        float fit = Math.min(getWidth() / dw, getHeight() / dh);
        // Applied right-to-left: centre the image, flip and correct the aspect, rotate, scale to fit, then pan.
        m.translate(getWidth() / 2f + panX, getHeight() / 2f + panY);
        m.scale(fit * zoom, fit * zoom);
        m.rotate(Math.toRadians(rot));
        m.scale(flipH ? -1 : 1, (flipV ? -1 : 1) * a);
        m.translate(-iw / 2f, -ih / 2f);
        try { inv = m.createInverse(); } catch (NoninvertibleTransformException e) { inv = new AffineTransform(); }
    }

    float[] toImage(float x, float y) { computeMatrix(); Point2D p = inv.transform(new Point2D.Float(x, y), null); return new float[]{(float) p.getX(), (float) p.getY()}; }
    float[] toScreen(float ix, float iy) { computeMatrix(); Point2D p = m.transform(new Point2D.Float(ix, iy), null); return new float[]{(float) p.getX(), (float) p.getY()}; }

    // ---------- mouse ----------
    void press(MouseEvent e) {
        glide.on = false;   // the hand takes over from where the image is
        requestFocusInWindow();
        int chip = SwingUtilities.isLeftMouseButton(e) ? chipAt(e.getX(), e.getY()) : -1;
        if (chip >= 0) { if (listener != null) { listener.onActivated(this); listener.onPlaneChip(this, chip); } chipPress = true; return; }
        chipPress = false;
        touching = true;
        shiftDown = e.isShiftDown();
        rotFree = rot;
        if (listener != null) listener.onActivated(this);
        // Right-drag adjusts the window, so the context menu opens on release without movement (see release).
        // A Ctrl-click on a one-button Mac mouse is still a menu request.
        if (e.isPopupTrigger() && !SwingUtilities.isRightMouseButton(e)) { if (listener != null) listener.onContextMenu(this, e); return; }
        float x = e.getX(), y = e.getY();
        lastX = pressX = x; lastY = pressY = y; scrollAcc = 0;
        button = e.getButton();
        if (SwingUtilities.isLeftMouseButton(e) && inScrubZone(x, y)) { scrubbing = true; interacting = true; scrubTo(y); return; }
        if (SwingUtilities.isRightMouseButton(e)) { dragMode = 1; return; }
        if (SwingUtilities.isMiddleMouseButton(e)) { dragMode = 2; return; }
        dragMode = 0;
        if (img != null) down(x, y);
    }

    void drag(MouseEvent e) {
        if (chipPress) return;
        shiftDown = e.isShiftDown();
        float x = e.getX(), y = e.getY(), dx = x - lastX, dy = y - lastY;
        if (scrubbing) { scrubTo(y); return; }
        if (dragMode == 1) { if (img != null) windowBy(dx, dy); }
        else if (dragMode == 2) { panX += dx; panY += dy; interacting = true; repaint(); }
        else if (img != null) move(x, y, dx, dy);
        lastX = x; lastY = y;
    }

    void release(MouseEvent e) {
        if (chipPress) { chipPress = false; return; }
        touching = false;
        if (scrubbing) { scrubbing = false; endInteraction(); repaint(); return; }
        if (SwingUtilities.isRightMouseButton(e) && Math.hypot(e.getX() - pressX, e.getY() - pressY) < 3) {
            dragMode = 0;
            if (listener != null) listener.onContextMenu(this, e);
            return;
        }
        if (dragMode == 0 && img != null && SwingUtilities.isLeftMouseButton(e)) up(e.getX(), e.getY());
        dragMode = 0;
        endInteraction();
    }

    void wheel(MouseWheelEvent e) {
        if (listener != null) listener.onActivated(this);
        double r = e.getPreciseWheelRotation();
        if (e.isControlDown() || e.isMetaDown()) {
            float f = (float) Math.pow(1.12, -r);
            // from where the last notch is heading, so quick notches add up
            float z0 = glide.on ? (float) glide.z1 : zoom, x0 = glide.on ? (float) glide.x1 : panX, y0 = glide.on ? (float) glide.y1 : panY;
            float nz = Math.max(0.1f, Math.min(60f, z0 * f)), k = nz / z0;
            float ox = e.getX() - getWidth() / 2f, oy = e.getY() - getHeight() / 2f;
            float tx = ox - (ox - x0) * k, ty = oy - (oy - y0) * k;
            // A trackpad already sends a smooth stream of small steps; only a wheel's notches need filling in.
            if (Math.abs(r) < 0.9) { glide.on = false; zoom = nz; panX = tx; panY = ty; repaint(); }
            else glideTo(nz, tx, ty);
            return;
        }
        if (prov == null) return;
        // Trackpads send many small steps; accumulate them so one notch is one slice.
        scrollAcc += (float) r;
        int step = e.isShiftDown() ? 5 : 1;
        while (Math.abs(scrollAcc) >= 1) { int sg = scrollAcc > 0 ? 1 : -1; setIndex(target + sg * step); scrollAcc -= sg; }
    }

    void zoomAt(float fx, float fy, float f) {
        float nz = Math.max(0.1f, Math.min(60f, zoom * f));
        f = nz / zoom;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        panX = fx - cx - (fx - cx - panX) * f;
        panY = fy - cy - (fy - cy - panY) * f;
        zoom = nz;
        repaint();
    }

    void windowBy(float dx, float dy) {
        if (img.rgb && !wlOnRgb) return;
        double range = Math.max(img.minWindow(), img.modMax() - img.modMin());
        double s = range / Math.max(1, getWidth()) * 1.2;
        interacting = true;
        setWindow(wc - dy * s, ww + dx * s);
        if (listener != null) listener.onWindowChanged(this);
    }

    /** Redraws the edge bar when it starts to fade and until it's dim. One timer: every repaint used to add its own. */
    final javax.swing.Timer barFade = new javax.swing.Timer(25, e -> {
        long since = System.currentTimeMillis() - lastScrollMs;
        if (since >= 900) repaint(getWidth() - 20, 0, 20, getHeight());
        if (since > 1200 || !isShowing()) ((javax.swing.Timer) e.getSource()).stop();
    });

    float scrubTop() { return topInset + 40 * dp; }
    float scrubBottom() { return getHeight() - 70 * dp; }

    boolean inScrubZone(float x, float y) {
        return scrubEnabled && count() > 2 && !hooked() && shiftHook == null && x > getWidth() - 18 * dp && y > scrubTop() && y < scrubBottom();
    }

    void scrubTo(float y) {
        float t = (y - scrubTop()) / Math.max(1, scrubBottom() - scrubTop());
        int i = Math.round(Math.max(0, Math.min(1, t)) * (count() - 1));
        if (i != target) setIndex(i);
        repaint();
    }

    boolean hooked() { return hook != null && (tool == T_CROSS || tool == T_ORBIT || tool == T_CURVE); }

    void down(float x, float y) {
        float[] p = toImage(x, y);
        if (shiftHook != null) { shiftHook.onHook(this, 0, p[0], p[1], x, y); return; }
        if (hooked()) { hook.onHook(this, 0, p[0], p[1], x, y); repaint(); return; }
        boolean midCreate = pending != null && phase == 1;
        if (!midCreate && (isAnnTool(tool) && tool != T_ERASE)) {
            int[] hit = hitHandle(x, y);
            if (hit != null) {
                pushUndo();
                selected = annotations().get(hit[0]);
                dragIdx = hit[1]; dragBody = false; editing = true; lastImg = p;
                notifySel(); repaint();
                return;
            }
            Ann b = hitBody(x, y);
            if (tool == T_SELECT || (b != null && b == selected)) {
                if (b != null) { pushUndo(); selected = b; dragBody = true; dragIdx = -1; editing = true; lastImg = p; }
                else selected = null;
                notifySel(); repaint();
                return;
            }
            if (selected != null) { selected = null; notifySel(); }
        }
        if (!midCreate && isDrawTool(tool)) { pushUndo(); createUndo = true; }
        switch (tool) {
            case T_LENGTH: case T_ELLIPSE: case T_RECT: case T_ARROW:
                pending = new Ann(tool, new float[]{p[0], p[1], p[0], p[1]});
                annotations().add(pending);
                break;
            case T_ANGLE:
                if (pending != null && pending.type == T_ANGLE && phase == 1) { pending.p[4] = p[0]; pending.p[5] = p[1]; }
                else { pending = new Ann(T_ANGLE, new float[]{p[0], p[1], p[0], p[1], p[0], p[1]}); phase = 0; annotations().add(pending); }
                break;
            case T_COBB: case T_ABC:
                if (pending != null && pending.type == tool && phase == 1) { pending.p[4] = pending.p[6] = p[0]; pending.p[5] = pending.p[7] = p[1]; }
                else { pending = new Ann(tool, new float[]{p[0], p[1], p[0], p[1], Float.NaN, Float.NaN, Float.NaN, Float.NaN}); phase = 0; annotations().add(pending); }
                break;
            case T_PTLINE:
                if (pending != null && pending.type == T_PTLINE && phase == 1) { pending.p[4] = p[0]; pending.p[5] = p[1]; }
                else { pending = new Ann(T_PTLINE, new float[]{p[0], p[1], p[0], p[1], Float.NaN, Float.NaN}); phase = 0; annotations().add(pending); }
                break;
            case T_PROBE:
                pending = new Ann(T_PROBE, new float[]{p[0], p[1]});
                annotations().add(pending);
                break;
            case T_CROSS: case T_TRI:
                if (listener != null) listener.onImageTap(this, p[0], p[1]);
                break;
            case T_MAGNIFY: magnifyAt = new float[]{x, y}; break;
            case T_CIRCLE:
                pending = new Ann(T_CIRCLE, new float[]{p[0], p[1], p[0], p[1]});
                annotations().add(pending);
                break;
            case T_FREEHAND: case T_PATH:
                if (tool == T_FREEHAND && pending != null && pending.type == T_FREEHAND && phase == 1) {
                    // Polygon: each click adds a corner; clicking the first corner (or double-clicking) closes it.
                    float[] f0 = mapNaN(new float[]{pending.p[0], pending.p[1]});
                    if (pending.p.length >= 6 && Math.hypot(f0[0] - x, f0[1] - y) < 10 * dp) { finishPolygon(); return; }
                    float[] np = java.util.Arrays.copyOf(pending.p, pending.p.length + 2);
                    np[np.length - 2] = p[0]; np[np.length - 1] = p[1];
                    replacePending(new Ann(T_FREEHAND, np));
                    break;
                }
                pending = new Ann(tool, new float[]{p[0], p[1]});
                annotations().add(pending);
                break;
            case T_RATIO:
                if (pending != null && pending.type == T_RATIO && phase == 1) { pending.p[4] = pending.p[6] = p[0]; pending.p[5] = pending.p[7] = p[1]; }
                else { pending = new Ann(T_RATIO, new float[]{p[0], p[1], p[0], p[1], Float.NaN, Float.NaN, Float.NaN, Float.NaN}); phase = 0; annotations().add(pending); }
                break;
            case T_TEXT:
                pending = new Ann(T_TEXT, new float[]{p[0], p[1]});
                annotations().add(pending);
                break;
        }
        if (pending != null && !midCreate && pending.text.isEmpty() && !nextText.isEmpty() && pending.type != T_ARROW && pending.type != T_ABC && pending.type != T_TEXT) pending.text = nextText;
        repaint();
    }

    void move(float x, float y, float dx, float dy) {
        float[] p = toImage(x, y);
        if (shiftHook != null) { shiftHook.onHook(this, 1, p[0], p[1], x, y); return; }
        if (hooked()) { hook.onHook(this, 1, p[0], p[1], x, y); repaint(); return; }
        if (editing && selected != null) {
            if (dragIdx >= 0) { selected.p[dragIdx * 2] = p[0]; selected.p[dragIdx * 2 + 1] = p[1]; }
            else if (dragBody && lastImg != null) {
                float ddx = p[0] - lastImg[0], ddy = p[1] - lastImg[1];
                for (int k = 0; k + 1 < selected.p.length; k += 2) if (!Float.isNaN(selected.p[k])) { selected.p[k] += ddx; selected.p[k + 1] += ddy; }
                lastImg = p;
            }
            repaint();
            if (listener != null) listener.onMeasureEdited(this, selected);
            return;
        }
        switch (tool) {
            case T_WL: windowBy(dx, dy); return;
            case T_PAN: panX += dx; panY += dy; interacting = true; break;
            case T_SCROLL: {
                interacting = true;
                scrollAcc += dy;
                float step = Math.max(4, Math.min(16, getHeight() / (float) Math.max(10, count())));
                int n = (int) (scrollAcc / step);
                if (n != 0) { scrollAcc -= n * step; setIndex(target + n); }
                break;
            }
            case T_ZOOM: zoomAt(pressX, pressY, (float) Math.exp(-dy / 150.0)); return;
            case T_ROTATE: {
                double cx = getWidth() / 2.0 + panX, cy = getHeight() / 2.0 + panY;
                double a0 = Math.atan2(y - dy - cy, x - dx - cx), a1 = Math.atan2(y - cy, x - cx);
                double d = Math.toDegrees(a1 - a0);
                if (d > 180) d -= 360; if (d < -180) d += 360;
                rotFree += d;
                rot = ((shiftDown ? Math.round(rotFree / 15) * 15 : rotFree) % 360 + 360) % 360;
                if (Math.abs(rot - 360) < 1e-6) rot = 0;
                repaint();
                return;
            }
            case T_LENGTH: case T_ELLIPSE: case T_RECT: case T_ARROW:
                if (pending != null) { pending.p[2] = p[0]; pending.p[3] = p[1]; }
                break;
            case T_ANGLE:
                if (pending != null) {
                    if (phase == 0) { pending.p[2] = pending.p[4] = p[0]; pending.p[3] = pending.p[5] = p[1]; }
                    else { pending.p[4] = p[0]; pending.p[5] = p[1]; }
                }
                break;
            case T_COBB: case T_ABC:
                if (pending != null) { if (phase == 0) { pending.p[2] = p[0]; pending.p[3] = p[1]; } else { pending.p[6] = p[0]; pending.p[7] = p[1]; } }
                break;
            case T_PTLINE:
                if (pending != null) { if (phase == 0) { pending.p[2] = p[0]; pending.p[3] = p[1]; } else { pending.p[4] = p[0]; pending.p[5] = p[1]; } }
                break;
            case T_PROBE: if (pending != null) { pending.p[0] = p[0]; pending.p[1] = p[1]; } break;
            case T_CROSS: case T_TRI: if (listener != null) listener.onImageTap(this, p[0], p[1]); break;
            case T_MAGNIFY: magnifyAt = new float[]{x, y}; break;
            case T_CIRCLE: if (pending != null) { pending.p[2] = p[0]; pending.p[3] = p[1]; } break;
            case T_TEXT: if (pending != null) { pending.p[0] = p[0]; pending.p[1] = p[1]; } break;
            case T_RATIO:
                if (pending != null) { if (phase == 0) { pending.p[2] = p[0]; pending.p[3] = p[1]; } else { pending.p[6] = p[0]; pending.p[7] = p[1]; } }
                break;
            case T_FREEHAND: case T_PATH:
                if (pending != null) {
                    float[] last = mapNaN(new float[]{pending.p[pending.p.length - 2], pending.p[pending.p.length - 1]});
                    if (Math.hypot(last[0] - x, last[1] - y) >= 3 * dp) {
                        float[] np = java.util.Arrays.copyOf(pending.p, pending.p.length + 2);
                        np[np.length - 2] = p[0]; np[np.length - 1] = p[1];
                        replacePending(new Ann(pending.type, np));
                    }
                }
                break;
        }
        repaint();
    }

    /** Swaps the annotation being drawn for a copy with more points (Ann.p has a fixed length). */
    void replacePending(Ann n) {
        n.text = pending.text;
        List<Ann> l = annotations();
        int i = l.indexOf(pending);
        if (i >= 0) l.set(i, n); else l.add(n);
        pending = n;
    }

    /** Thins a drawn path to at most max points, keeping its shape (drops points closer than the average step). */
    static float[] thin(float[] p, int max) {
        int n = p.length / 2;
        if (n <= max) return p;
        float[] o = new float[max * 2];
        for (int k = 0; k < max; k++) { int i = Math.round(k * (n - 1) / (float) (max - 1)); o[2 * k] = p[2 * i]; o[2 * k + 1] = p[2 * i + 1]; }
        return o;
    }

    boolean tiny(float[] p, int a, int b) {
        computeMatrix();
        float[] q = map(new float[]{p[a], p[a + 1], p[b], p[b + 1]});
        return Math.hypot(q[2] - q[0], q[3] - q[1]) < 5 * dp;
    }

    void up(float x, float y) {
        if (shiftHook != null) { float[] p = toImage(x, y); shiftHook.onHook(this, 2, p[0], p[1], x, y); return; }
        if (hooked()) { float[] p = toImage(x, y); hook.onHook(this, 2, p[0], p[1], x, y); repaint(); return; }
        if (magnifyAt != null) { magnifyAt = null; repaint(); }
        if (editing) { editing = false; dragIdx = -1; dragBody = false; persist(); notifySel(); repaint(); if (listener != null && selected != null) listener.onMeasureEdited(this, selected); return; }
        if (tool == T_ERASE) { erase(x, y); return; }
        if (pending == null) return;
        Ann made = pending;
        switch (tool) {
            case T_LENGTH: case T_ELLIPSE: case T_RECT: case T_ARROW:
                if (tiny(pending.p, 0, 2)) removeAnn(pending);
                else { pending.done = true; if (tool == T_ARROW && listener != null) listener.onArrowCreated(this, pending); }
                pending = null;
                break;
            case T_ANGLE:
                if (phase == 0) { if (tiny(pending.p, 0, 2)) { removeAnn(pending); pending = null; } else phase = 1; }
                else { pending.done = true; pending = null; phase = 0; }
                break;
            case T_COBB: case T_ABC:
                if (phase == 0) { if (tiny(pending.p, 0, 2)) { removeAnn(pending); pending = null; } else phase = 1; }
                else { if (tiny(pending.p, 4, 6)) { pending.p[4] = Float.NaN; return; } pending.done = true; pending = null; phase = 0; }
                break;
            case T_PTLINE:
                if (phase == 0) { if (tiny(pending.p, 0, 2)) { removeAnn(pending); pending = null; } else phase = 1; }
                else { pending.done = true; pending = null; phase = 0; }
                break;
            case T_PROBE: pending.done = true; pending = null; break;
            case T_CIRCLE:
                if (tiny(pending.p, 0, 2)) removeAnn(pending); else pending.done = true;
                pending = null;
                break;
            case T_FREEHAND: case T_PATH: {
                if (tool == T_FREEHAND && phase == 1) return;   // polygon still open
                float[] q = mapNaN(pending.p);
                double len = 0;
                for (int k = 0; k + 3 < q.length; k += 2) len += Math.hypot(q[k + 2] - q[k], q[k + 3] - q[k + 1]);
                if (tool == T_FREEHAND && len < 4 * dp) { phase = 1; repaint(); return; }   // a click: start a polygon
                boolean ok = pending.p.length >= (tool == T_FREEHAND ? 6 : 4) && len > 12 * dp;
                if (!ok) { removeAnn(pending); pending = null; break; }
                replacePending(new Ann(pending.type, thin(pending.p, 256)));
                made = pending;
                pending.done = true;
                pending = null;
                break;
            }
            case T_RATIO:
                if (phase == 0) { if (tiny(pending.p, 0, 2)) { removeAnn(pending); pending = null; } else phase = 1; }
                else { if (tiny(pending.p, 4, 6)) { pending.p[4] = Float.NaN; return; } pending.done = true; pending = null; phase = 0; }
                break;
            case T_TEXT:
                pending.done = true;
                if (listener != null) listener.onArrowCreated(this, pending);
                pending = null;
                break;
        }
        if (made.done) { createUndo = false; selected = made; persist(); notifySel(); if (listener != null) listener.onMeasureDone(this, made); }
        else if (pending == null && createUndo) { if (!undo.isEmpty()) undo.pop(); createUndo = false; }
        repaint();
    }

    /** Closes the polygon being clicked (freehand tool) and turns it into a finished ROI. */
    void finishPolygon() {
        if (pending == null || pending.type != T_FREEHAND) return;
        if (pending.p.length < 6) { cancel(); return; }
        pending.done = true;
        Ann made = pending;
        pending = null;
        phase = 0;
        createUndo = false; selected = made; persist(); notifySel();
        if (listener != null) listener.onMeasureDone(this, made);
        repaint();
    }

    void erase(float x, float y) {
        Ann a = null;
        int[] h = hitHandle(x, y);
        if (h != null) a = annotations().get(h[0]);
        if (a == null) a = hitBody(x, y);
        if (a == null) return;
        pushUndo();
        annotations().remove(a);
        if (a == selected) { selected = null; notifySel(); }
        persist();
        repaint();
    }

    // ---------- drawing ----------
    @Override protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        paintView(g, getWidth(), getHeight());
        g.dispose();
    }

    void paintView(Graphics2D c, int W, int H) {
        c.setColor(Color.BLACK);
        c.fillRect(0, 0, W, H);
        computeMatrix();
        if (dirty) doRender();
        BufferedImage shown = previewStep > 1 && preview != null ? preview : bmp;
        DeskUi.aa(c);
        if (shown != null && img != null) {
            AffineTransform t = new AffineTransform(m);
            if (shown == preview) t.scale(img.w / (double) preview.getWidth(), img.h / (double) preview.getHeight());
            boolean smooth = zoom < 3 || shown == preview;
            c.setRenderingHint(RenderingHints.KEY_INTERPOLATION, smooth ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            // Drawn through the graphics transform rather than drawImage(img, transform): the latter is misplaced by some
            // Windows graphics drivers at fractional display scaling.
            Graphics2D gi = (Graphics2D) c.create();
            gi.setRenderingHint(RenderingHints.KEY_INTERPOLATION, smooth ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            gi.transform(t);
            gi.drawImage(shown, 0, 0, null);
            gi.dispose();
            if (showOverlays && img.overlay != null) {
                Graphics2D go = (Graphics2D) c.create();
                go.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                go.transform(new AffineTransform(m));
                go.drawImage(overlayImage(), 0, 0, null);
                go.dispose();
            }
        }
        Stroke thin = new BasicStroke(1f * dp);
        if (img != null && !Float.isNaN(crossX)) {
            float[] q = map(new float[]{crossX, 0, crossX, img.h, 0, crossY, img.w, crossY});
            c.setColor(CROSS_C); c.setStroke(thin);
            line(c, q[0], q[1], q[2], q[3]); line(c, q[4], q[5], q[6], q[7]);
        }
        if (img != null && crossVisible && !crossLines.isEmpty()) drawCross(c);
        if (img != null && curve != null && curve.length >= 2) {
            float[] q = map(curve);
            c.setColor(new Color(0x4DD0E1));
            c.setStroke(new BasicStroke(2 * dp));
            for (int i = 0; i + 3 < q.length; i += 2) line(c, q[i], q[i + 1], q[i + 2], q[i + 3]);
            for (int i = 0; i + 1 < q.length; i += 2) c.fill(new Ellipse2D.Float(q[i] - 4 * dp, q[i + 1] - 4 * dp, 8 * dp, 8 * dp));
        }
        if (img != null && overlay && !refLines.isEmpty()) {
            c.setColor(REF_C);
            c.setStroke(new BasicStroke(1.3f * dp, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{8 * dp, 5 * dp}, 0));
            Stroke dashed = c.getStroke(), dotted = new BasicStroke(1f * dp, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{2 * dp, 4 * dp}, 0);
            for (float[] l : refLines) {
                float[] q = map(new float[]{l[0], l[1], l[2], l[3]});
                boolean end = l.length > 4;   // the first or last slice of the other series
                c.setStroke(end ? dotted : dashed);
                c.setColor(end ? new Color(0xFF, 0xD5, 0x4F, 0x99) : REF_C);
                line(c, q[0], q[1], q[2], q[3]);
            }
        }
        if (img != null && grid) drawGrid(c);
        if (img != null) for (Ann a : annotations()) { if (!visible(a)) continue; drawAnn(c, a); }
        if (img != null && triMark != null && !loading) drawTri(c);
        if (img != null && spine != null && overlay) drawSpine(c);
        if (img != null && magnifyAt != null && shown != null) drawMagnifier(c, shown);

        c.setFont(text);
        FontMetrics fm = c.getFontMetrics();
        float pad = 10 * dp, lh = fm.getHeight() * 1.05f;
        if (prov == null || (img == null && error == null)) drawCentered(c, prov == null ? emptyText : "Loading…", W / 2f, H / 2f);
        else if (error != null) drawCentered(c, error, W / 2f, H / 2f);
        if (overlay && prov != null) {
            if (label != null) shadowText(c, label, pad, topInset + pad + fm.getAscent(), accent);
            if (cornerInfo) drawCorners(c, W, pad, lh);
            if (planeChips && img != null) drawPlaneChips(c, pad, lh);
            if (scaleBar && img != null && !exporting) drawScaleBar(c, W, H);
            if (img != null && img.truncated) {
                String tw = "Incomplete image: the file ends early, the missing part shows black";
                shadowText(c, tw, (W - c.getFontMetrics().stringWidth(tw)) / 2f, topInset + pad + 2.2f * lh, new Color(255, 183, 77));
            }
            float by = H - pad;
            if (img != null && !img.rgb && activeVoiLut(img) != null) segs(c, pad, by, false, "VOI LUT: ", img.voiLutName(voiLut));
            else if (img != null && !img.rgb) {
                segs(c, pad, by, false, "WW: ", img.windowText(ww));
                segs(c, pad, by - lh, false, "WL: ", img.windowText(wc));
            }
            segs(c, W - pad, by, true, "IM: ", String.valueOf(index + 1), "/" + prov.count());
            segs(c, W - pad, by - lh, true, "SE: ", String.valueOf(prov.seriesNumber()));
            String si = prov.count() > 0 ? prov.sliceInfo(index) : "";
            Color dim = new Color(242, 245, 247, 175);
            if (!si.isEmpty()) shadowText(c, si, pad, by - 2 * lh, dim);
            if (Math.abs(zoom - 1) > 0.01f || invert || rot != 0) {
                String z = (Math.round(zoom * 100) + "%") + (invert ? "  Inv" : "") + (rot != 0 ? "  " + Math.round(rot) + "°" : "");
                shadowText(c, z, W - pad - fm.stringWidth(z), by - 2 * lh, dim);
            }
            if (img != null) drawOrientation(c, W, H, lh);
            if (loading && img != null && !exporting && DeskTicker.now() - loadingSince >= SLOW_MS) {
                String lt = "Loading image " + (target + 1) + "…";
                shadowText(c, lt, (W - fm.stringWidth(lt)) / 2f, topInset + pad + 3.4f * lh, TEXT_C);
            }
            Set<Integer> keys = prov.keyImages();
            if (keys != null && keys.contains(index)) {
                c.setFont(orientF);
                String k = "★ Key image";
                shadowText(c, k, (W - c.getFontMetrics().stringWidth(k)) / 2f, topInset + pad + lh, ORIENT_C);
                c.setFont(text);
            }
        }
        if (overlay && !exporting && prov != null && count() > 2 && scrubEnabled && !hooked()) {
            float x = W - 7 * dp, t0 = scrubTop(), t1 = scrubBottom();
            long since = System.currentTimeMillis() - lastScrollMs;
            // lit while scrolling, then fades
            float hot = scrubbing || since < 900 ? 1 : Motion.reduced ? 0 : Math.max(0, 1 - (since - 900) / 250f);
            c.setStroke(new BasicStroke(3 * dp, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            c.setColor(new Color(255, 255, 255, 45 + Math.round(65 * hot)));
            line(c, x, t0, x, t1);
            float ty = t0 + (t1 - t0) * target / (float) (count() - 1);
            c.setStroke(new BasicStroke(6 * dp, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            c.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 120 + Math.round(135 * hot)));
            line(c, x, ty - 10 * dp, x, ty + 10 * dp);
            if (hot > 0 && !scrubbing && !barFade.isRunning()) { barFade.setInitialDelay((int) Math.max(1, 900 - since)); barFade.start(); }
        }
        if (showBorder && active && !exporting) {
            c.setColor(accent);
            c.setStroke(new BasicStroke(2f * dp));
            c.draw(new RoundRectangle2D.Float(1 * dp, 1 * dp, W - 2 * dp, H - 2 * dp, 8 * dp, 8 * dp));
        }
    }

    /** Patient details at top left and study details at top right (hidden in teacher mode or on anonymous exports). */
    /** A small row of plane buttons under the patient details: the lit one is shown; the acquired plane is marked. */
    void drawPlaneChips(Graphics2D c, float pad, float lh) {
        int n = 0;
        if (cornerInfo && !hidePhi) for (String s : prov.patientLines()) if (s != null && !s.trim().isEmpty()) n++;
        float y = topInset + pad + (n + (label != null ? 1 : 0)) * lh + 8 * dp, x = pad, w = 26 * dp, h = 22 * dp;
        Font f0 = c.getFont();
        c.setFont(DeskUi.font(11.5f * dp, Font.BOLD));
        FontMetrics fm = c.getFontMetrics();
        String[] tx = {"A", "C", "S"};
        for (int i = 0; i < 3; i++) {
            java.awt.geom.Rectangle2D.Float r = new java.awt.geom.Rectangle2D.Float(x + i * (w + 4 * dp), y, w, h);
            chipRects[i] = r;
            boolean on = i == planeNow;
            c.setColor(on ? DeskUi.ACCENT : new Color(20, 20, 22, 190));
            c.fill(new java.awt.geom.RoundRectangle2D.Float(r.x, r.y, r.width, r.height, 7 * dp, 7 * dp));
            c.setColor(on ? DeskUi.ACCENT : new Color(255, 255, 255, 70));
            c.draw(new java.awt.geom.RoundRectangle2D.Float(r.x, r.y, r.width, r.height, 7 * dp, 7 * dp));
            c.setColor(Color.WHITE);
            c.drawString(tx[i], r.x + (w - fm.stringWidth(tx[i])) / 2, r.y + (h + fm.getAscent() - fm.getDescent()) / 2);
            if (i == planeAcquired) { c.setColor(new Color(0xFFD54F)); c.fill(new Ellipse2D.Float(r.x + w - 6 * dp, r.y + 2 * dp, 4 * dp, 4 * dp)); }
        }
        c.setFont(f0);
    }

    int chipAt(float x, float y) {
        if (!planeChips || img == null) return -1;
        for (int i = 0; i < 3; i++) if (chipRects[i] != null && chipRects[i].contains(x, y)) return i;
        return -1;
    }

    void drawCorners(Graphics2D c, int W, float pad, float lh) {
        Color dim = new Color(242, 245, 247, 200);
        float y = topInset + pad + c.getFontMetrics().getAscent() + (label != null ? lh : 0);
        if (!hidePhi) for (String s : prov.patientLines()) { if (s == null || s.trim().isEmpty()) continue; shadowText(c, s, pad, y, dim); y += lh; }
        y = topInset + pad + c.getFontMetrics().getAscent();
        for (String s : prov.studyLines()) {
            if (s == null || s.trim().isEmpty()) continue;
            String t = s.trim();
            shadowText(c, t, W - pad - c.getFontMetrics().stringWidth(t) - 12 * dp, y, dim);
            y += lh;
        }
    }

    static void line(Graphics2D c, float x1, float y1, float x2, float y2) { c.draw(new Line2D.Float(x1, y1, x2, y2)); }

    static final Color TRI_C = new Color(0x76FF03), GRID_C = new Color(255, 255, 255, 60);

    /** The triangulation point: a ring with a gap at the centre, so the anatomy under it stays visible. */
    void drawTri(Graphics2D c) {
        float[] q = map(triMark);
        float r = 11 * dp, arm = 22 * dp;
        c.setStroke(new BasicStroke(3.2f * dp));
        c.setColor(new Color(0, 0, 0, 150));
        c.draw(new Ellipse2D.Float(q[0] - r, q[1] - r, 2 * r, 2 * r));
        c.setStroke(new BasicStroke(1.6f * dp));
        c.setColor(TRI_C);
        c.draw(new Ellipse2D.Float(q[0] - r, q[1] - r, 2 * r, 2 * r));
        line(c, q[0] - arm, q[1], q[0] - r + 3 * dp, q[1]); line(c, q[0] + r - 3 * dp, q[1], q[0] + arm, q[1]);
        line(c, q[0], q[1] - arm, q[0], q[1] - r + 3 * dp); line(c, q[0], q[1] + r - 3 * dp, q[0], q[1] + arm);
    }

    /** Lines every centimetre, over images with pixel spacing. */
    /** Vertical bar with end ticks and its length (1 mm to 50 cm), at most a fifth of the viewport tall. */
    void drawScaleBar(Graphics2D c, int W, int H) {
        double sy = Measure.sy(img);
        if (sy <= 0) return;
        float[] q = map(new float[]{0, 0, 0, (float) (10 / sy)});
        double pxPerMm = Math.hypot(q[2] - q[0], q[3] - q[1]) / 10;
        double mm = Measure.scaleBarMm(pxPerMm, H * 0.2);
        if (mm <= 0) return;
        // Below the right-edge orientation letter and above the corner text.
        float len = (float) (mm * pxPerMm), x = W - 14 * dp, y1 = H * 0.72f, y0 = y1 - len, t = 5 * dp;
        for (int pass = 0; pass < 2; pass++) {
            c.setColor(pass == 0 ? new Color(0, 0, 0, 150) : new Color(255, 255, 255, 220));
            c.setStroke(new BasicStroke((pass == 0 ? 3.2f : 1.4f) * dp));
            line(c, x, y0, x, y1); line(c, x - t, y0, x, y0); line(c, x - t, y1, x, y1);
            for (int k = 1; k < 10 && mm >= 10; k++) { float yy = y0 + len * k / 10f; line(c, x - t * (k == 5 ? 0.8f : 0.45f), yy, x, yy); }
        }
        String s = Measure.scaleLabel(mm) + Measure.calibNote(img);
        Font f = c.getFont();
        c.setFont(f.deriveFont(f.getSize2D() * 0.85f));
        FontMetrics fm = c.getFontMetrics();
        shadowText(c, s, x - fm.stringWidth(s) + 2 * dp, y1 + fm.getAscent() + 3 * dp, new Color(255, 255, 255, 220));
        c.setFont(f);
    }

    /** Vertebra names beside the bodies the image passes through, and rib names where ribs cross it. */
    void drawSpine(Graphics2D c) {
        double[] pos = prov.position(index), or = prov.orientation(index);
        Library.SliceRef ref = prov.ref(index);
        double thick = ref != null ? ref.geo().thick : 1;
        java.util.List<Object[]> ls = Spine.labelsOn(spine, pos, or, img.rowSp, img.colSp, thick);
        if (ls.isEmpty()) return;
        Font f0 = c.getFont();
        c.setFont(DeskUi.font(Math.max(11, 12.5f * dp), Font.BOLD));
        FontMetrics fm = c.getFontMetrics();
        for (Object[] l : ls) {
            float[] q = map(new float[]{(Float) l[0], (Float) l[1]});
            String t = (String) l[2];
            boolean vert = (Boolean) l[3];
            Color col = vert ? new Color(0xFFD54F) : t.startsWith("L") ? new Color(0x4DD0E1) : new Color(0xF48FB1);
            float x = vert ? q[0] - fm.stringWidth(t) - 18 * dp : q[0] + 6 * dp, y = q[1] + fm.getAscent() / 3f;
            c.setColor(new Color(0, 0, 0, 160));
            c.fill(new java.awt.geom.RoundRectangle2D.Float(x - 4 * dp, y - fm.getAscent() - 1, fm.stringWidth(t) + 8 * dp, fm.getHeight() + 1, 6 * dp, 6 * dp));
            c.setColor(col);
            c.drawString(t, x, y);
            c.fill(new Ellipse2D.Float(q[0] - 2.5f * dp, q[1] - 2.5f * dp, 5 * dp, 5 * dp));
            if (vert) c.drawLine((int) (x + fm.stringWidth(t) + 4 * dp), (int) q[1], (int) q[0], (int) q[1]);
        }
        c.setFont(f0);
    }

    void drawGrid(Graphics2D c) {
        double sx = Measure.sx(img), sy = Measure.sy(img);
        if (sx <= 0 || sy <= 0) return;
        double stepX = 10 / sx, stepY = 10 / sy;
        c.setColor(GRID_C);
        c.setStroke(new BasicStroke(1f));
        for (double x = 0; x <= img.w; x += stepX) { float[] q = map(new float[]{(float) x, 0, (float) x, img.h}); line(c, q[0], q[1], q[2], q[3]); }
        for (double y = 0; y <= img.h; y += stepY) { float[] q = map(new float[]{0, (float) y, img.w, (float) y}); line(c, q[0], q[1], q[2], q[3]); }
    }

    /** A round loupe under the pointer, magnifying the image (not the overlays). */
    void drawMagnifier(Graphics2D c, BufferedImage shown) {
        float mx = magnifyAt[0], my = magnifyAt[1], r = Math.max(70, Math.min(getWidth(), getHeight()) * 0.16f);
        Shape circle = new Ellipse2D.Float(mx - r, my - r, 2 * r, 2 * r);
        Graphics2D g = (Graphics2D) c.create();
        g.setClip(circle);
        g.setColor(Color.BLACK);
        g.fill(circle);
        AffineTransform t = new AffineTransform();
        t.translate(mx, my);
        t.scale(magnifyFactor, magnifyFactor);
        t.translate(-mx, -my);
        t.concatenate(m);
        if (shown == preview) t.scale(img.w / (double) preview.getWidth(), img.h / (double) preview.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.transform(t);
        g.drawImage(shown, 0, 0, null);
        g.dispose();
        c.setStroke(new BasicStroke(2f * dp));
        c.setColor(new Color(255, 255, 255, 200));
        c.draw(circle);
        String z = String.format(java.util.Locale.ROOT, "×%.1f", magnifyFactor);
        shadowText(c, z, mx - c.getFontMetrics().stringWidth(z) / 2f, my + r - 8 * dp, TEXT_C);
    }

    void shadowText(Graphics2D c, String s, float x, float y, Color col) {
        c.setColor(new Color(0, 0, 0, Math.min(255, col.getAlpha())));
        c.drawString(s, x + 1, y + 1);
        c.drawString(s, x - 0.6f, y - 0.6f);
        c.setColor(col);
        c.drawString(s, x, y);
    }

    float[] crossCenterScreen() {
        if (crossLines.isEmpty() || img == null) return null;
        computeMatrix();
        return map(new float[]{crossLines.get(0).x, crossLines.get(0).y});
    }

    void drawCross(Graphics2D c) {
        float big = (img.w + img.h) * 2f;
        float gap = 14 * dp, grip = Math.min(getWidth(), getHeight()) * 0.36f;
        for (CrossLine l : crossLines) {
            float[] q = map(new float[]{l.x, l.y, l.x + l.dx, l.y + l.dy});
            float sx = q[2] - q[0], sy = q[3] - q[1];
            float len = (float) Math.hypot(sx, sy);
            if (len < 1e-4) continue;
            sx /= len; sy /= len;
            c.setColor(new Color(l.color.getRed(), l.color.getGreen(), l.color.getBlue(), 230));
            c.setStroke(new BasicStroke(1.4f * dp));
            line(c, q[0] + sx * gap, q[1] + sy * gap, q[0] + sx * big, q[1] + sy * big);
            line(c, q[0] - sx * gap, q[1] - sy * gap, q[0] - sx * big, q[1] - sy * big);
            c.setColor(l.color);
            c.fill(new Ellipse2D.Float(q[0] + sx * grip - 5 * dp, q[1] + sy * grip - 5 * dp, 10 * dp, 10 * dp));
            c.fill(new Ellipse2D.Float(q[0] - sx * grip - 5 * dp, q[1] - sy * grip - 5 * dp, 10 * dp, 10 * dp));
            if (l.slabHalf > 0.5f) {
                float[] off = map(new float[]{l.x - l.dy * l.slabHalf, l.y + l.dx * l.slabHalf, l.x + l.dy * l.slabHalf, l.y - l.dx * l.slabHalf});
                c.setColor(new Color(l.color.getRed(), l.color.getGreen(), l.color.getBlue(), 150));
                c.setStroke(new BasicStroke(1.4f * dp, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{6 * dp, 6 * dp}, 0));
                for (int k = 0; k < 4; k += 2) line(c, off[k] - sx * big, off[k + 1] - sy * big, off[k] + sx * big, off[k + 1] + sy * big);
            }
        }
        c.setStroke(new BasicStroke(1.4f * dp));
        c.setColor(new Color(255, 255, 255, 0xCC));
        float[] ctr = map(new float[]{crossLines.get(0).x, crossLines.get(0).y});
        c.draw(new Ellipse2D.Float(ctr[0] - gap * 0.6f, ctr[1] - gap * 0.6f, gap * 1.2f, gap * 1.2f));
    }

    void segs(Graphics2D c, float x, float y, boolean right, String lab, String value, String... suffix) {
        FontMetrics fm = c.getFontMetrics();
        String suf = suffix.length > 0 ? suffix[0] : "";
        float w = fm.stringWidth(lab) + fm.stringWidth(value) + fm.stringWidth(suf);
        float x0 = right ? x - w - (count() > 2 && !exporting ? 12 * dp : 0) : x;
        shadowText(c, lab, x0, y, TEXT_C);
        x0 += fm.stringWidth(lab);
        shadowText(c, value, x0, y, DeskUi.VALUE);
        x0 += fm.stringWidth(value);
        if (!suf.isEmpty()) shadowText(c, suf, x0, y, TEXT_C);
    }

    void drawCentered(Graphics2D c, String s, float x, float y) {
        c.setFont(DeskUi.font(14.5f, Font.PLAIN));
        FontMetrics fm = c.getFontMetrics();
        float maxW = Math.min(520, getWidth() - 24 * dp);
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String w : s.split(" ")) {
            if (fm.stringWidth(cur + " " + w) > maxW && cur.length() > 0) { lines.add(cur.toString()); cur = new StringBuilder(w); }
            else { if (cur.length() > 0) cur.append(' '); cur.append(w); }
        }
        lines.add(cur.toString());
        float lh = fm.getHeight() * 1.2f;
        float y0 = y - (lines.size() - 1) * lh / 2;
        for (String l : lines) { shadowText(c, l, x - fm.stringWidth(l) / 2f, y0, DeskUi.SUB); y0 += lh; }
        c.setFont(text);
    }

    void label(Graphics2D c, List<String> lines, float x, float y) {
        Font of = c.getFont();
        c.setFont(text);
        FontMetrics fm = c.getFontMetrics();
        float lh = fm.getHeight(), w = 0;
        for (String s : lines) w = Math.max(w, fm.stringWidth(s));
        x = Math.max(4 * dp, Math.min(getWidth() - w - 8 * dp, x));
        float top = topInset + lh + 8 * dp, bottom = getHeight() - lh * 3.6f - (lines.size() - 1) * lh - 10 * dp;
        y = Math.max(top, Math.min(Math.max(top, bottom), y));
        c.setColor(BOX_C);
        c.fill(new RoundRectangle2D.Float(x - 4 * dp, y - fm.getAscent() - 2 * dp, w + 8 * dp, (lines.size() - 1) * lh + fm.getAscent() + fm.getDescent() + 4 * dp, 6, 6));
        c.setColor(TEXT_C);
        for (String s : lines) { c.drawString(s, x, y); y += lh; }
        c.setFont(of);
    }

    void label(Graphics2D c, String s, float x, float y) { List<String> l = new ArrayList<>(); l.add(s); label(c, l, x, y); }

    void drawAnn(Graphics2D c, Ann a) {
        float[] q = mapNaN(a.p);
        float o = 10 * dp;
        boolean sel = a == selected;
        Stroke L = new BasicStroke(sel ? 2.4f * dp : 1.6f * dp, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        c.setStroke(L);
        c.setColor(sel ? SEL_C : LINE_C);
        Color col = c.getColor();
        switch (a.type) {
            case T_LENGTH:
                line(c, q[0], q[1], q[2], q[3]);
                dot(c, q[0], q[1], 2.5f); dot(c, q[2], q[3], 2.5f);
                label(c, (a.text.isEmpty() ? "" : a.text + " ") + Measure.fmtLen(img, a.p[0], a.p[1], a.p[2], a.p[3]), q[2] + o, q[3] + o);
                break;
            case T_PTLINE: {
                float ux = q[2] - q[0], uy = q[3] - q[1];
                float len = (float) Math.hypot(ux, uy);
                if (len > 1e-3f) { float ex = ux / len * 40 * dp, ey = uy / len * 40 * dp; line(c, q[0] - ex, q[1] - ey, q[2] + ex, q[3] + ey); }
                dot(c, q[0], q[1], 2.5f); dot(c, q[2], q[3], 2.5f);
                if (!Float.isNaN(q[4])) {
                    float[] f = Measure.foot(q[0], q[1], q[2], q[3], q[4], q[5]);
                    c.setStroke(new BasicStroke(((BasicStroke) L).getLineWidth(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{6 * dp, 4 * dp}, 0));
                    line(c, q[4], q[5], f[0], f[1]);
                    c.setStroke(L);
                    dot(c, q[4], q[5], 3.5f);
                    label(c, (a.text.isEmpty() ? "" : a.text + " ") + Measure.ptLineText(img, a.p), q[4] + o, q[5] + o);
                } else if (!a.done) label(c, a.text.isEmpty() ? "Now click the point" : a.text + ": now click the point", q[2] + o, q[3] + o);
                break;
            }
            case T_ABC:
                line(c, q[0], q[1], q[2], q[3]);
                label(c, "A " + Measure.fmtLen(img, a.p[0], a.p[1], a.p[2], a.p[3]), q[2] + o, q[3] + o);
                c.setColor(col);
                if (!Float.isNaN(q[4])) {
                    line(c, q[4], q[5], q[6], q[7]);
                    String v = Measure.abcVolume(img, a);
                    List<String> lines = new ArrayList<>();
                    lines.add("B " + Measure.fmtLen(img, a.p[4], a.p[5], a.p[6], a.p[7]));
                    if (!v.isEmpty()) lines.add(v);
                    label(c, lines, q[6] + o, q[7] + o);
                } else if (!a.done) label(c, "Now draw B at right angles", (q[0] + q[2]) / 2 + o, (q[1] + q[3]) / 2 + o);
                break;
            case T_ARROW: {
                line(c, q[0], q[1], q[2], q[3]);
                double ang = Math.atan2(q[1] - q[3], q[0] - q[2]);
                float hl = 12 * dp;
                line(c, q[0], q[1], (float) (q[0] - hl * Math.cos(ang - 0.45)), (float) (q[1] - hl * Math.sin(ang - 0.45)));
                line(c, q[0], q[1], (float) (q[0] - hl * Math.cos(ang + 0.45)), (float) (q[1] - hl * Math.sin(ang + 0.45)));
                if (!a.text.isEmpty()) label(c, a.text, q[2] + 4 * dp, q[3] + o);
                break;
            }
            case T_ANGLE:
                line(c, q[0], q[1], q[2], q[3]);
                if (phase == 1 || a.done) {
                    line(c, q[2], q[3], q[4], q[5]);
                    if (a.p[4] != a.p[2] || a.p[5] != a.p[3]) label(c, String.format("%.1f°", Measure.angleAt(img, a.p[0], a.p[1], a.p[2], a.p[3], a.p[4], a.p[5])), q[2] + o, q[3] + o);
                }
                break;
            case T_COBB:
                line(c, q[0], q[1], q[2], q[3]);
                if (!Float.isNaN(q[4])) {
                    line(c, q[4], q[5], q[6], q[7]);
                    if (a.p[4] != a.p[6] || a.p[5] != a.p[7]) label(c, String.format("Cobb %.1f°", Measure.cobb(img, a.p)), (q[4] + q[6]) / 2 + o, (q[5] + q[7]) / 2 + o);
                } else if (!a.done) label(c, "Now draw the second line", (q[0] + q[2]) / 2 + o, (q[1] + q[3]) / 2 + o);
                break;
            case T_CIRCLE: {
                float[] b = Measure.circleBox(img, a.p);
                c.draw(m.createTransformedShape(new Ellipse2D.Float(b[0], b[1], b[2] - b[0], b[3] - b[1])));
                dot(c, q[0], q[1], 1.5f);
                float[] e = map(new float[]{b[2], (b[1] + b[3]) / 2});
                label(c, Measure.roiStats(img, a), Math.max(e[0], q[2]) + 4 * dp, q[1] + o);
                break;
            }
            case T_FREEHAND: case T_PATH: {
                java.awt.geom.Path2D.Float path = new java.awt.geom.Path2D.Float();
                for (int k = 0; k + 1 < q.length; k += 2) { if (k == 0) path.moveTo(q[0], q[1]); else path.lineTo(q[k], q[k + 1]); }
                if (a.type == T_FREEHAND && a.done) path.closePath();
                c.draw(path);
                float lx = q[q.length - 2], ly = q[q.length - 1];
                if (a.type == T_FREEHAND) {
                    if (a.done) {
                        java.awt.geom.Rectangle2D bb = path.getBounds2D();
                        List<String> st = new ArrayList<>(Measure.polygonStats(img, a.p));
                        if (!a.text.isEmpty()) st.add(0, a.text);
                        label(c, st, (float) bb.getMaxX() + 4 * dp, (float) bb.getMaxY() + o);
                    }
                } else label(c, (a.text.isEmpty() ? "" : a.text + " ") + Measure.pathLength(img, a.p), lx + o, ly + o);
                break;
            }
            case T_RATIO:
                line(c, q[0], q[1], q[2], q[3]);
                dot(c, q[0], q[1], 2.5f); dot(c, q[2], q[3], 2.5f);
                shadowText(c, "1", (q[0] + q[2]) / 2 + 6 * dp, (q[1] + q[3]) / 2 - 6 * dp, col);
                if (!Float.isNaN(q[4])) {
                    line(c, q[4], q[5], q[6], q[7]);
                    dot(c, q[4], q[5], 2.5f); dot(c, q[6], q[7], 2.5f);
                    shadowText(c, "2", (q[4] + q[6]) / 2 + 6 * dp, (q[5] + q[7]) / 2 - 6 * dp, col);
                    if (a.p[4] != a.p[6] || a.p[5] != a.p[7]) label(c, (a.text.isEmpty() ? "Ratio " : a.text + " ") + Measure.ratioText(img, a.p), q[6] + o, q[7] + o);
                } else if (!a.done) label(c, a.text.equals("CTR") ? "Now draw the chest width" : "Now draw the second line", (q[0] + q[2]) / 2 + o, (q[1] + q[3]) / 2 + o);
                break;
            case T_TEXT:
                if (!a.text.isEmpty()) {
                    Font of = c.getFont();
                    c.setFont(DeskUi.font(15f, Font.BOLD));
                    shadowText(c, a.text, q[0], q[1], sel ? SEL_C : LINE_C);
                    c.setFont(of);
                } else dot(c, q[0], q[1], 3f);
                break;
            case T_ELLIPSE: case T_RECT: {
                float x0 = Math.min(a.p[0], a.p[2]), y0 = Math.min(a.p[1], a.p[3]), w = Math.abs(a.p[2] - a.p[0]), h = Math.abs(a.p[3] - a.p[1]);
                Shape s = a.type == T_ELLIPSE ? new Ellipse2D.Float(x0, y0, w, h) : new Rectangle2D.Float(x0, y0, w, h);
                c.draw(m.createTransformedShape(s));
                label(c, Measure.roiStats(img, a), Math.max(q[0], q[2]) + 4 * dp, Math.max(q[1], q[3]) + o);
                break;
            }
            case T_PROBE:
                line(c, q[0] - 6 * dp, q[1], q[0] + 6 * dp, q[1]);
                line(c, q[0], q[1] - 6 * dp, q[0], q[1] + 6 * dp);
                label(c, Measure.valueAt(img, a.p[0], a.p[1]) + fusedValue(a.p[0], a.p[1]), q[0] + o, q[1] - o);
                break;
        }
        if (sel && a.type != T_FREEHAND && a.type != T_PATH) {
            for (int k = 0; k + 1 < q.length; k += 2) {
                if (Float.isNaN(q[k])) continue;
                Ellipse2D e = new Ellipse2D.Float(q[k] - 5 * dp, q[k + 1] - 5 * dp, 10 * dp, 10 * dp);
                c.setColor(Color.WHITE); c.fill(e);
                c.setColor(SEL_C); c.setStroke(new BasicStroke(2f)); c.draw(e);
            }
        }
    }

    void dot(Graphics2D c, float x, float y, float r) { c.draw(new Ellipse2D.Float(x - r * dp, y - r * dp, 2 * r * dp, 2 * r * dp)); }

    static String letters(double ix, double iy, double[] o, String[] po) { return o != null ? Measure.letters(ix, iy, o) : Measure.letters(ix, iy, po); }

    void drawOrientation(Graphics2D c, int W, int H, float lh) {
        double[] o = prov.orientation(index);
        String[] po = o == null ? img.patientOrient : null;
        if (o == null && po == null) return;
        Point2D vx = inv.deltaTransform(new Point2D.Float(1, 0), null), vy = inv.deltaTransform(new Point2D.Float(0, 1), null);
        double sx = Measure.sx(img), sy = Measure.sy(img);
        double kx = sx > 0 ? sx : 1, ky = sy > 0 ? sy : 1;
        String right = letters(vx.getX() * kx, vx.getY() * ky, o, po), bottom = letters(vy.getX() * kx, vy.getY() * ky, o, po);
        String left = letters(-vx.getX() * kx, -vx.getY() * ky, o, po), top = letters(-vy.getX() * kx, -vy.getY() * ky, o, po);
        c.setFont(orientF);
        FontMetrics fm = c.getFontMetrics();
        shadowText(c, top, (W - fm.stringWidth(top)) / 2f, topInset + fm.getAscent() + 8 * dp, ORIENT_C);
        shadowText(c, bottom, (W - fm.stringWidth(bottom)) / 2f, H - 10 * dp - lh * 2.2f, ORIENT_C);
        shadowText(c, left, 6 * dp, H / 2f, ORIENT_C);
        shadowText(c, right, W - 6 * dp - fm.stringWidth(right) - (count() > 2 ? 14 * dp : 0), H / 2f, ORIENT_C);
        c.setFont(text);
    }

    /** Renders what the user sees (optionally without patient identifiers) at export resolution. */
    BufferedImage snapshot(boolean noPhi) {
        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        float s = Math.max(1f, 1600f / Math.max(w, h));
        BufferedImage b = new BufferedImage((int) (w * s), (int) (h * s), BufferedImage.TYPE_INT_RGB);
        Graphics2D c = b.createGraphics();
        c.scale(s, s);
        boolean old = hidePhi;
        hidePhi = old || noPhi;
        glideNow();
        exporting = true;
        paintView(c, w, h);
        exporting = false;
        hidePhi = old;
        c.dispose();
        return b;
    }
}
