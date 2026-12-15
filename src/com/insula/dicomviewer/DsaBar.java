/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Digital subtraction angiography controls for the Android viewer: a scrollable row of chips above the toolbar,
 * shown for angiography and fluoroscopy runs. Subtraction is per viewport; each run keeps its own mask and shift.
 */
final class DsaBar {
    final ViewerActivity a;
    final LinearLayout row;
    final HorizontalScrollView scroll;
    Dsa.Run shownRun;
    boolean shownOn;
    TextView shiftText;

    DsaBar(ViewerActivity a) {
        this.a = a;
        row = Ui.row(a);
        row.setPadding(Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 2));
        scroll = Ui.hscroll(a, row);
        scroll.setVisibility(View.GONE);
    }

    static boolean on(DicomView v) { return v.prov instanceof Dsa.Provider; }
    static Dsa dsa(DicomView v) { return on(v) ? ((Dsa.Provider) v.prov).dsa : null; }
    static SliceProvider base(DicomView v) { return on(v) ? ((Dsa.Provider) v.prov).dsa.base : v.prov; }

    DicomView av() { return a.views[a.active]; }

    /** A viewport shows a new series: subtract straight away if the file asks for it. */
    void loaded(DicomView v) {
        v.shiftHook = null;
        if (Dsa.applicable(v.prov) && Dsa.recommended(v.prov)) {
            v.swapProvider(new Dsa.Provider(new Dsa(v.prov)), false);
            if (v == av()) Ui.toast(a, "Shown subtracted (DSA), as the file recommends. Tap Subtracted to see the native images.");
        }
    }

    void toggle() {
        DicomView v = av();
        if (v.prov == null) return;
        if (on(v)) { v.shiftHook = null; v.swapProvider(base(v), false); }
        else {
            if (!Dsa.applicable(v.prov)) { Ui.toast(a, "Subtraction (DSA) is for angiography and fluoroscopy runs with two or more frames."); return; }
            v.swapProvider(new Dsa.Provider(new Dsa(v.prov)), false);
        }
        rebuild();
        a.updateQuick();
    }

    void changed(DicomView v, boolean newWindow) {
        if (newWindow) v.swapProvider(v.prov, false); else v.refresh();
        rebuild();
    }

    void magicMask() {
        final DicomView v = av();
        final Dsa d = dsa(v);
        if (d == null) return;
        final int i = v.index;
        Ui.toast(a, "Finding the best mask…");
        Library.UI_DECODE.submit(new Runnable() {
            public void run() {
                double[] s = null; Throwable err = null;
                try { s = d.magicMask(i); } catch (Throwable t) { err = t; }
                final double[] fs = s; final Throwable fe = err;
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        if (fe != null) { Ui.toast(a, Ui.friendly(fe)); return; }
                        if (fs == null) { Ui.toast(a, "Magic mask needs a grayscale run of three or more frames."); return; }
                        changed(v, true);
                        Ui.toast(a, String.format(java.util.Locale.getDefault(), "Mask: frame %d (before the contrast, least movement).", (int) fs[0] + 1));
                    }
                });
            }
        });
    }

    /** Native and subtracted views of the run, one above the other (side by side when the phone is turned), linked. */
    void sideBySide() {
        DicomView v = av();
        Library.Series se = a.seriesOf(v);
        if (se == null) return;
        int idx = v.index;
        boolean wide = a.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        a.applyLayout(wide ? 2 : 1);
        a.load(0, se);
        a.load(1, se);
        DicomView top = a.views[0], bottom = a.views[1];
        if (on(top)) top.swapProvider(base(top), false);
        if (!on(bottom)) bottom.swapProvider(new Dsa.Provider(new Dsa(bottom.prov)), false);
        top.setIndex(idx); bottom.setIndex(idx);
        if (a.linkSwitch != null) a.linkSwitch.setChecked(true);
        a.setActive(1);
        rebuild();
        Ui.toast(a, (wide ? "Left" : "Top") + ": native. " + (wide ? "Right" : "Bottom") + ": subtracted. They scroll and play together.");
    }

    void autoShift() {
        final DicomView v = av();
        final Dsa d = dsa(v);
        if (d == null) return;
        final int i = v.index;
        Ui.toast(a, "Lining the mask up with this frame…");
        Library.UI_DECODE.submit(new Runnable() {
            public void run() {
                double[] s = null; Throwable err = null;
                try { s = d.autoShift(i); } catch (Throwable t) { err = t; }
                final double[] fs = s; final Throwable fe = err;
                a.runOnUiThread(new Runnable() {
                    public void run() {
                        if (fe != null) { Ui.toast(a, Ui.friendly(fe)); return; }
                        if (fs == null) { Ui.toast(a, "Automatic shift needs a grayscale run of two or more frames."); return; }
                        changed(v, false);
                        Ui.toast(a, String.format(java.util.Locale.getDefault(), "Mask shifted %.2f px across, %.2f px down.", fs[0], fs[1]));
                    }
                });
            }
        });
    }

    void toggleDrag() {
        DicomView v = av();
        if (!on(v)) return;
        if (v.shiftHook != null) { v.shiftHook = null; rebuild(); return; }
        final double[] start = new double[4];
        v.shiftHook = new DicomView.Hook() {
            public void onHook(DicomView view, int phase, float ix, float iy, float sx, float sy) {
                Dsa d = dsa(view);
                if (d == null) return;
                Dsa.Run r = d.run(view.index);
                if (r == null) return;
                if (phase == 0) { start[0] = ix; start[1] = iy; start[2] = r.shiftX; start[3] = r.shiftY; return; }
                d.setShift(view.index, start[2] + (ix - start[0]), start[3] + (iy - start[1]));
                view.refresh();
                updateShift(r);
            }
        };
        rebuild();
        Ui.toast(a, "Drag on the image to move the mask. Tap Drag shift again when done.");
    }

    void updateShift(Dsa.Run r) {
        if (shiftText != null && r != null) shiftText.setText(String.format(java.util.Locale.getDefault(), "Shift %.2f, %.2f px", r.shiftX, r.shiftY));
    }

    void indexChanged() {
        DicomView v = av();
        Dsa d = dsa(v);
        Dsa.Run r = d == null ? null : d.run(v.index);
        if (r != shownRun || on(v) != shownOn) rebuild();
    }

    void rebuild() {
        row.removeAllViews();
        final DicomView v = av();
        boolean show = v.prov != null && Dsa.applicable(base(v));
        scroll.setVisibility(show ? View.VISIBLE : View.GONE);
        shiftText = null;
        shownOn = on(v);
        final Dsa d = dsa(v);
        final Dsa.Run r = d == null ? null : d.run(v.index);
        shownRun = r;
        if (!show) return;
        TextView lab = Ui.text(a, "DSA", 12.5f, Ui.SUB);
        lab.setPadding(Ui.dp(a, 4), 0, Ui.dp(a, 6), 0);
        row.addView(lab);
        row.addView(a.chip("Subtracted", d != null, new View.OnClickListener() { public void onClick(View x) { toggle(); } }));
        if (d == null || r == null || r.frames() < 2) return;
        TextView m = Ui.text(a, r.maskLabel() + (r.fileMaskInUse() ? " (from the file)" : ""), 13f, Ui.TEXT);
        m.setPadding(Ui.dp(a, 8), 0, Ui.dp(a, 4), 0);
        row.addView(m);
        row.addView(a.chip("Use this frame", false, new View.OnClickListener() { public void onClick(View x) {
            d.setMask(v.index); changed(v, true); Ui.toast(a, "Frame " + (d.local(v.index) + 1) + " is now the mask."); } }));
        row.addView(a.chip("Add to mask", false, new View.OnClickListener() { public void onClick(View x) { d.extendMask(v.index); changed(v, true); } }));
        row.addView(a.chip("Magic mask", false, new View.OnClickListener() { public void onClick(View x) { magicMask(); } }));
        row.addView(a.chip("Auto shift", false, new View.OnClickListener() { public void onClick(View x) { autoShift(); } }));
        row.addView(a.chip("Side by side", false, new View.OnClickListener() { public void onClick(View x) { sideBySide(); } }));
        row.addView(a.chip("Drag shift", v.shiftHook != null, new View.OnClickListener() { public void onClick(View x) { toggleDrag(); } }));
        String[] arrows = {"◀", "▶", "▲", "▼"};
        final double[][] steps = {{-0.25, 0}, {0.25, 0}, {0, -0.25}, {0, 0.25}};
        for (int k = 0; k < 4; k++) {
            final int kk = k;
            row.addView(a.chip(arrows[k], false, new View.OnClickListener() { public void onClick(View x) { d.shift(v.index, steps[kk][0], steps[kk][1]); changed(v, false); } }));
        }
        shiftText = Ui.text(a, "", 13f, Ui.VALUE);
        shiftText.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), 0);
        updateShift(r);
        row.addView(shiftText);
        final int lm = (int) Math.round(d.landmark() * 100);
        row.addView(a.chip("Landmark " + lm + "%", lm > 0, new View.OnClickListener() { public void onClick(View x) {
            d.setLandmark(((lm + 25) % 100) / 100.0); changed(v, false); } }));
        row.addView(a.chip("Log", r.log, new View.OnClickListener() { public void onClick(View x) { d.setLog(v.index, !r.log); changed(v, true); } }));
        row.addView(a.chip("Reset", false, new View.OnClickListener() { public void onClick(View x) { d.reset(v.index); d.setLandmark(0); changed(v, true); } }));
    }
}
