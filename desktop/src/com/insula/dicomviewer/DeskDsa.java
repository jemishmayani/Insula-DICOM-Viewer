/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/**
 * Digital subtraction angiography controls for the desktop viewer: a row above the window presets, shown for
 * angiography and fluoroscopy runs. Subtraction is per viewport; each run keeps its own mask and pixel shift.
 */
final class DeskDsa {
    final DeskViewer vw;
    final JPanel row = new JPanel(new DeskUi.WrapLayout(6, 3));   // wraps onto a second line in narrow windows
    Dsa.Run shownRun;
    boolean shownOn;
    JLabel shiftLabel;

    DeskDsa(DeskViewer vw) {
        this.vw = vw;
        row.setOpaque(false);
        row.setBorder(new EmptyBorder(4, 4, 0, 4));
        row.setVisible(false);
        // The wrapped height depends on the width, which is only known after layout: lay out again when it changes.
        row.addComponentListener(new java.awt.event.ComponentAdapter() {
            int lastW = -1;
            public void componentResized(java.awt.event.ComponentEvent e) {
                if (row.getWidth() == lastW) return;
                lastW = row.getWidth();
                if (row.getPreferredSize().height != row.getHeight()) SwingUtilities.invokeLater(() -> { row.revalidate(); row.repaint(); });
            }
        });
    }

    static boolean on(DeskView v) { return v.prov instanceof Dsa.Provider; }
    static Dsa dsa(DeskView v) { return on(v) ? ((Dsa.Provider) v.prov).dsa : null; }
    static SliceProvider base(DeskView v) { return on(v) ? ((Dsa.Provider) v.prov).dsa.base : v.prov; }

    /** Called when a viewport shows a new series: subtract straight away if the file asks for it. */
    void loaded(DeskView v) {
        v.shiftHook = null;
        if (Dsa.applicable(v.prov) && Dsa.recommended(v.prov)) {
            v.swapProvider(new Dsa.Provider(new Dsa(v.prov)), false);
            if (v == vw.av()) DeskUi.toast(vw, "Shown subtracted (DSA), as the file recommends. Shift+S shows the native images.");
        }
    }

    void toggle() {
        DeskView v = vw.av();
        if (v.prov == null) return;
        if (on(v)) {
            v.shiftHook = null;
            v.swapProvider(base(v), false);
        } else {
            if (!Dsa.applicable(v.prov)) { DeskUi.toast(vw, "Subtraction (DSA) is for angiography and fluoroscopy runs with two or more frames."); return; }
            v.swapProvider(new Dsa.Provider(new Dsa(v.prov)), false);
        }
        rebuild();
    }

    /** Re-renders after a setting changed; a new window only if the scale of the values changed. */
    void changed(DeskView v, boolean newWindow) {
        if (newWindow) v.swapProvider(v.prov, false); else v.refresh();
        rebuild();
    }

    void useAsMask() { DeskView v = vw.av(); Dsa d = dsa(v); if (d == null) return; d.setMask(v.index); changed(v, true); DeskUi.toast(vw, "Frame " + (d.local(v.index) + 1) + " is now the mask."); }
    void addToMask() { DeskView v = vw.av(); Dsa d = dsa(v); if (d == null) return; d.extendMask(v.index); changed(v, true); }
    void reset() { DeskView v = vw.av(); Dsa d = dsa(v); if (d == null) return; d.reset(v.index); d.setLandmark(0); changed(v, true); }
    void setLog(boolean b) { DeskView v = vw.av(); Dsa d = dsa(v); if (d == null) return; d.setLog(v.index, b); changed(v, true); }

    void nudge(double dx, double dy) {
        DeskView v = vw.av(); Dsa d = dsa(v); if (d == null) return;
        d.shift(v.index, dx, dy);
        changed(v, false);
    }

    void magicMask() {
        DeskView v = vw.av(); Dsa d = dsa(v); if (d == null) return;
        int i = v.index;
        vw.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        Library.UI_DECODE.submit(() -> {
            double[] s = null; Throwable err = null;
            try { s = d.magicMask(i); } catch (Throwable t) { err = t; }
            final double[] fs = s; final Throwable fe = err;
            SwingUtilities.invokeLater(() -> {
                vw.setCursor(Cursor.getDefaultCursor());
                if (fe != null) { DeskUi.toast(vw, DeskUi.friendly(fe)); return; }
                if (fs == null) { DeskUi.toast(vw, "Magic mask needs a grayscale run of three or more frames."); return; }
                changed(v, true);
                DeskUi.toast(vw, String.format("Mask: frame %d (before the contrast, least movement), shifted %.2f, %.2f px.", (int) fs[0] + 1, fs[1], fs[2]));
            });
        });
    }

    /** Native and subtracted views of the same run side by side, linked. */
    void sideBySide() {
        DeskView v = vw.av();
        if (v.prov == null) return;
        Library.Series se = vw.seriesOf(v);
        if (se == null) return;
        int idx = v.index;
        vw.applyGrid(1, 2);
        vw.load(0, se);
        vw.load(1, se);
        DeskView left = vw.views[0], right = vw.views[1];
        if (on(left)) left.swapProvider(base(left), false);
        if (!on(right)) right.swapProvider(new Dsa.Provider(new Dsa(right.prov)), false);
        left.setIndex(idx); right.setIndex(idx);
        vw.setLink(true);
        vw.setActive(1);
        rebuild();
        DeskUi.toast(vw, "Left: native. Right: subtracted. They scroll and play together.");
    }

    void autoShift() {
        DeskView v = vw.av(); Dsa d = dsa(v); if (d == null) return;
        int i = v.index;
        vw.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        Library.UI_DECODE.submit(() -> {
            double[] s = null; Throwable err = null;
            try { s = d.autoShift(i); } catch (Throwable t) { err = t; }
            final double[] fs = s; final Throwable fe = err;
            SwingUtilities.invokeLater(() -> {
                vw.setCursor(Cursor.getDefaultCursor());
                if (fe != null) { DeskUi.toast(vw, DeskUi.friendly(fe)); return; }
                if (fs == null) { DeskUi.toast(vw, "Automatic shift needs a grayscale run of two or more frames."); return; }
                changed(v, false);
                DeskUi.toast(vw, String.format("Mask shifted %.2f px across, %.2f px down to match this frame.", fs[0], fs[1]));
            });
        });
    }

    void toggleDrag() {
        DeskView v = vw.av();
        if (!on(v)) return;
        if (v.shiftHook != null) { v.shiftHook = null; rebuild(); return; }
        final double[] start = new double[4];
        v.shiftHook = (view, phase, ix, iy, sx, sy) -> {
            Dsa d = dsa(view);
            if (d == null) return;
            Dsa.Run r = d.run(view.index);
            if (r == null) return;
            if (phase == 0) { start[0] = ix; start[1] = iy; start[2] = r.shiftX; start[3] = r.shiftY; return; }
            d.setShift(view.index, start[2] + (ix - start[0]), start[3] + (iy - start[1]));
            view.refresh();
            updateShift(r);
        };
        rebuild();
        DeskUi.toast(vw, "Drag on the image to move the mask. Alt+arrow keys move it a quarter pixel.");
    }

    void updateShift(Dsa.Run r) {
        if (shiftLabel != null && r != null) shiftLabel.setText(String.format("Shift %.2f, %.2f px", r.shiftX, r.shiftY));
    }

    /** Updates the row when the frame moves into another run (cheap when nothing changed). */
    void indexChanged() {
        DeskView v = vw.av();
        Dsa d = dsa(v);
        Dsa.Run r = d == null ? null : d.run(v.index);
        if (r != shownRun || on(v) != shownOn) rebuild();
    }

    void rebuild() {
        row.removeAll();
        DeskView v = vw.av();
        boolean show = v.prov != null && Dsa.applicable(base(v));
        row.setVisible(show);
        shiftLabel = null;
        shownOn = on(v);
        Dsa d = dsa(v);
        Dsa.Run r = d == null ? null : d.run(v.index);
        shownRun = r;
        if (show) {
            JLabel lab = DeskUi.label("DSA", 12.5f, DeskUi.SUB);
            lab.setBorder(new EmptyBorder(0, 4, 0, 6));
            lab.setToolTipText("Digital subtraction angiography: each frame minus a mask frame, so only contrast-filled vessels remain");
            row.add(lab);
            row.add(DeskUi.chip("Subtracted", d != null, e -> toggle()).tip("Show the run subtracted or native (Shift+S)"));
            if (d != null && r != null && r.frames() > 1) {
                JLabel m = DeskUi.label(r.maskLabel() + (r.fileMaskInUse() ? " (from the file)" : ""), 13f, DeskUi.TEXT);
                m.setBorder(new EmptyBorder(0, 8, 0, 4));
                row.add(m);
                row.add(DeskUi.chip("Use this frame", false, e -> useAsMask()).tip("Make the frame shown now the mask (Shift+M)"));
                row.add(DeskUi.chip("Add to mask", false, e -> addToMask()).tip("Average the mask over frames up to the one shown now (Shift+A)"));
                row.add(DeskUi.chip("Magic mask", false, e -> magicMask()).tip("Pick the best mask automatically: the frame before the contrast arrives that matches this one best, lined up"));
                row.add(DeskUi.chip("Auto shift", false, e -> autoShift()).tip("Line the mask up with this frame to remove movement artefacts"));
                row.add(DeskUi.chip("Side by side", false, e -> sideBySide()).tip("Native run and subtracted run next to each other, scrolling together"));
                row.add(DeskUi.chip("Drag shift", v.shiftHook != null, e -> toggleDrag()).tip("Drag on the image to move the mask; Alt+arrows move it ¼ pixel, Alt+Shift+arrows 1 pixel"));
                shiftLabel = DeskUi.label("", 13f, DeskUi.VALUE);
                updateShift(r);
                row.add(shiftLabel);
                row.add(compact(DeskUi.slider("Landmark", 0, 100, (int) Math.round(d.landmark() * 100), "%", val -> { d.setLandmark(val / 100.0); v.refresh(); }),
                        "Blend some of the anatomy back in, to see where the vessels are"));
                row.add(DeskUi.chip("Log", r.log, e -> setLog(!r.log)).tip("Logarithmic subtraction, as angiography systems use for X-ray intensity values. Off: plain subtraction."));
                row.add(DeskUi.chip("Reset", false, e -> reset()).tip("Back to the file's mask, no shift, no landmark"));
            } else if (d == null) {
                JLabel h = DeskUi.label("Native images", 13f, DeskUi.SUB);
                h.setBorder(new EmptyBorder(0, 8, 0, 0));
                row.add(h);
            }
        }
        row.revalidate();
        row.repaint();
    }

    /** DeskUi.slider laid out on one line (name, slider, value) to fit the row. */
    static JComponent compact(JComponent slider, String tip) {
        BorderLayout bl = (BorderLayout) slider.getLayout();
        JPanel top = (JPanel) bl.getLayoutComponent(BorderLayout.NORTH);
        Component s = bl.getLayoutComponent(BorderLayout.CENTER);
        BorderLayout tl = (BorderLayout) top.getLayout();
        Component name = tl.getLayoutComponent(BorderLayout.WEST), val = tl.getLayoutComponent(BorderLayout.EAST);
        slider.removeAll();
        slider.setLayout(new BorderLayout(6, 0));
        slider.setBorder(new EmptyBorder(0, 6, 0, 2));
        s.setPreferredSize(new Dimension(110, 30));
        val.setPreferredSize(new Dimension(44, 30));
        slider.add(name, BorderLayout.WEST);
        slider.add(s, BorderLayout.CENTER);
        slider.add(val, BorderLayout.EAST);
        slider.setToolTipText(tip);
        ((JComponent) s).setToolTipText(tip);
        return slider;
    }

}
