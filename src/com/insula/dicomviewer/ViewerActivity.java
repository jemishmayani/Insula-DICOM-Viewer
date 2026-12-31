/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ViewerActivity extends BaseActivity implements DicomView.Listener {
    static final String[][] PRESETS = {
            {"Brain", "40", "80"}, {"Subdural", "75", "215"}, {"Stroke", "40", "40"}, {"Temporal bone", "600", "2800"},
            {"Lung", "-600", "1500"}, {"Mediastinum", "50", "350"}, {"Abdomen", "40", "400"}, {"Liver", "60", "150"},
            {"Bone", "400", "1800"}, {"Angio", "300", "600"}};
    static final int[] FPS = {5, 10, 15, 24, 30};
    static final int[][] LAYOUTS = {{1, 1}, {2, 1}, {1, 2}, {3, 1}, {1, 3}, {2, 2}};
    static final String[] LAYOUT_ICONS = {"lay1", "lay2v", "lay2h", "lay3v", "lay3h", "lay4"};

    Library.Study study;
    final List<Library.Series> seriesList = new ArrayList<>();
    final DicomView[] views = new DicomView[4];
    final FrameLayout[] ports = new FrameLayout[4];
    final TextView[] headers = new TextView[4];
    int layout = 0, active = 0, fps = 10, primaryTool = DicomView.T_SCROLL, tool = DicomView.T_SCROLL;
    /** Rock: forwards then backwards. Clean: no text, scale bar, or reference lines (screenshots, teaching). */
    boolean bounce, clean, spineShown = true;
    /** Apply the default layout (hanging protocol) once the study type is known; not when opened on a chosen series. */
    boolean hang;
    int playDir = 1;
    boolean link = true, loop, crossRefs = true, showAnn = true, showMeas = true, teacher, syncing;
    LinearLayout grid, strip;
    View palette;
    boolean railOpen;
    final ImageButton[] pens = new ImageButton[4];
    /** Per-viewport offsets (mm) that line up studies whose coordinates differ; see syncFrom(). */
    final double[] align = new double[4];
    final boolean[] wlTouched = new boolean[4];
    // Study-type quick tools
    String studyType = StudyType.GENERAL;
    StudyType.Profile profile = StudyType.profile(StudyType.GENERAL, "");
    StudyType.Shortcut activeShortcut;
    // The measurement whose result the bar shows; the bar follows it while it is edited.
    DicomView resultView;
    Ann resultAnn;
    java.util.List<Ann> resultList;
    String resultRef = "";
    LinearLayout presetRow, hintBar;
    View presetScroll;
    TextView hintText;
    FrameLayout rootView;
    View smartPanel;
    final Map<String, LinearLayout> quickItems = new HashMap<>();
    LinearLayout quick;
    Switch linkSwitch;
    final Runnable saveWl = new Runnable() { public void run() { saveWindows(); } };
    MeasureBar mbar;
    TextView title, fpsLabel;
    android.widget.SeekBar fpsBar;
    Ui.Sheet drawer;
    Ui.Segmented toolSeg, layoutSeg;
    Switch loopSwitch;
    final List<FrameLayout> thumbs = new ArrayList<>();
    final Handler h = new Handler(Looper.getMainLooper());
    Ui.Busy pd;

    /** Once per screen refresh while playing: shows the next image when it's due, and never leaves one out. */
    final Runnable cine = new Runnable() {
        public void run() {
            if (!loop) return;
            views[0].postOnAnimation(this);
            long now = android.os.SystemClock.uptimeMillis();
            // An image that's still being read is waited for; it then stays for its full time.
            for (int k = 0; k < visibleCount(); k++) if (views[k].loading) { playWaits = true; return; }
            DicomView v = views[active];
            if (playWaits) { playWaits = false; play.start(now, delay(v)); return; }
            if (!play.ready(now, refreshMs / 2)) return;
            int n = v.count();
            if (n > 1) {
                if (bounce) {
                    if (v.target + playDir >= n || v.target + playDir < 0) playDir = -playDir;
                    v.setIndex(Math.max(0, Math.min(n - 1, v.target + playDir)));
                } else v.setIndex((v.target + 1) % n);
            }
            if (!v.loading) play.shown(now, delay(v));
        }
    };
    final Motion.Play play = new Motion.Play();
    boolean playWaits;
    double refreshMs = 1000 / 60.0;

    void playOn(boolean on) {
        loop = on;
        views[0].removeCallbacks(cine);
        if (!on) return;
        float hz = getWindowManager().getDefaultDisplay().getRefreshRate();
        refreshMs = 1000.0 / (hz >= 30 ? hz : 60);
        playWaits = false;
        play.start(android.os.SystemClock.uptimeMillis(), 0);
        views[0].postOnAnimation(cine);
    }
    DsaBar dsaBar;
    /** Play runs at the speed they were recorded (Frame Time / Frame Time Vector) when the file says. */
    boolean recordedSpeed = true;

    /** How long the frame shown now stays: its recorded time (variable frame rates included), or the chosen speed. */
    double delay(DicomView v) {
        if (recordedSpeed && v.prov != null) {
            double ms = Dsa.frameDelay(v.prov, v.index);
            if (ms > 0) return Math.max(5, Math.min(5000, ms));
        }
        return 1000.0 / Math.max(1, fps);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (needsLibrary()) return;
        study = Library.study(getIntent().getStringExtra("study"));
        String startSeries = getIntent().getStringExtra("seriesUid");
        hang = startSeries == null && b == null;
        if (study == null) {
            String[] uids = getIntent().getStringArrayExtra("series");
            Library.Series s = uids != null && uids.length > 0 ? Library.series(uids[0]) : null;
            if (s != null) { study = s.study; startSeries = s.uid; }
        }
        if (study == null) { finish(); return; }
        for (Library.Series s : Library.displaySeries(study)) if (!s.slices().isEmpty()) seriesList.add(s);
        teacher = Ui.prefs(this).getBoolean("teacher", false);
        fps = Ui.prefs(this).getInt("fps", 10);
        recordedSpeed = Ui.prefs(this).getBoolean("cine_recorded", true);
        bounce = Ui.prefs(this).getBoolean("cine_rock", false);

        FrameLayout root = new FrameLayout(this);
        LinearLayout main = Ui.col(this);
        main.setBackgroundColor(Ui.BAR);
        root.addView(main);

        LinearLayout top = Ui.topBar(this);
        top.addView(Ui.icon(this, "back", new View.OnClickListener() { public void onClick(View v) { finish(); } }));
        title = Ui.title(this, "");
        title.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 4), 0);
        title.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { MainActivity.studyInfo(ViewerActivity.this, study, teacher); } });
        Ui.tooltip(title, "Study details");
        top.addView(title, Ui.wrapWeight(1));
        top.addView(Ui.icon(this, "share", new View.OnClickListener() { public void onClick(View v) { shareMenu(); } }));
        top.addView(Ui.icon(this, "menu", new View.OnClickListener() { public void onClick(View v) { drawer.open(); } }));
        main.addView(top);

        hintBar = Ui.row(this);
        hintBar.setBackgroundColor(0xFF2E3A4A);
        hintBar.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
        hintText = Ui.text(this, "", 13.5f, Ui.TEXT);
        hintBar.addView(hintText, Ui.wrapWeight(1));
        hintBar.addView(Ui.icon(this, "close", "Hide", new View.OnClickListener() { public void onClick(View v) { endShortcut(); } }));
        hintBar.setVisibility(View.GONE);
        main.addView(hintBar);

        grid = Ui.col(this);
        grid.setBackgroundColor(Ui.BG);
        int gp = Ui.dp(this, 5);
        grid.setPadding(gp, gp, gp, gp);
        main.addView(grid, Ui.vweight(1));

        mbar = new MeasureBar(this, new MeasureBar.Host() {
            public DicomView active() { return views[active]; }
            public void selectTool(int t) { ViewerActivity.this.selectTool(t); }
            public void closeBar() { showPalette(false); }
            public void toggleKey() { ViewerActivity.this.toggleKey(); }
            public boolean isKey() { DicomView v = views[active]; return v.prov != null && v.prov.keyImages().contains(v.index); }
        }, true, true, true);
        palette = mbar.tools;

        presetRow = Ui.row(this);
        presetRow.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 2));
        presetScroll = Ui.hscroll(this, presetRow);
        presetScroll.setVisibility(View.GONE);
        main.addView(presetScroll);
        dsaBar = new DsaBar(this);
        main.addView(dsaBar.scroll);
        main.addView(Ui.hscroll(this, buildQuickBar()));

        strip = Ui.row(this);
        int sp = Ui.dp(this, 8);
        strip.setPadding(sp, Ui.dp(this, 2), sp, sp);
        HorizontalScrollView ss = Ui.hscroll(this, strip);
        ss.setBackgroundColor(Ui.BAR);
        main.addView(ss);

        for (int k = 0; k < 4; k++) buildPort(k);

        int w = Math.min(Ui.dp(this, 380), (int) (getResources().getDisplayMetrics().widthPixels * 0.86f));
        drawer = new Ui.Sheet(this, root, true, w);
        buildDrawer();
        setContentView(root);

        Library.Series first = startSeries != null ? Library.series(startSeries) : (seriesList.isEmpty() ? null : seriesList.get(0));
        if (first != null && first.parts().size() > 1) first = first.parts().get(0);
        if (first != null && !first.slices().isEmpty()) load(0, first);
        buildStrip();
        applyLayout(0);
        selectTool(DicomView.T_SCROLL);
        setActive(0);
        updateTitle();
        Library.ImageInfo fi = first != null ? first.first() : null;
        if (fi != null && fi.frameTime > 0) showFps((int) Math.round(1000 / fi.frameTime));   // the run's own speed, without changing your default
        rootView = root;
        if (!Ui.prefs(this).getBoolean("viewer_tips_v2", false)) showTips(root);
        detectStudyType(first);
        final List<Library.Series> docs = DocSummary.nonImage(study);
        if (!docs.isEmpty()) {
            boolean images = false;
            for (Library.Series se : study.series) images |= !se.slices().isEmpty();
            if (!images) showDocs(docs);
            else Ui.toast(this, "This study also has " + docs.size() + (docs.size() == 1 ? " report or document" : " reports or documents") + ": More › Reports and documents.");
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (study == null || strip == null) return;
        List<Library.Series> now = new ArrayList<>();
        for (Library.Series s : Library.displaySeries(study)) if (!s.slices().isEmpty()) now.add(s);
        if (now.size() != seriesList.size()) {
            seriesList.clear();
            seriesList.addAll(now);
            buildStrip();
        }
    }

    @Override protected void onPause() { super.onPause(); if (loop && loopSwitch != null) loopSwitch.setChecked(false); }

    @Override protected boolean handleBack() {
        if (tips != null) { dismissTips(); return true; }
        if (smartPanel != null) { hideSmart(); return true; }
        if (hintBar != null && hintBar.getVisibility() == View.VISIBLE) { endShortcut(); return true; }
        if (drawer != null && drawer.open) { drawer.close(); return true; }
        if (railOpen) { showPalette(false); return true; }
        return false;
    }

    // ---------------- construction ----------------
    void buildPort(final int k) {
        FrameLayout port = new FrameLayout(this);
        DicomView v = new DicomView(this);
        v.listener = this;
        v.planeListener = new DicomView.PlaneListener() { public void onPlaneChip(DicomView d, int plane) { planeChip(d, plane); } };
        v.showBorder = true;
        v.overlay = !clean;
        v.scaleBar = Ui.prefs(this).getBoolean("scale_bar", true);
        v.showOverlays = Ui.prefs(this).getBoolean("dicom_overlays", true);
        v.topInset = Ui.dp(this, 40);
        v.emptyText = "Tap the series name above to choose a series.";
        port.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView hdr = Ui.text(this, "Choose series", 16, Ui.TEXT);
        hdr.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hdr.setShadowLayer(4, 0, 0, 0xFF000000);
        hdr.setSingleLine(true);
        hdr.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Icons chev = new Icons("chevron", Ui.TEXT);
        chev.setBounds(0, 0, Ui.dp(this, 22), Ui.dp(this, 22));
        hdr.setCompoundDrawables(null, null, chev, null);
        hdr.setCompoundDrawablePadding(Ui.dp(this, 6));
        hdr.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 10));
        hdr.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { setActive(k); pickSeries(); } });
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hl.gravity = Gravity.TOP | Gravity.START;
        hl.rightMargin = Ui.dp(this, 56);
        port.addView(hdr, hl);
        ImageButton pen = Ui.icon(this, "pencil", new View.OnClickListener() {
            public void onClick(View x) { boolean wasHere = railOpen && active == k; setActive(k); showPalette(!wasHere); }
        });
        pens[k] = pen;
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52));
        pl.gravity = Gravity.TOP | Gravity.END;
        pl.setMargins(0, Ui.dp(this, 2), Ui.dp(this, 4), 0);
        port.addView(pen, pl);
        views[k] = v; ports[k] = port; headers[k] = hdr;
    }

    /**
     * The More panel: shortcuts at the top, then short groups (Image, Show on images, Viewports and playback,
     * Measure, Privacy) on cards. Each group folds away from its title, and the choice is remembered.
     */
    void buildDrawer() {
        LinearLayout c = drawer.content;
        c.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 20));
        LinearLayout hdr = Ui.row(this);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(this, "More", 20, Ui.TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(Ui.dp(this, 4), 0, 0, 0);
        hdr.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        hdr.addView(Ui.icon(this, "close", new View.OnClickListener() { public void onClick(View v) { drawer.close(); } }));
        c.addView(hdr);

        // Shortcuts
        final boolean docs = study != null && !DocSummary.nonImage(study).isEmpty();
        List<String[]> items = new ArrayList<>();
        List<View.OnClickListener> acts = new ArrayList<>();
        items.add(new String[]{"smart", "Quick tools"}); acts.add(new View.OnClickListener() { public void onClick(View v) { drawer.close(); showSmart(); } });
        items.add(new String[]{"orbit", "3D VRT"}); acts.add(new View.OnClickListener() { public void onClick(View v) { drawer.close(); vrt(activeSeries()); } });
        items.add(new String[]{"layers", "Spine labels"}); acts.add(new View.OnClickListener() { public void onClick(View v) { drawer.close(); spineMenu(); } });
        items.add(new String[]{"tags", "DICOM tags"}); acts.add(new View.OnClickListener() { public void onClick(View v) { drawer.close(); tags(); } });
        items.add(new String[]{"quality", "Study quality"}); acts.add(new View.OnClickListener() { public void onClick(View v) { drawer.close(); SmartUi.showQuality(ViewerActivity.this, activeSeries()); } });
        items.add(new String[]{"server", "Send to PACS"}); acts.add(new View.OnClickListener() { public void onClick(View v) { drawer.close(); Library.Series se = activeSeries(); if (se != null) MainActivity.sendToPacs(ViewerActivity.this, se.images, "series"); } });
        if (docs) { items.add(new String[]{"report", "Reports"}); acts.add(new View.OnClickListener() { public void onClick(View v) { drawer.close(); showDocs(DocSummary.nonImage(study)); } }); }
        items.add(new String[]{"book", "Guide"}); acts.add(new View.OnClickListener() { public void onClick(View v) { drawer.close(); startActivity(new Intent(ViewerActivity.this, GuideActivity.class)); } });
        LinearLayout grid = Ui.col(this);
        grid.setPadding(0, Ui.dp(this, 8), 0, 0);
        Ui.menuGrid(this, grid, 4, items.toArray(new String[0][]), acts.toArray(new View.OnClickListener[0]));
        c.addView(grid);

        // Image
        LinearLayout img = Ui.menuGroup(this, c, "Image", "image", true);
        LinearLayout chips = Ui.row(this);
        chips.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        String[][] it = {{"contrast", "Invert"}, {"rotate", "Rotate 90°"}, {"fliph", "Flip H"}, {"flipv", "Flip V"}};
        View.OnClickListener[] il = {
                new View.OnClickListener() { public void onClick(View v) { DicomView d = views[active]; d.invert = !d.invert; d.render(); d.invalidate(); } },
                new View.OnClickListener() { public void onClick(View v) { DicomView d = views[active]; d.rot = (d.rot + 90) % 360; d.invalidate(); } },
                new View.OnClickListener() { public void onClick(View v) { DicomView d = views[active]; d.flipH = !d.flipH; d.invalidate(); } },
                new View.OnClickListener() { public void onClick(View v) { DicomView d = views[active]; d.flipV = !d.flipV; d.invalidate(); } }};
        for (int k = 0; k < it.length; k++) {
            LinearLayout t = Ui.col(this);
            t.setGravity(Gravity.CENTER);
            t.setBackground(Ui.toolBox(this, false));
            t.addView(Ui.iconView(this, it[k][0], 20, Ui.TEXT));
            TextView l = Ui.text(this, it[k][1], 11, Ui.SUB);
            l.setGravity(Gravity.CENTER);
            l.setSingleLine(true);
            l.setPadding(0, Ui.dp(this, 4), 0, 0);
            t.addView(l, new LinearLayout.LayoutParams(-1, -2));
            t.setOnClickListener(il[k]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 58), 1);
            lp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            chips.addView(t, lp);
        }
        img.addView(chips);
        Ui.menuAction(this, img, "sliders", "Window presets", null, new View.OnClickListener() { public void onClick(View v) { drawer.close(); presets(); } });
        Ui.menuAction(this, img, "contrast", "Display filter", null, new View.OnClickListener() { public void onClick(View v) { drawer.close(); filterMenu(); } });
        Ui.menuAction(this, img, "layers", "Fusion (PET/CT)", null, new View.OnClickListener() { public void onClick(View v) { drawer.close(); fusionMenu(); } });

        // Show on images
        LinearLayout show = Ui.menuGroup(this, c, "Show on images", "show", true);
        Ui.menuSwitch(this, show, "annotations", "Annotations", showAnn, new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { showAnn = on; for (DicomView d : views) { d.showAnnotations = on; d.invalidate(); } }
        });
        Ui.menuSwitch(this, show, "ruler", "Measurements", showMeas, new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { showMeas = on; for (DicomView d : views) { d.showMeasures = on; d.invalidate(); } }
        });
        Ui.menuSwitch(this, show, "crossref", "Reference lines", crossRefs, new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { crossRefs = on; updateRefs(); }
        });
        Ui.menuSwitch(this, show, "ruler", "Scale bar", Ui.prefs(this).getBoolean("scale_bar", true), new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { Ui.prefs(ViewerActivity.this).edit().putBoolean("scale_bar", on).apply(); for (DicomView d : views) if (d != null) { d.scaleBar = on; d.invalidate(); } }
        });
        Ui.menuSwitch(this, show, "layers", "Overlays in the file", Ui.prefs(this).getBoolean("dicom_overlays", true), new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { Ui.prefs(ViewerActivity.this).edit().putBoolean("dicom_overlays", on).apply(); for (DicomView d : views) if (d != null) { d.showOverlays = on; d.invalidate(); } }
        });
        Ui.menuSwitch(this, show, "clean", "Clean view (hide all)", clean, new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { setClean(on); }
        });

        // Viewports and playback
        LinearLayout vp = Ui.menuGroup(this, c, "Viewports and playback", "viewports", false);
        linkSwitch = Ui.menuSwitch(this, vp, "link", "Link scrolling", link, new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { link = on; if (on) syncFrom(views[active]); updateQuick(); }
        });
        Ui.menuAction(this, vp, "align", "Align linked viewports here", null, new View.OnClickListener() { public void onClick(View v) { drawer.close(); alignHere(); } });
        loopSwitch = Ui.menuSwitch(this, vp, "loop", "Play (loop)", false, new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { playOn(on); updateQuick(); }
        });
        Ui.menuSwitch(this, vp, "speed", "Recorded speed when available", recordedSpeed, new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { recordedSpeed = on; Ui.prefs(ViewerActivity.this).edit().putBoolean("cine_recorded", on).apply(); }
        });
        LinearLayout segBox = Ui.col(this);
        segBox.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 10));
        layoutSeg = new Ui.Segmented(this, LAYOUT_ICONS, new Ui.Segmented.OnPick() { public void pick(int i) { applyLayout(i); } });
        segBox.addView(layoutSeg.view);
        Ui.menuSep(this, vp);
        vp.addView(segBox);

        // Measure
        LinearLayout ms = Ui.menuGroup(this, c, "Measure", "measure", false);
        Ui.menuAction(this, ms, "ellipse", "Time–intensity curve", null, new View.OnClickListener() { public void onClick(View v) { drawer.close(); ticCurve(); } });
        Ui.menuAction(this, ms, "ruler", "Calibrate with a line", null, new View.OnClickListener() { public void onClick(View v) { drawer.close(); calibrate(); } });

        // Privacy
        LinearLayout pv = Ui.menuGroup(this, c, "Privacy", "privacy", false);
        Ui.menuSwitch(this, pv, "teacher", "Teacher mode (hide names)", teacher, new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) {
                teacher = on;
                Ui.prefs(ViewerActivity.this).edit().putBoolean("teacher", on).apply();
                updateTitle();
                if (on) Ui.toast(ViewerActivity.this, "Teacher mode hides the patient's name and IDs on screen and in exports.");
            }
        });

        TextView reset = Ui.text(this, "Reset all views", 15, Ui.VALUE);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        reset.setBackground(Ui.toolBox(this, false));
        reset.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { resetAll(); drawer.close(); } });
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rl.topMargin = Ui.dp(this, 20);
        c.addView(reset, rl);
    }

    void buildStrip() {
        strip.removeAllViews();
        thumbs.clear();
        int s = Ui.dp(this, 78);
        for (final Library.Series se : seriesList) {
            FrameLayout f = new FrameLayout(this);
            f.setTag(se.uid);
            final ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(0xFF000000);
            FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            int in = Ui.dp(this, 3);
            il.setMargins(in, in, in, in);
            f.addView(iv, il);
            Bitmap bm = (Bitmap) Library.thumbnail(se, new Library.ThumbCallback() {
                public void done() { h.post(new Runnable() { public void run() { iv.setImageBitmap((Bitmap) Library.thumbs.get(se.uid)); } }); }
            });
            iv.setImageBitmap(bm);
            TextView badge = Ui.text(this, String.valueOf(se.slices().size()), 13, Ui.TEXT);
            badge.setBackgroundColor(0xDD303033);
            badge.setPadding(Ui.dp(this, 7), Ui.dp(this, 2), Ui.dp(this, 7), Ui.dp(this, 2));
            FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.gravity = Gravity.BOTTOM | Gravity.END;
            bl.setMargins(0, 0, in, in);
            f.addView(badge, bl);
            f.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { load(active, se); } });
            f.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { seriesOptions(se); return true; } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
            lp.setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
            strip.addView(f, lp);
            thumbs.add(f);
        }
        updateStrip();
    }

    void updateStrip() {
        String cur = activeSeries() == null ? "" : activeSeries().uid;
        for (FrameLayout f : thumbs) {
            boolean sel = cur.equals(f.getTag());
            GradientDrawable g = Ui.rounded(0xFF000000, Ui.dp(this, 5));
            g.setStroke(Ui.dp(this, sel ? 3 : 1), sel ? Ui.ACCENT : Ui.LINE);
            f.setBackground(g);
        }
    }

    // ---------------- state ----------------
    int visibleCount() { return LAYOUTS[layout][0] * LAYOUTS[layout][1]; }

    Library.Series seriesOf(DicomView v) { return Dsa.seriesOf(v.prov); }

    Library.Series activeSeries() { return seriesOf(views[active]); }

    void load(int k, Library.Series se) {
        if (se.slices().isEmpty()) return;
        views[k].setProvider(new SliceProvider.SeriesProvider(se), 0);
        views[k].setTool(tool);
        wlTouched[k] = false;
        if (dsaBar != null) dsaBar.loaded(views[k]);
        double[] w = rememberWl() && !DsaBar.on(views[k]) ? Store.loadWindow(this, se.uid) : null;
        if (w != null) views[k].setWindow(w[0], w[1]);
        autoAlign(k);
        views[k].showAnnotations = showAnn;
        views[k].showMeasures = showMeas;
        views[k].spine = spineShown ? Spine.cached(se.uid) : null;
        setChips(views[k], se, -1);
        updateHeaders();
        updateStrip();
        if (link) syncFrom(views[active]);
        updateRefs();
        if (k == active && dsaBar != null) { dsaBar.rebuild(); updateQuick(); }
    }

    void updateHeaders() {
        for (int k = 0; k < 4; k++) {
            Library.Series se = seriesOf(views[k]);
            String t = views[k].prov == null ? "Choose series" : views[k].prov.seriesName();
            boolean other = se != null && se.study != study;
            // A series from another study (a prior or later exam) shows its date, in amber.
            if (other) t += "  ·  " + Library.fmtDateLong(se.study.date);
            headers[k].setText(t);
            headers[k].setTextColor(other ? Ui.WARN : Ui.TEXT);
        }
    }

    void updateTitle() { title.setText(study.displayName(teacher)); }

    void applyLayout(int l) {
        layout = l;
        if (layoutSeg != null && layoutSeg.selected != l) layoutSeg.select(l);
        int rows = LAYOUTS[l][0], cols = LAYOUTS[l][1], n = rows * cols;
        grid.removeAllViews();
        for (FrameLayout p : ports) if (p.getParent() != null) ((ViewGroup) p.getParent()).removeView(p);
        // Fill empty viewports with series not shown yet, in strip order.
        for (int k = 0; k < n; k++) {
            if (views[k].prov != null) continue;
            for (Library.Series se : seriesList) {
                boolean used = false;
                for (int j = 0; j < n; j++) if (seriesOf(views[j]) == se) used = true;
                if (!used) { load(k, se); break; }
            }
        }
        int k = 0, m = Ui.dp(this, 3);
        for (int r = 0; r < rows; r++) {
            LinearLayout row = Ui.row(this);
            for (int c = 0; c < cols; c++) {
                LinearLayout.LayoutParams lp = Ui.weight(1);
                lp.setMargins(m, m, m, m);
                row.addView(ports[k++], lp);
            }
            grid.addView(row, Ui.vweight(1));
        }
        if (active >= n) setActive(0);
        updateHeaders();
        updateRefs();
        updateQuick();
    }

    void setActive(int i) {
        active = i;
        for (int k = 0; k < 4; k++) { views[k].active = k == i; views[k].invalidate(); }
        if (mbar != null) mbar.onSelection(views[i], views[i].selected);
        if (railOpen) attachRail(i);
        updateStrip();
        updateKey();
        if (dsaBar != null) dsaBar.rebuild();
        updateQuick();
    }

    void selectTool(int t) {
        tool = t;
        mbar.setTool(t);
        for (DicomView v : views) { v.setTool(t); if (t != Ann.T_TRI && v.triMark != null) { v.triMark = null; v.invalidate(); } }
        updateQuick();
    }

    /** Places the tool rail right under the pencil of viewport k, and the selection bar near its bottom. */
    void attachRail(int k) {
        View sel = mbar.selBar;
        if (palette.getParent() != null) ((ViewGroup) palette.getParent()).removeView(palette);
        if (sel.getParent() != null) ((ViewGroup) sel.getParent()).removeView(sel);
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rl.gravity = Gravity.TOP | Gravity.END;
        rl.setMargins(0, Ui.dp(this, 56), Ui.dp(this, 8), Ui.dp(this, 64));
        ports[k].addView(palette, rl);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.gravity = Gravity.BOTTOM;
        sl.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 70), Ui.dp(this, 70));
        ports[k].addView(sel, sl);
        for (int j = 0; j < 4; j++) {
            boolean here = railOpen && j == k;
            pens[j].setImageDrawable(new Icons(here ? "check" : "pencil", Ui.TEXT));
            Ui.tooltip(pens[j], here ? "Close tools" : "Measure and annotate");
            if (here) Ui.setToolOn(pens[j], true); else pens[j].setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, null));
        }
    }

    void detachRail() {
        if (palette.getParent() != null) ((ViewGroup) palette.getParent()).removeView(palette);
        View sel = mbar.selBar;
        if (sel.getParent() != null) ((ViewGroup) sel.getParent()).removeView(sel);
        for (int j = 0; j < 4; j++) {
            pens[j].setImageDrawable(new Icons("pencil", Ui.TEXT));
            Ui.tooltip(pens[j], "Measure and annotate");
            pens[j].setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, null));
        }
    }

    void showPalette(boolean on) {
        railOpen = on;
        if (on) { attachRail(active); Ui.appear(palette); } else detachRail();
        updateQuick();
        if (on) {
            if (!DicomView.isAnnTool(tool)) selectTool(DicomView.T_LENGTH);
            updateKey();
        } else {
            selectTool(primaryTool);
        }
    }

    /** The line above the images; they make room for it smoothly. */
    void showHint(boolean on) {
        if (on == (hintBar.getVisibility() == View.VISIBLE)) return;
        Ui.smoothNext((ViewGroup) hintBar.getParent());
        hintBar.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    void updateKey() { if (mbar != null) mbar.updateKey(); }

    void toggleKey() {
        DicomView v = views[active];
        if (v.prov == null) return;
        boolean was = v.prov.keyImages().contains(v.index);
        if (was) v.prov.keyImages().remove(v.index); else v.prov.keyImages().add(v.index);
        v.invalidate();
        updateKey();
        Ui.toast(this, was ? "Key image mark removed." : "Marked as key image. Export key images as PDF from Share.");
    }

    public void onSelection(DicomView v, Ann a) { if (mbar != null) mbar.onSelection(v, a); updateResultHint(); }

    public void onMeasureEdited(DicomView v, Ann a) { if (a != null && a == resultAnn) updateResultHint(); }

    /** Shows the shortcut's current result; hides the bar if that measurement was deleted. */
    void updateResultHint() {
        if (resultAnn == null || hintText == null) return;
        if (resultList == null || !resultList.contains(resultAnn)) { resultAnn = null; showHint(false); return; }
        hintText.setText(resultView.describe(resultAnn) + "\n" + resultRef + " For guidance only; reference values vary.");
        showHint(true);
    }

    void setFps(int f) {
        showFps(f);
        Ui.prefs(this).edit().putInt("fps", fps).apply();
    }

    void showFps(int f) {
        fps = Math.max(1, Math.min(60, f));
        if (fpsBar != null && fpsBar.getProgress() != fps - 1) fpsBar.setProgress(fps - 1);
        updateSpeedLabel();
    }

    /** The arrow next to Play shows the frame rate, or "Rec" when the run plays at its recorded speed. */
    void updateSpeedLabel() {
        LinearLayout sp = quickItems == null ? null : quickItems.get("speed");
        if (sp == null) return;
        DicomView v = views[active];
        boolean rec = recordedSpeed && v != null && v.prov != null && Dsa.timed(v.prov);
        ((TextView) sp.getChildAt(1)).setText(rec ? "Rec" : fps + "");
    }

    /**
     * Loop speed and mode: a small panel that opens upwards from the arrow next to Play, with a slider and a box to
     * type any speed from 1 to 60 frames per second, Loop or Rock, and the recorded speed for runs that have one.
     */
    void speedPicker() {
        final View anchor = quickItems.get("speed");
        final DicomView v = views[active];
        final boolean timed = v != null && v.prov != null && Dsa.timed(v.prov);
        final android.content.Context c = this;
        LinearLayout box = Ui.col(c);
        box.setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 14));
        box.setBackground(Ui.rounded(0xF7232326, Ui.dp(c, 14)));
        box.addView(Ui.text(c, "Loop speed", 15, Ui.TEXT));

        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final android.widget.SeekBar bar = new android.widget.SeekBar(c);
        bar.setMax(59);
        bar.setProgress(fps - 1);
        final EditText num = new EditText(c);
        num.setText(String.valueOf(fps));
        num.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        num.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        num.setSingleLine(true);
        num.setTextColor(Ui.TEXT);
        num.setTextSize(15);
        num.setGravity(Gravity.CENTER);
        num.setSelectAllOnFocus(true);
        num.setBackground(Ui.rounded(Ui.BTN, Ui.dp(c, 8)));
        num.setPadding(Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 4), Ui.dp(c, 6));
        row.addView(bar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(num, new LinearLayout.LayoutParams(Ui.dp(c, 52), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView unit = Ui.text(c, "fps", 13, Ui.SUB);
        unit.setPadding(Ui.dp(c, 6), 0, 0, 0);
        row.addView(unit);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 4));
        box.addView(row, rlp);

        // Quick values under the slider.
        LinearLayout quickRow = Ui.row(c);
        for (final int f : new int[]{5, 10, 15, 25, 30, 60}) {
            TextView q = Ui.text(c, String.valueOf(f), 13, Ui.SUB);
            q.setGravity(Gravity.CENTER);
            q.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 6));
            q.setBackground(Ui.ripple(Ui.rounded(0x00000000, Ui.dp(c, 8))));
            q.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { bar.setProgress(f - 1); } });
            quickRow.addView(q, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        box.addView(quickRow);

        final Switch rec = timed ? new Switch(c) : null;
        if (rec != null) {
            rec.setText("Recorded speed (from the file)");
            rec.setTextColor(Ui.TEXT);
            rec.setChecked(recordedSpeed);
            box.addView(rec);
        }
        final boolean[] typing = {false};
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar sb, int p, boolean user) {
                if (!typing[0]) num.setText(String.valueOf(p + 1));
                if (rec != null && rec.isChecked()) rec.setChecked(false);
                setFps(p + 1);
            }
            public void onStartTrackingTouch(android.widget.SeekBar sb) { }
            public void onStopTrackingTouch(android.widget.SeekBar sb) { }
        });
        num.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence a, int b, int x, int d) { }
            public void onTextChanged(CharSequence a, int b, int x, int d) { }
            public void afterTextChanged(android.text.Editable e) {
                try {
                    int f = Integer.parseInt(e.toString().trim());
                    if (f < 1 || f > 60) return;
                    typing[0] = true;
                    bar.setProgress(f - 1);
                    typing[0] = false;
                } catch (NumberFormatException ignored) { }
            }
        });
        if (rec != null) rec.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) {
                recordedSpeed = on;
                Ui.prefs(ViewerActivity.this).edit().putBoolean("cine_recorded", on).apply();
                updateSpeedLabel();
            }
        });

        // Loop / Rock as a two-part switch.
        TextView modeT = Ui.text(c, "Mode", 13, Ui.SUB);
        modeT.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 6));
        box.addView(modeT);
        LinearLayout seg = Ui.row(c);
        seg.setBackground(Ui.rounded(Ui.BTN, Ui.dp(c, 10)));
        seg.setPadding(Ui.dp(c, 3), Ui.dp(c, 3), Ui.dp(c, 3), Ui.dp(c, 3));
        final TextView[] modes = {Ui.text(c, "Loop", 14, Ui.TEXT), Ui.text(c, "Rock (back and forth)", 14, Ui.TEXT)};
        for (int k = 0; k < 2; k++) {
            final int kk = k;
            modes[k].setGravity(Gravity.CENTER);
            modes[k].setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8));
            modes[k].setOnClickListener(new View.OnClickListener() {
                public void onClick(View x) {
                    bounce = kk == 1; playDir = 1;
                    Ui.prefs(ViewerActivity.this).edit().putBoolean("cine_rock", bounce).apply();
                    for (int q = 0; q < 2; q++) modes[q].setBackground(Ui.rounded(q == kk ? Ui.BTN_ON : 0x00000000, Ui.dp(c, 8)));
                }
            });
            modes[k].setBackground(Ui.rounded((k == 1) == bounce ? Ui.BTN_ON : 0x00000000, Ui.dp(c, 8)));
            seg.addView(modes[k], new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, k == 0 ? 1 : 2));
        }
        box.addView(seg);

        int w = Math.min(getResources().getDisplayMetrics().widthPixels - Ui.dp(c, 24), Ui.dp(c, 340));
        final android.widget.PopupWindow pw = new android.widget.PopupWindow(box, w, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        pw.setElevation(Ui.dp(c, 12));
        pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        pw.setOutsideTouchable(true);
        pw.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        num.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView t, int a, android.view.KeyEvent e) { pw.dismiss(); return true; }
        });
        box.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        int[] loc = new int[2];
        anchor.getLocationInWindow(loc);
        int sw = getResources().getDisplayMetrics().widthPixels;
        int x = Math.max(Ui.dp(c, 12), Math.min(sw - w - Ui.dp(c, 12), loc[0] + anchor.getWidth() / 2 - w / 2));
        int y = Math.max(Ui.dp(c, 30), loc[1] - box.getMeasuredHeight() - Ui.dp(c, 8));
        pw.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
    }

    /** One frame back or forward (wrapping), pausing playback first. */
    void frameStep(int d) {
        if (loop && loopSwitch != null) loopSwitch.setChecked(false);
        DicomView v = views[active];
        int n = v.count();
        if (n > 1) v.setIndex(((v.target + d) % n + n) % n);
    }

    void setClean(boolean on) {
        clean = on;
        for (DicomView d : views) if (d != null) { d.overlay = !on; d.invalidate(); }
        Ui.toast(this, on ? "Clean view: overlays hidden. Turn it off in More." : "Overlays shown.");
    }

    // ---------------- DicomView.Listener ----------------
    public void onActivated(DicomView v) { for (int k = 0; k < 4; k++) if (views[k] == v && k != active) setActive(k); }

    public void onIndexRequested(DicomView v) {
        if (tileN > 0 && !syncing) {
            int k = java.util.Arrays.asList(views).indexOf(v);
            if (k >= 0 && k < tileN && seriesOf(v) == tileSeries) { setTileBase(v.target - k); return; }
        }
        if (v != views[active]) return;
        Library.Series se = seriesOf(v);
        if (se != null && !(v.prov instanceof PlaneProvider)) Library.prefetch(se.slices(), v.target, v.scrollDir, loop && !bounce);
        if (link && !syncing) syncFrom(v);
    }

    public void onIndexChanged(DicomView v) {
        if (v == views[active]) {
            updateKey();
            if (dsaBar != null) dsaBar.indexChanged();
        }
        if (!syncing) updateRefs();
    }

    public void onWindowChanged(DicomView v) { markWl(v); }
    public void onImageReady(DicomView v) {
        updateRefs();
        if (v == views[active] && (fileVoiCount(v.img) > 0) != fileChipShown) buildPresetRow();   // the file's curves arrive with the image
    }

    /** Whether the preset row shows the "From the file" chip. */
    boolean fileChipShown;
    public void onLongPressImage(DicomView v) { presets(); }
    public void onInteractionEnd(DicomView v) { if (tool == DicomView.T_WL) updateQuick(); }

    public void onMeasureDone(DicomView v, Ann a) {
        if (activeShortcut != null) {
            resultView = v;
            resultAnn = a;
            resultList = v.annotations();
            resultRef = activeShortcut.reference;
            for (DicomView o : views) o.nextText = "";
            activeShortcut = null;
            updateResultHint();
        }
        if (a.type == DicomView.T_ABC) SmartUi.askAbcSlices(this, v, a, sliceSpacing(v), new Runnable() { public void run() { updateResultHint(); } });
    }

    /** Distance between neighbouring slices in mm (from positions, else slice thickness, else 1). */
    double sliceSpacing(DicomView v) {
        if (v.prov != null && v.count() > 1) {
            double[] a = v.prov.position(Math.max(0, v.index - 1)), b = v.prov.position(Math.min(v.count() - 1, Math.max(1, v.index)));
            if (a != null && b != null) { double d = Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2)); if (d > 0.01) return d; }
        }
        Library.Series se = seriesOf(v);
        if (se != null && !se.slices().isEmpty() && se.slices().get(0).geo().thick > 0) return se.slices().get(0).geo().thick;
        return 1;
    }

    // ---------------- study-type quick tools ----------------
    void detectStudyType(final Library.Series se) {
        if (se == null) return;
        new Thread() {
            public void run() {
                String body = "", proto = "", contrast = "";
                try {
                    Dicom.DataSet ds = Dicom.parse(Library.readFile(se.first().file));
                    body = ds.str(0x00180015); proto = ds.str(0x00181030); contrast = ds.str(0x00180010);
                } catch (Exception ignored) { }
                final String type = StudyType.detect(se.modality, study.desc, se.desc, body, proto, contrast);
                h.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        studyType = type;
                        profile = StudyType.profile(type, se.modality);
                        LinearLayout sm = quickItems.get("smart");
                        if (sm != null) ((TextView) sm.getChildAt(1)).setText(StudyType.GENERAL.equals(type) ? "Smart" : shortName(type));
                        updateQuick();
                        if (hang) { hang = false; applyHanging(type); }
                        String key = "recognized_" + study.uid;
                        if (!StudyType.GENERAL.equals(type) && !Ui.prefs(ViewerActivity.this).getBoolean(key, false)) {
                            Ui.prefs(ViewerActivity.this).edit().putBoolean(key, true).apply();
                            Ui.toast(ViewerActivity.this, "Recognized: " + profile.title + ". Tap Smart in the toolbar for tools suited to it.");
                        }
                    }
                });
            }
        }.start();
    }

    /** Default layouts by study (Settings): prior side by side, MR 2 × 2, MPR for spine CT. */
    void applyHanging(String type) {
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        if (applyUserHanging()) { Ui.toast(this, "Your default layout for " + hpLabel() + " studies."); return; }
        Hanging.Plan p = Hanging.plan(study, type, all, Platform.get().prefs("insula"));
        if (p.prior != null) startCompare(p.prior);
        else if (p.rows == 2 && p.cols == 2) { for (int i = 0; i < LAYOUTS.length; i++) if (LAYOUTS[i][0] == 2 && LAYOUTS[i][1] == 2) applyLayout(i); }
        if (p.mpr && activeSeries() != null && activeSeries().slices().size() >= 30) mpr(activeSeries());
        if (!p.why.isEmpty()) Ui.toast(this, "Default layout: " + p.why);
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

    void buildPresetRow() {
        presetRow.removeAllViews();
        DicomView v = views[active];
        Library.Series se = seriesOf(v);
        // HU windows only for images in HU: not for dose pages or dual-energy maps filed under CT
        boolean ct = se != null && "CT".equals(se.modality) && (v.img == null || (!v.img.rgb && "HU".equals(v.img.units)));
        if (ct) for (String n : Windows.forType(studyType)) {
            final Windows.Preset p = Windows.get(n);
            if (p == null) continue;
            boolean on = Math.abs(v.wc - p.level) < 0.5 && Math.abs(v.ww - p.width) < 0.5;
            presetRow.addView(chip(p.name, on, new View.OnClickListener() {
                public void onClick(View x) { DicomView d = views[active]; d.setWindow(p.level, p.width); markWl(d); buildPresetRow(); }
            }));
        }
        presetRow.addView(chip("Default", false, new View.OnClickListener() { public void onClick(View x) { views[active].defaultWindow(); markWl(views[active]); buildPresetRow(); } }));
        presetRow.addView(chip("Full range", false, new View.OnClickListener() { public void onClick(View x) { views[active].autoWindow(); markWl(views[active]); buildPresetRow(); } }));
        fileChipShown = fileVoiCount(v.img) > 0;
        if (fileChipShown) presetRow.addView(chip(v.activeVoiLut(v.img) != null ? "File curve" : "From the file…", v.activeVoiLut(v.img) != null,
                new View.OnClickListener() { public void onClick(View x) { fileVoi(); } }));
        if (ct) presetRow.addView(chip("More…", false, new View.OnClickListener() { public void onClick(View x) { presets(); } }));
    }

    TextView chip(String label, boolean on, View.OnClickListener l) {
        TextView t = Ui.text(this, label, 13.5f, on ? Ui.TEXT : Ui.SUB);
        t.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 14), Ui.dp(this, 7));
        t.setBackground(Ui.ripple(Ui.rounded(on ? Ui.BTN_ON : Ui.CARD, Ui.dp(this, 16))));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
        t.setLayoutParams(lp);
        return t;
    }

    void showSmart() {
        if (smartPanel != null) { hideSmart(); return; }
        FrameLayout dim = new FrameLayout(this);
        dim.setBackgroundColor(0x99000000);
        dim.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { hideSmart(); } });
        LinearLayout card = Ui.col(this);
        card.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 20)));
        card.setClickable(true);
        int p = Ui.dp(this, 18);
        card.setPadding(p, p, Ui.dp(this, 8), p);
        LinearLayout head = Ui.row(this);
        LinearLayout hc = Ui.col(this);
        TextView t = Ui.text(this, profile.title, 17, Ui.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hc.addView(t);
        hc.addView(Ui.text(this, StudyType.GENERAL.equals(studyType) ? "Study type not recognized: general tools" : "Tools suited to this study", 13, Ui.SUB));
        head.addView(hc, Ui.wrapWeight(1));
        head.addView(Ui.icon(this, "close", "Close", new View.OnClickListener() { public void onClick(View v) { hideSmart(); } }));
        card.addView(head);
        for (StudyType.Group g : profile.groups) {
            TextView gt = Ui.text(this, g.title.toUpperCase(java.util.Locale.getDefault()), 12, Ui.SUB);
            gt.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
            card.addView(gt);
            Ui.Flow r = new Ui.Flow(this);
            for (final StudyType.Tool tl : g.tools)
                r.addView(Ui.actionChip(this, tl.label, tl.icon, new View.OnClickListener() { public void onClick(View v) { hideSmart(); runTool(tl); } }));
            LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
            fl.rightMargin = Ui.dp(this, 10);
            card.addView(r, fl);
        }
        TextView q = Ui.text(this, "Study quality ›", 14, Ui.VALUE);
        q.setPadding(0, Ui.dp(this, 16), 0, 0);
        q.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { hideSmart(); SmartUi.showQuality(ViewerActivity.this, activeSeries()); } });
        card.addView(q);
        ScrollView sv = new ScrollView(this);
        sv.addView(card);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        cl.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 8), Ui.dp(this, 8));
        dim.addView(sv, cl);
        rootView.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        if (!Motion.reduced) { dim.setAlpha(0); dim.animate().alpha(1).setDuration(180).start(); Ui.appear(sv); }
        smartPanel = dim;
    }

    void hideSmart() {
        if (smartPanel != null) Ui.vanish(smartPanel);
        smartPanel = null;
    }

    void runTool(StudyType.Tool t) {
        Library.Series se = activeSeries();
        switch (t.kind) {
            case "win": {
                Windows.Preset p = Windows.get(t.arg);
                if (p == null) return;
                DicomView v = views[active];
                v.setWindow(p.level, p.width);
                markWl(v);
                primaryTool = DicomView.T_WL;
                showPalette(false);
                break;
            }
            case "mpr": case "slab": {
                if (se == null) return;
                Intent i = new Intent(this, MprActivity.class).putExtra("series", se.uid);
                if (t.kind.equals("mpr")) i.putExtra(MprActivity.EXTRA_PLANE, t.arg.equals("coronal") ? 1 : t.arg.equals("sagittal") ? 2 : 0);
                else {
                    String[] a = t.arg.split(":");
                    i.putExtra(MprActivity.EXTRA_SLAB_MODE, a[0].equals("minip") ? Volume.MINIP : Volume.MIP);
                    i.putExtra(MprActivity.EXTRA_SLAB_MM, Double.parseDouble(a[1]));
                }
                startActivity(i);
                break;
            }
            case "tool": {
                int id = t.arg.equals("angle") ? DicomView.T_ANGLE : t.arg.equals("ellipse") ? DicomView.T_ELLIPSE : t.arg.equals("cobb") ? DicomView.T_COBB : DicomView.T_LENGTH;
                showPalette(true);
                selectTool(id);
                break;
            }
            case "short": startShortcut(StudyType.shortcut(t.arg)); break;
            case "3d": {
                if (se == null) return;
                if (se.slices().size() < 10) { Ui.toast(this, "3D needs a stack of at least 10 slices. Choose a series with more images."); return; }
                startActivity(new Intent(this, VrtActivity.class).putExtra(VrtActivity.EXTRA_SERIES, se.uid).putExtra(VrtActivity.EXTRA_PRESET, t.arg));
                break;
            }
        }
    }

    void startShortcut(StudyType.Shortcut s) {
        if (s == null) return;
        activeShortcut = s;
        for (DicomView v : views) v.nextText = s.tool == DicomView.T_ABC ? "" : s.label;
        showPalette(true);
        selectTool(s.tool);
        hintText.setText(s.label + ": " + s.how);
        showHint(true);
    }

    void endShortcut() {
        activeShortcut = null;
        resultAnn = null;
        resultList = null;
        for (DicomView v : views) v.nextText = "";
        showHint(false);
    }
    public void onImageTap(DicomView v, float x, float y) { if (tool == Ann.T_TRI) triangulate(v, x, y); }

    boolean triWarned;

    /** Triangulation: the tapped point is found in every other viewport showing the same scan, which jumps to it. */
    void triangulate(DicomView src, float ix, float iy) {
        if (src.prov == null || src.img == null) return;
        double[] sp = Triangulate.spacing(src.prov, src.index, src.img.colSp, src.img.rowSp);
        double[] P = Triangulate.toPatient(src.prov, src.index, sp, ix, iy);
        src.triMark = new float[]{ix, iy};
        src.invalidate();
        if (P == null) { if (!triWarned) { triWarned = true; Ui.toast(this, "This series has no position data, so it can't be triangulated."); } return; }
        String fr = src.prov.frameOfRef();
        int found = 0;
        for (int k = 0; k < visibleCount(); k++) {
            DicomView o = views[k];
            if (o == src || o.prov == null) continue;
            if (fr == null || !fr.equals(o.prov.frameOfRef())) { o.triMark = null; o.invalidate(); continue; }
            double[] r = Triangulate.locate(o.prov, P, o.img != null ? o.img.colSp : 0, o.img != null ? o.img.rowSp : 0);
            if (r == null) continue;
            if ((int) r[0] != o.target) o.setIndex((int) r[0]);
            o.triMark = new float[]{(float) r[1], (float) r[2]};
            o.invalidate();
            found++;
        }
        updateRefs();
        if (found == 0 && !triWarned) {
            triWarned = true;
            Ui.toast(this, visibleCount() < 2 ? "Triangulation: show two or more series of the same scan (Layout), then tap one; the others jump to the same point." : "No other viewport shows the same scan, so there's nothing to triangulate.");
        }
    }

    public void onArrowCreated(final DicomView v, final Ann a) {
        LinearLayout l = Ui.col(this);
        int p = Ui.dp(this, 20);
        l.setPadding(p, p / 2, p, 0);
        final EditText e = Ui.field(this, "Label (optional)");
        l.addView(e);
        new AlertDialog.Builder(this).setTitle("Arrow label").setView(l)
                .setPositiveButton("Add", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { v.setLabel(a, e.getText().toString()); } })
                .setNegativeButton("No label", null).show();
    }

    int viewIndex(DicomView v) { for (int k = 0; k < 4; k++) if (views[k] == v) return k; return -1; }

    /**
     * Moves linked viewports to the slice matching the source. For parallel stacks with positions, the target is the
     * slice nearest the source position plus the viewports' alignment offset (zero within one study; set from the
     * stack centres or by "Align here" across studies). Otherwise indices are matched proportionally.
     */
    void syncFrom(DicomView src) {
        if (src.prov == null) return;
        int si = viewIndex(src);
        double[] sp = Compare.middle(src.prov, src.target), so = src.prov.orientation(src.target);
        syncing = true;
        for (int k = 0; k < visibleCount(); k++) {
            DicomView o = views[k];
            if (o == src || o.prov == null || o.count() == 0) continue;
            int target;
            double[] oo = o.prov.orientation(0);
            if (sp != null && so != null && oo != null && o.prov.position(0) != null) {
                double[] n = Volume.norm(Library.cross(oo));
                // Different planes (for example axial vs sagittal) are shown with cross-references instead.
                if (Math.abs(Library.dot(Volume.norm(Library.cross(so)), n)) < 0.7) continue;
                target = Compare.nearest(o.prov, n, Library.dot(sp, n) + align[k] - align[si]);
            } else {
                target = Math.round(src.target * (o.count() - 1) / (float) Math.max(1, src.count() - 1));
            }
            if (target >= 0 && target != o.target) o.setIndex(target);
        }
        syncing = false;
        updateRefs();
    }

    /** Sets viewport k's offset so its stack lines up with another shown viewport (centres match across studies). */
    void autoAlign(int k) {
        align[k] = 0;
        DicomView v = views[k];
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

    /** Treats the slices currently shown in all linked viewports as the same anatomy. */
    void alignHere() {
        DicomView src = views[active];
        if (src.prov == null || visibleCount() < 2) { Ui.toast(this, "Show two or more series side by side first, for example with Compare."); return; }
        double[] sp = Compare.middle(src.prov, src.index);
        int changed = 0;
        for (int k = 0; k < visibleCount(); k++) {
            DicomView o = views[k];
            if (k == active || o.prov == null) continue;
            double[] op = o.prov.position(o.index), oo = o.prov.orientation(o.index);
            if (sp == null || op == null || oo == null) continue;
            double[] n = Volume.norm(Library.cross(oo));
            align[k] = align[active] + (Library.dot(op, n) - Library.dot(sp, n));
            changed++;
        }
        if (!link) { link = true; if (linkSwitch != null) linkSwitch.setChecked(true); }
        Ui.toast(this, changed > 0 ? "Aligned. Linked viewports now scroll together from these slices." : "These series have no position data; they're linked by slice number instead.");
        updateQuick();
    }

    // ---------------- comparison with other studies ----------------
    void compare() {
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        final List<Library.Study> rel = Compare.related(study, all);
        if (rel.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Compare")
                    .setMessage("There are no other studies of this patient in your library.\n\nImport or download a prior study (same patient ID), then tap Compare again. You can also show any series with the series name › From another study.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        if (rel.size() == 1) { startCompare(rel.get(0)); return; }
        String[] labels = new String[rel.size()];
        for (int i = 0; i < rel.size(); i++) {
            Library.Study o = rel.get(i);
            boolean prior = (o.date + o.time).compareTo(study.date + study.time) < 0;
            labels[i] = Library.fmtDateLong(o.date) + (prior ? "  (prior)" : "  (later)") + "\n" + o.modalities() + "   " + (o.desc.isEmpty() ? "" : o.desc);
        }
        Ui.sheetList(this, "Compare with", labels, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { startCompare(rel.get(w)); }
        });
    }

    void startCompare(Library.Study other) {
        tileN = 0;
        Library.Series cur = activeSeries();
        if (cur == null && !seriesList.isEmpty()) cur = seriesList.get(0);
        if (cur == null) return;
        Library.Series match = Compare.bestMatch(cur, other);
        if (match == null) { Ui.toast(this, "That study has no images to compare."); return; }
        if (seriesOf(views[0]) != cur) load(0, cur);
        views[1].setProvider(null, 0);
        applyLayout(2);
        load(1, match);
        setActive(0);
        if (!link) { link = true; if (linkSwitch != null) linkSwitch.setChecked(true); }
        syncFrom(views[0]);
        updateHeaders();
        boolean prior = (other.date + other.time).compareTo(study.date + study.time) < 0;
        Ui.toast(this, "Comparing with the " + (prior ? "prior" : "later") + " study of " + Library.fmtDateLong(other.date)
                + ". Scrolling is linked. If the anatomy doesn't line up, scroll one side to match and tap Align.");
    }

    // ---------------- remembered window settings ----------------
    boolean rememberWl() { return Ui.prefs(this).getBoolean("remember_wl", true); }

    void markWl(DicomView v) {
        int k = viewIndex(v);
        if (k < 0) return;
        wlTouched[k] = true;
        h.removeCallbacks(saveWl);
        h.postDelayed(saveWl, 700);
    }

    void saveWindows() {
        if (!rememberWl()) return;
        for (int k = 0; k < 4; k++) {
            Library.Series se = seriesOf(views[k]);
            if (se != null && wlTouched[k] && !DsaBar.on(views[k])) { Store.saveWindow(this, se.uid, views[k].wc, views[k].ww); wlTouched[k] = false; }
        }
    }

    // ---------------- quick bar ----------------
    View buildQuickBar() {
        quick = Ui.row(this);
        quick.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 2));
        // Viewing
        qItem("smart", "smart", "Smart", new View.OnClickListener() { public void onClick(View v) { showSmart(); } });
        qItem("scroll", "layers", "Scroll", new View.OnClickListener() { public void onClick(View v) { primaryTool = DicomView.T_SCROLL; showPalette(false); } });
        qItem("window", "brightness", "Window", new View.OnClickListener() { public void onClick(View v) { primaryTool = DicomView.T_WL; showPalette(false); } });
        qItem("presets", "sliders", "Presets", new View.OnClickListener() { public void onClick(View v) { presets(); } });
        qItem("tri", "tri", "Tri", new View.OnClickListener() { public void onClick(View v) {
            primaryTool = Ann.T_TRI; showPalette(false);
            if (visibleCount() < 2) Ui.toast(ViewerActivity.this, "Triangulation: show two or more series of the same scan (Layout), then tap one; the others jump to the same point.");
        } });
        quick.addView(barSep());
        // Measuring
        qItem("measure", "ruler", "Measure", new View.OnClickListener() { public void onClick(View v) { showPalette(!railOpen); } });
        quick.addView(barSep());
        // Playback: Back, Play with its speed arrow, and Next in one shared box
        qItem("prevf", "prevframe", "Back", new View.OnClickListener() { public void onClick(View v) { frameStep(-1); } });
        qItem("play", "play", "Play", new View.OnClickListener() { public void onClick(View v) { if (loopSwitch != null) loopSwitch.setChecked(!loop); } });
        speedArrow();
        qItem("nextf", "nextframe", "Next", new View.OnClickListener() { public void onClick(View v) { frameStep(1); } });
        playbackGroup();
        qItem("dsa", "dsa", "DSA", new View.OnClickListener() { public void onClick(View v) { dsaBar.toggle(); } });
        quick.addView(barSep());
        // Reformats and comparison
        qItem("mpr", "lay3v", "MPR", new View.OnClickListener() { public void onClick(View v) { mprInViewer(0, -1); } });
        joinSplit("mpr", "mprarrow", null, "MPR options", new View.OnClickListener() { public void onClick(View v) { mprMenu(); } });
        qItem("vrt", "orbit", "3D Beta", new View.OnClickListener() { public void onClick(View v) { vrt(activeSeries()); } });
        qItem("compare", "compare", "Compare", new View.OnClickListener() { public void onClick(View v) { compare(); } });
        quick.addView(barSep());
        // Layout and viewports
        qItem("layout", "lay4", "Layout", new View.OnClickListener() { public void onClick(View v) { pickLayout(); } });
        qItem("link", "link", "Link", new View.OnClickListener() { public void onClick(View v) { if (linkSwitch != null) linkSwitch.setChecked(!link); } });
        qItem("align", "align", "Align", new View.OnClickListener() { public void onClick(View v) { alignHere(); } });
        qItem("reset", "reset", "Reset", new View.OnClickListener() { public void onClick(View v) { resetAll(); } });
        qItem("more", "menu", "More", new View.OnClickListener() { public void onClick(View v) { drawer.open(); } });
        return quick;
    }

    void qItem(String key, String icon, String label, View.OnClickListener l) {
        LinearLayout t = Ui.col(this);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4));
        ImageView iv = Ui.iconView(this, icon, 22, Ui.TEXT);
        t.addView(iv);
        TextView tv = Ui.text(this, label, 11, Ui.SUB);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(0, Ui.dp(this, 3), 0, 0);
        t.addView(tv);
        t.setOnClickListener(l);
        Ui.tooltip(t, label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 62), Ui.dp(this, 58));
        lp.setMargins(Ui.dp(this, 3), Ui.dp(this, 2), Ui.dp(this, 3), Ui.dp(this, 2));
        quick.addView(t, lp);
        quickItems.put(key, t);
        setQuickOn(key, false);
    }

    /**
     * The arrow next to Play, joined to it as one visible split button: an outlined, lightly filled box with a thin
     * line between the two parts, so it reads as a button (and its arrow as part of it) before it's touched. The left
     * part plays or pauses and fills blue while playing; the arrow, pointing up because its panel opens upwards,
     * shows the loop speed and opens the speed panel.
     */
    void speedArrow() {
        joinSplit("play", "speed", String.valueOf(fps), "Loop speed and mode", new View.OnClickListener() { public void onClick(View v) { speedPicker(); } });
    }

    /**
     * Joins quick item mainKey with a new arrow part (arrowKey) into one split button: an outlined, lightly filled
     * box with a thin line between the parts. The arrow points up because its panel opens upwards; value, if given,
     * shows under it (the loop speed, say).
     */
    void joinSplit(String mainKey, String arrowKey, String value, String tip, View.OnClickListener onArrow) {
        LinearLayout main = quickItems.get(mainKey);
        int at = quick.indexOfChild(main);
        quick.removeView(main);
        LinearLayout group = Ui.row(this);
        GradientDrawable box = new GradientDrawable();
        box.setColor(Ui.TOOL_FILL);
        box.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.TOOL_EDGE);
        box.setCornerRadius(Ui.dp(this, 12));
        group.setBackground(box);
        group.setPadding(Ui.dp(this, 1), Ui.dp(this, 1), Ui.dp(this, 1), Ui.dp(this, 1));
        group.addView(main, new LinearLayout.LayoutParams(Ui.dp(this, 56), ViewGroup.LayoutParams.MATCH_PARENT));
        View line = new View(this);
        line.setBackgroundColor(0xFF55555C);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(Math.max(1, Ui.dp(this, 1)), ViewGroup.LayoutParams.MATCH_PARENT);
        llp.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        group.addView(line, llp);
        LinearLayout t = Ui.col(this);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        t.addView(Ui.iconView(this, "chevronu", 18, Ui.TEXT));
        TextView tv = Ui.text(this, value == null ? "" : value, 11, Ui.VALUE);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(0, Ui.dp(this, 4), 0, 0);
        if (value == null) tv.setVisibility(View.GONE);
        t.addView(tv);
        t.setOnClickListener(onArrow);
        t.setContentDescription(tip);
        Ui.tooltip(t, tip);
        t.setBackground(Ui.ripple(sideRound(0x00000000, false)));
        group.addView(t, new LinearLayout.LayoutParams(Ui.dp(this, 34), ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 58));
        glp.setMargins(Ui.dp(this, 3), Ui.dp(this, 2), Ui.dp(this, 3), Ui.dp(this, 2));
        quick.addView(group, at, glp);
        quickItems.put(arrowKey, t);
        grouped.add(mainKey);
        setQuickOn(mainKey, false);
    }

    /** A short list that opens upwards from a bottom-bar arrow, like the speed panel. */
    void upMenu(View anchor, String title, final List<String> labels, final List<Runnable> acts) {
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 8));
        box.setBackground(Ui.rounded(0xF7232326, Ui.dp(this, 14)));
        TextView tt = Ui.text(this, title, 13, Ui.SUB);
        tt.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 6));
        box.addView(tt);
        int w = Math.min(getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 24), Ui.dp(this, 330));
        final android.widget.PopupWindow pw = new android.widget.PopupWindow(box, w, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        for (int i = 0; i < labels.size(); i++) {
            final int fi = i;
            String l = labels.get(i);
            if (l.equals("-")) { View d = new View(this); d.setBackgroundColor(Ui.LINE); LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1); dl.setMargins(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4)); box.addView(d, dl); continue; }
            TextView it = Ui.text(this, l, 15, Ui.TEXT);
            it.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11));
            it.setBackground(Ui.ripple(Ui.rounded(0x00000000, Ui.dp(this, 8))));
            it.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pw.dismiss(); acts.get(fi).run(); } });
            box.addView(it);
        }
        pw.setElevation(Ui.dp(this, 12));
        pw.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        pw.setOutsideTouchable(true);
        box.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        int[] loc = new int[2];
        anchor.getLocationInWindow(loc);
        int sw = getResources().getDisplayMetrics().widthPixels;
        int x = Math.max(Ui.dp(this, 12), Math.min(sw - w - Ui.dp(this, 12), loc[0] + anchor.getWidth() / 2 - w / 2));
        int y = Math.max(Ui.dp(this, 30), loc[1] - box.getMeasuredHeight() - Ui.dp(this, 8));
        pw.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
    }

    /** A thin vertical line between groups of tools on the bottom bar. */
    View barSep() {
        View v = new View(this);
        v.setBackgroundColor(0xFF3A3A40);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, Ui.dp(this, 1)), Ui.dp(this, 34));
        lp.setMargins(Ui.dp(this, 5), 0, Ui.dp(this, 5), 0);
        lp.gravity = Gravity.CENTER_VERTICAL;
        v.setLayoutParams(lp);
        return v;
    }

    LinearLayout playGroup;

    /**
     * Puts Back, Play (with its speed arrow), and Next into one shared outer box, each keeping its own border, so the
     * playback controls read as one set.
     */
    void playbackGroup() {
        View back = quickItems.get("prevf"), next = quickItems.get("nextf"), play = (View) quickItems.get("play").getParent();
        int at = quick.indexOfChild(back);
        quick.removeView(back); quick.removeView(play); quick.removeView(next);
        playGroup = Ui.row(this);
        playGroup.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1C1C1F);
        g.setStroke(Math.max(1, Ui.dp(this, 1)), 0xFF46464C);
        g.setCornerRadius(Ui.dp(this, 15));
        playGroup.setBackground(g);
        playGroup.setPadding(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
        int h = Ui.dp(this, 54);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(Ui.dp(this, 54), h);
        sl.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        playGroup.addView(back, sl);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, h);
        pl.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        playGroup.addView(play, pl);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(Ui.dp(this, 54), h);
        nl.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        playGroup.addView(next, nl);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gl.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
        gl.gravity = Gravity.CENTER_VERTICAL;
        quick.addView(playGroup, at, gl);
    }

    final java.util.Set<String> grouped = new java.util.HashSet<>();

    /** A rounded rectangle with only its left (or right) corners rounded, for the two halves of a split button. */
    GradientDrawable sideRound(int color, boolean left) {
        float r = Ui.dp(this, 11);
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadii(left ? new float[]{r, r, 0, 0, 0, 0, r, r} : new float[]{0, 0, r, r, r, r, 0, 0});
        return d;
    }

    void setQuickOn(String key, boolean on) {
        LinearLayout t = quickItems.get(key);
        if (t == null) return;
        t.setBackground(grouped.contains(key) ? Ui.ripple(sideRound(on ? Ui.BTN_ON : 0x00000000, true)) : Ui.toolBox(this, on));
        ((TextView) t.getChildAt(1)).setTextColor(on ? Ui.TEXT : Ui.SUB);
    }

    void updateQuick() {
        if (quick == null) return;
        setQuickOn("scroll", !railOpen && tool == DicomView.T_SCROLL);
        setQuickOn("tri", !railOpen && tool == Ann.T_TRI);
        setQuickOn("window", !railOpen && tool == DicomView.T_WL);
        setQuickOn("measure", railOpen);
        setQuickOn("play", loop);
        LinearLayout p = quickItems.get("play");
        ((ImageView) p.getChildAt(0)).setImageDrawable(new Icons(loop ? "pause" : "play", Ui.TEXT));
        ((TextView) p.getChildAt(1)).setText(loop ? "Pause" : "Play");
        updateSpeedLabel();
        boolean multi = visibleCount() > 1;
        quickItems.get("link").setVisibility(multi ? View.VISIBLE : View.GONE);
        quickItems.get("align").setVisibility(multi ? View.VISIBLE : View.GONE);
        setQuickOn("link", link);
        DicomView av = views[active];
        boolean dsaOk = av.prov != null && Dsa.applicable(DsaBar.base(av));
        quickItems.get("dsa").setVisibility(dsaOk ? View.VISIBLE : View.GONE);
        ((View) quickItems.get("mpr").getParent()).setVisibility(reformattable(seriesOf(av)) || av.prov instanceof PlaneProvider ? View.VISIBLE : View.GONE);
        setQuickOn("mpr", av.prov instanceof PlaneProvider);
        setQuickOn("dsa", DsaBar.on(av));
        // Window presets appear while the brightness tool is in use.
        if (presetScroll != null) {
            boolean wl = !railOpen && tool == DicomView.T_WL;
            if (wl != (presetScroll.getVisibility() == View.VISIBLE)) Ui.smoothNext((ViewGroup) presetScroll.getParent());
            presetScroll.setVisibility(wl ? View.VISIBLE : View.GONE);
            if (wl) buildPresetRow();
        }
    }

    /**
     * The layout panel: Series (viewports of different series), Images (consecutive images of one series side by
     * side, scrolled together), Study (this study beside the patient's other studies), MPR, and your default layout
     * for this kind of study.
     */
    void pickLayout() {
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        LinearLayout c = Ui.col(this);
        final boolean wide = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        boolean planes = views[active].prov instanceof PlaneProvider;
        String[] seriesNames = {"Single", "2 stacked", "2 side by side", "3 stacked", "3 side by side", "2 × 2"};

        Ui.sheetSection(this, c, "Series", "A different series in each viewport");
        LinearLayout r1 = null;
        for (int i = 0; i < LAYOUTS.length; i++) {
            final int k = i;
            if (i % 3 == 0) { r1 = tileRow(); c.addView(r1); }
            addTile(r1, layoutTile(LAYOUT_ICONS[i], seriesNames[i], tileN == 0 && layout == i && !planes, new Runnable() { public void run() { dlg[0].dismiss(); tileN = 0; applyLayout(k); } }), 3);
        }

        Ui.sheetSection(this, c, "Images", "Consecutive images of this series, scrolled together");
        LinearLayout r2 = tileRow();
        final int[][] tiles = wide ? new int[][]{{1, 2}, {1, 3}, {2, 2}} : new int[][]{{2, 1}, {3, 1}, {2, 2}};
        for (final int[] t : tiles)
            addTile(r2, layoutTile(layoutIcon(t[0], t[1]), t[0] * t[1] + " images", tileN == t[0] * t[1], new Runnable() { public void run() { dlg[0].dismiss(); tileImages(t[0], t[1]); } }), 3);
        c.addView(r2);

        Ui.sheetSection(this, c, "Studies", "This study beside the patient's other studies");
        LinearLayout r3 = tileRow();
        addTile(r3, layoutTile(wide ? "lay2h" : "lay2v", "2 studies", false, new Runnable() { public void run() { dlg[0].dismiss(); studyGrid(wide ? 1 : 2, wide ? 2 : 1); } }), 3);
        addTile(r3, layoutTile("lay4", "4 studies", false, new Runnable() { public void run() { dlg[0].dismiss(); studyGrid(2, 2); } }), 3);
        addTile(r3, new View(this), 3);
        c.addView(r3);

        if (reformattable(activeSeries())) {
            Ui.sheetSection(this, c, "MPR", "This series in other planes, side by side");
            LinearLayout r4 = tileRow();
            addTile(r4, layoutTile(wide ? "lay3h" : "lay3v", "3 planes", planes && visibleCount() == 3, new Runnable() { public void run() { dlg[0].dismiss(); mprInViewer(0, -1); } }), 3);
            addTile(r4, layoutTile(wide ? "lay2h" : "lay2v", "Other 2 planes", planes && visibleCount() == 2, new Runnable() { public void run() { dlg[0].dismiss(); mprInViewer(2, -1); } }), 3);
            addTile(r4, layoutTile("cube", "Advanced", false, new Runnable() { public void run() { dlg[0].dismiss(); mpr(activeSeries()); } }), 3);
            c.addView(r4);
        }

        Ui.sheetSection(this, c, "Default for " + hpLabel() + " studies", "Open this kind of study with the current layout");
        LinearLayout r5 = Ui.row(this);
        Button save = Ui.btn(this, "Save as default", new View.OnClickListener() { public void onClick(View v) { dlg[0].dismiss(); saveHanging(); } });
        Button reload = Ui.btn(this, "Apply default", new View.OnClickListener() { public void onClick(View v) { dlg[0].dismiss(); if (!applyUserHanging()) Ui.toast(ViewerActivity.this, "No default saved for " + hpLabel() + " studies yet."); } });
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1);
        bl.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
        r5.addView(save, bl);
        r5.addView(reload, new LinearLayout.LayoutParams(bl));
        c.addView(r5);
        if (!Ui.prefs(this).getString("hp_user_" + hpKey(), "").isEmpty()) {
            TextView forget = Ui.text(this, "Forget the saved default", 14, Ui.VALUE);
            forget.setGravity(Gravity.CENTER);
            forget.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
            forget.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { dlg[0].dismiss(); Ui.prefs(ViewerActivity.this).edit().remove("hp_user_" + hpKey()).apply(); Ui.toast(ViewerActivity.this, "Default layout forgotten."); } });
            c.addView(forget);
        }
        dlg[0] = Ui.sheet(this, "Layout", c);
        dlg[0].show();
    }

    LinearLayout tileRow() {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, -3), 0, Ui.dp(this, -3), 0);
        return r;
    }

    /** Adds a tile taking 1/perRow of the width, all tiles in a sheet the same height. */
    void addTile(LinearLayout row, View tile, int perRow) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, perRow > 3 ? 62 : 70), 1);
        row.addView(tile, lp);
    }

    String layoutIcon(int r, int c) {
        if (r == 1 && c == 1) return "lay1";
        if (r == 2 && c == 1) return "lay2v";
        if (r == 1 && c == 2) return "lay2h";
        if (r == 3 && c == 1) return "lay3v";
        if (r == 1 && c == 3) return "lay3h";
        return "lay4";
    }

    void layoutSection(LinearLayout c, String title, String sub) {
        TextView t = Ui.text(this, title, 14, Ui.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(0, Ui.dp(this, 12), 0, sub == null ? Ui.dp(this, 6) : 0);
        c.addView(t);
        if (sub != null) { TextView s2 = Ui.text(this, sub, 12, Ui.SUB); s2.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 6)); c.addView(s2); }
    }

    View layoutTile(String icon, String label, boolean on, final Runnable r) {
        LinearLayout t = Ui.col(this);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(on ? Ui.BTN_ON : Ui.TOOL_FILL);
        g.setStroke(Math.max(1, Ui.dp(this, 1)), on ? Ui.BTN_ON : Ui.TOOL_EDGE);
        g.setCornerRadius(Ui.dp(this, 12));
        t.setBackground(Ui.ripple(g));
        t.addView(Ui.iconView(this, icon, 24, Ui.TEXT));
        if (label != null) {
            TextView l = Ui.text(this, label, 11.5f, on ? Ui.TEXT : Ui.SUB);
            l.setSingleLine(true);
            l.setEllipsize(android.text.TextUtils.TruncateAt.END);
            l.setGravity(Gravity.CENTER);
            l.setPadding(Ui.dp(this, 2), Ui.dp(this, 5), Ui.dp(this, 2), 0);
            t.addView(l, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        FrameLayout f = new FrameLayout(this);
        f.setPadding(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
        f.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return f;
    }

    int layoutFor(int r, int c) {
        for (int i = 0; i < LAYOUTS.length; i++) if (LAYOUTS[i][0] == r && LAYOUTS[i][1] == c) return i;
        return 0;
    }

    // ---------------- image tiles ----------------
    int tileN;
    Library.Series tileSeries;

    void tileImages(int r, int c) {
        Library.Series se = activeSeries();
        if (se == null) return;
        int start = views[active].index;
        tileN = 0;
        for (int k = 0; k < r * c; k++) views[k].setProvider(null, 0);
        int l = layoutFor(r, c);
        applyLayout(l);
        if (r * c == 1) return;
        tileSeries = se;
        tileN = r * c;
        if (linkSwitch != null) linkSwitch.setChecked(false);
        link = false;
        for (int k = 0; k < tileN; k++) {
            load(k, se);
            if (k > 0) views[k].planeChips = false;
        }
        setTileBase(start);
        setActive(0);
        updateQuick();
        Ui.toast(this, "Image tiles: " + tileN + " consecutive images. Scrolling moves them together; choose a Series layout to go back.");
    }

    void setTileBase(int base) {
        int n = views[0].count();
        base = Math.max(0, Math.min(Math.max(0, n - tileN), base));
        syncing = true;
        for (int k = 0; k < tileN; k++) { int i = Math.min(n - 1, base + k); if (views[k].target != i) views[k].setIndex(i); }
        syncing = false;
        updateRefs();
    }

    /** This study and up to r × c − 1 other studies of the patient, newest first, each with its best-matching series. */
    void studyGrid(int r, int c) {
        tileN = 0;
        Library.Series cur = activeSeries();
        if (cur == null && !seriesList.isEmpty()) cur = seriesList.get(0);
        if (cur == null) return;
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        List<Library.Study> others = Compare.related(study, all);
        Collections.sort(others, new java.util.Comparator<Library.Study>() { public int compare(Library.Study a, Library.Study b) { return (b.date + b.time).compareTo(a.date + a.time); } });
        int n = r * c;
        if (others.isEmpty()) { Ui.toast(this, "The library has no other studies of this patient. Import a prior study to compare."); return; }
        for (int k = 0; k < n; k++) views[k].setProvider(null, 0);
        applyLayout(layoutFor(r, c));
        load(0, cur);
        int k = 1;
        for (Library.Study o : others) {
            if (k >= n) break;
            Library.Series match = Compare.bestMatch(cur, o);
            if (match != null) load(k++, match);
        }
        setActive(0);
        if (linkSwitch != null) linkSwitch.setChecked(true);
        link = true;
        syncFrom(views[0]);
        updateHeaders();
        updateQuick();
    }

    // ---------------- your default layouts ----------------
    String hpKey() {
        Library.Series se = activeSeries();
        return (se == null ? "" : se.modality) + "|" + (studyType == null ? "" : studyType);
    }

    String hpLabel() {
        Library.Series se = activeSeries();
        String t = studyType == null || studyType.isEmpty() || StudyType.GENERAL.equals(studyType) ? "" : " " + shortName(studyType);
        return (se == null ? "" : se.modality) + t;
    }

    void saveHanging() {
        String v;
        boolean mprShown = false;
        for (int k = 0; k < visibleCount(); k++) if (views[k].prov instanceof PlaneProvider) mprShown = true;
        int r = LAYOUTS[layout][0], c = LAYOUTS[layout][1];
        if (tileN > 0) v = "tiles:" + r + "x" + c;
        else if (mprShown) v = "mpr:" + visibleCount();
        else v = "grid:" + r + "x" + c;
        Ui.prefs(this).edit().putString("hp_user_" + hpKey(), v).apply();
        Ui.toast(this, "Saved: " + hpLabel() + " studies open like this from now on.");
    }

    boolean applyUserHanging() {
        String v = Ui.prefs(this).getString("hp_user_" + hpKey(), "");
        if (v.isEmpty()) return false;
        try {
            if (v.startsWith("tiles:")) { String[] rc = v.substring(6).split("x"); tileImages(Integer.parseInt(rc[0]), Integer.parseInt(rc[1])); }
            else if (v.startsWith("mpr:")) mprInViewer(Integer.parseInt(v.substring(4)) >= 3 ? 0 : 2, -1);
            else { String[] rc = v.substring(5).split("x"); tileN = 0; applyLayout(layoutFor(Integer.parseInt(rc[0]), Integer.parseInt(rc[1]))); }
            return true;
        } catch (Exception e) { return false; }
    }

    void resetAll() {
        for (int k = 0; k < 4; k++) {
            DicomView d = views[k];
            d.invert = false;
            d.resetView();
            d.defaultWindow();
            Library.Series se = seriesOf(d);
            if (se != null) Store.clearWindow(this, se.uid);
            wlTouched[k] = false;
        }
        Ui.toast(this, "View reset. Window settings are back to the file's defaults.");
    }

    // ---------------- first-use tips ----------------
    View tips;

    void showTips(FrameLayout root) {
        FrameLayout dim = new FrameLayout(this);
        dim.setBackgroundColor(0xCC000000);
        dim.setClickable(true);
        LinearLayout card = Ui.col(this);
        card.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 18)));
        int p = Ui.dp(this, 20);
        card.setPadding(p, p, p, Ui.dp(this, 12));
        TextView t = Ui.text(this, "Quick tips", 20, Ui.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        card.addView(t);
        String[][] rows = {
                {"layers", "Swipe up or down to scroll. Flick to glide through the series."},
                {"crossref", "Drag along the right edge to jump anywhere in the series."},
                {"move", "Pinch to zoom, drag with two fingers to pan, double-tap to fit."},
                {"brightness", "Window tool: drag sideways for contrast, up or down for brightness. Your setting is remembered."},
                {"sliders", "Long-press the image for window presets."},
                {"pencil", "The pencil opens measuring tools right beside it."},
                {"compare", "Compare shows a prior study side by side, scrolling together."}};
        for (String[] r : rows) {
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 10), 0, 0);
            row.addView(Ui.iconView(this, r[0], 24, Ui.ACCENT));
            TextView tv = Ui.text(this, r[1], 14.5f, Ui.TEXT);
            tv.setPadding(Ui.dp(this, 14), 0, 0, 0);
            row.addView(tv, Ui.wrapWeight(1));
            card.addView(row);
        }
        Button ok = Ui.pill(this, "Got it", null, new View.OnClickListener() { public void onClick(View v) { dismissTips(); } });
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, -2);
        ol.topMargin = Ui.dp(this, 16);
        card.addView(ok, ol);
        ScrollView sv = new ScrollView(this);
        sv.addView(card);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(Math.min(Ui.dp(this, 420), getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32)), ViewGroup.LayoutParams.WRAP_CONTENT);
        cl.gravity = Gravity.CENTER;
        dim.addView(sv, cl);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        tips = dim;
    }

    void dismissTips() {
        if (tips != null && tips.getParent() != null) ((ViewGroup) tips.getParent()).removeView(tips);
        tips = null;
        Ui.prefs(this).edit().putBoolean("viewer_tips_v2", true).apply();
    }

    /** Draws where each other viewport's current slice cuts through this viewport's image. */
    void updateRefs() {
        int n = visibleCount();
        for (int k = 0; k < 4; k++) {
            DicomView t = views[k];
            t.refLines.clear();
            if (!crossRefs || n < 2 || k >= n || t.prov == null || t.img == null) { t.invalidate(); continue; }
            double[] tp = t.prov.position(t.index), to = t.prov.orientation(t.index);
            String fr = t.prov.frameOfRef();
            double[] tsp = Triangulate.spacing(t.prov, t.index, t.img.colSp, t.img.rowSp);   // the file's own, where there is one: a calibration doesn't move the image
            double cs = tsp == null ? 0 : tsp[0], rs = tsp == null ? 0 : tsp[1];
            if (tp == null || to == null || fr == null || cs <= 0 || rs <= 0) { t.invalidate(); continue; }
            for (int j = 0; j < n; j++) {
                DicomView o = views[j];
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
            t.invalidate();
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

    // ---------------- actions ----------------
    void pickSeries() {
        final List<Library.Series> opts = new ArrayList<>(seriesList);
        List<String> labels = new ArrayList<>();
        for (Library.Series s : opts) labels.add(s.number + "   " + (s.desc.isEmpty() ? s.modality : s.desc) + "   (" + s.slices().size() + ")");
        labels.add("From another study…");
        Ui.sheetList(this, "Series", labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                if (w < opts.size()) load(active, opts.get(w)); else pickOtherStudy();
            }
        });
    }

    void pickOtherStudy() {
        final List<Library.Series> all = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (Library.Series s : Library.allSeries()) {
            if (s.study == study || s.slices().isEmpty()) continue;
            all.add(s);
            labels.add((teacher ? "" : s.study.patientName + "   ") + Library.fmtDateLong(s.study.date) + "\n" + s.modality + "   " + s.label() + "   (" + s.slices().size() + ")");
        }
        if (all.isEmpty()) { Ui.toast(this, "There are no other studies in the library."); return; }
        Ui.sheetList(this, "Compare with", labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { load(active, all.get(w)); }
        });
    }

    void seriesOptions(final Library.Series se) {
        Ui.sheetList(this, se.label(), new String[]{"Show in selected viewport", "MPR (3 planes)", "3D VRT (Beta)", "DICOM tags", "Export anonymized series (ZIP)"}, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                if (w == 0) load(active, se);
                else if (w == 1) mpr(se);
                else if (w == 2) vrt(se);
                else if (w == 3) { Library.ImageInfo i = se.first(); if (i != null) openTags(i.file); }
                else anon(se);
            }
        });
    }

    void spineMenu() {
        final Library.Series se = activeSeries();
        if (se == null) return;
        final Spine.Result r = Spine.cached(se.uid);
        if (r == null) { labelSpine(se); return; }
        String[] items = {spineShown ? "Hide labels" : "Show labels", "Move every label up one level", "Move every label down one level", "How the numbering was made", "Label again"};
        Ui.sheetList(this, "Spine and rib labels (Beta)", items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                if (w == 0) spineShown = !spineShown;
                else if (w == 1) Spine.shift(r, 1);
                else if (w == 2) Spine.shift(r, -1);
                else if (w == 3) { new AlertDialog.Builder(ViewerActivity.this).setTitle("Spine and rib labels (Beta)").setMessage(spineAbout(r)).setPositiveButton("OK", null).show(); return; }
                else { labelSpine(se); return; }
                refreshSpine();
            }
        });
    }

    static String spineAbout(Spine.Result r) {
        return r.anchor + (r.note.isEmpty() ? "" : "\n\n" + r.note) + "\n\n" + r.levels.size() + " vertebrae and " + r.ribs.size() + " ribs found. "
                + "These labels are assistive and not validated: count the vertebrae yourself before reporting a level. Unusual anatomy (cervical or lumbar ribs, 11 or 13 pairs of ribs, a lumbarised or sacralised segment) shifts the count; move the labels up or down to correct it.";
    }

    void labelSpine(final Library.Series se) {
        final Ui.Busy pd = new Ui.Busy(this);
        pd.setMessage("Labelling the spine…");
        pd.setCancelable(false);
        pd.show();
        new Thread() {
            public void run() {
                Spine.Result r = null;
                String err = null;
                try {
                    r = Spine.run(se, new Spine.Progress() {
                        public void update(final String m, final int pct) { h.post(new Runnable() { public void run() { pd.setMessage(m + "… " + pct + "%"); } }); }
                    });
                } catch (OutOfMemoryError oom) { err = "Not enough memory on this phone for this series."; }
                catch (Exception e) { err = e.getMessage(); }
                final Spine.Result fr = r;
                final String fe = err;
                h.post(new Runnable() {
                    public void run() {
                        pd.dismiss();
                        if (fe != null) { Ui.toast(ViewerActivity.this, fe); return; }
                        spineShown = true;
                        refreshSpine();
                        Ui.toast(ViewerActivity.this, "Labelled " + fr.levels.size() + " vertebrae and " + fr.ribs.size() + " ribs (Beta, check them). " + fr.anchor);
                    }
                });
            }
        }.start();
    }

    void refreshSpine() {
        for (DicomView d : views) {
            if (d == null) continue;
            Library.Series se = seriesOf(d);
            d.spine = spineShown && se != null ? Spine.cached(se.uid) : null;
            d.invalidate();
        }
    }

    /** Manual calibration: a selected length line over something of known size sets the pixel size for the series. */
    void calibrate() {
        final DicomView v = views[active];
        final Library.Series se = activeSeries();
        final Ann a = v.selected;
        if (se == null || a == null || a.type != DicomView.T_LENGTH || !a.done) {
            new AlertDialog.Builder(this).setTitle("Calibrate").setMessage("Draw a length line over something of known size (a ruler on the film, a catheter, a calibration ball), select it, then choose Calibrate again."
                    + (Library.manualCalibration(se == null ? "" : se.uid) > 0 ? "\n\nThis series already has your calibration." : ""))
                    .setPositiveButton("OK", null)
                    .setNeutralButton(se != null && Library.manualCalibration(se.uid) > 0 ? "Remove calibration" : null, new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { Library.setManualCalibration(se.uid, 0); reloadAll(); Ui.toast(ViewerActivity.this, "Calibration removed."); }
                    }).show();
            return;
        }
        final EditText f = Ui.field(this, "Length in mm");
        f.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        new AlertDialog.Builder(this).setTitle("Real length of this line").setMessage("Every image in this series is then measured with this pixel size.").setView(f)
                .setPositiveButton("Calibrate", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        double mm;
                        try { mm = Double.parseDouble(f.getText().toString().trim().replace(',', '.')); } catch (Exception e) { Ui.toast(ViewerActivity.this, "Enter a number of millimetres."); return; }
                        double c = Measure.calibrationFor(a, mm, v.img);
                        if (c <= 0) { Ui.toast(ViewerActivity.this, "The line is too short to calibrate with."); return; }
                        Library.setManualCalibration(se.uid, c);
                        reloadAll();
                        Ui.toast(ViewerActivity.this, String.format(Locale.ROOT, "Calibrated: %.4f mm per pixel for this series.", c));
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    void reloadAll() {
        for (int k = 0; k < views.length; k++) {
            DicomView d = views[k];
            if (d == null || d.prov == null) continue;
            Library.Series se = seriesOf(d);
            if (se == null) continue;
            int idx = d.index;
            // a reformatted plane stays the plane it was; its size comes from the scan's positions, not the calibration
            if (d.prov instanceof PlaneProvider) d.refresh();
            else { load(k, se); d.setIndex(idx); }
        }
    }

    /** How many choices the image's file offers beyond its default window: further windows and VOI LUTs (curves). */
    static int fileVoiCount(RawImage im) {
        if (im == null || im.rgb) return 0;
        return (im.wcs != null ? Math.max(0, im.wcs.length - 1) : 0) + (im.voiLuts != null ? im.voiLuts.length : 0);
    }

    /** The windows and VOI LUTs (contrast curves) stored in the active image's file. */
    void fileVoi() {
        final DicomView v = views[active];
        final RawImage im = v.img;
        if (fileVoiCount(im) == 0) return;
        final int nw = im.wcs != null ? im.wcs.length : 0, nl = im.voiLuts != null ? im.voiLuts.length : 0;
        String[] names = new String[nw + nl];
        for (int k = 0; k < nw; k++) names[k] = im.windowName(k) + "   W " + Windows.fmt(im.wws[k]) + " / L " + Windows.fmt(im.wcs[k]);
        for (int k = 0; k < nl; k++) names[nw + k] = im.voiLutName(k) + "   (curve)" + (v.voiLut == k ? "  ✓" : "");
        Ui.sheetList(this, "From the file", names, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                if (w < nw) { v.setWindow(im.wcs[w], im.wws[w]); markWl(v); }
                else v.useVoiLut(w - nw);
                buildPresetRow();
            }
        });
    }

    void presets() {
        final Library.Series se = activeSeries();
        final String mod = se == null ? "" : se.modality;
        final List<Windows.Preset> mine = Windows.custom(Platform.get().prefs("insula"), mod);
        final List<String> names = new ArrayList<>();
        names.add("Default (from the file)");
        names.add("Full range");
        for (Windows.Preset p : mine) names.add("★ " + p.label());
        for (Windows.Preset p : Windows.ALL) names.add(p.label());
        names.add("+ Save the current window as a preset");
        if (!mine.isEmpty()) names.add("Delete one of your presets…");
        Ui.sheetList(this, "Window presets", names.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                final DicomView v = views[active];
                int base = 2 + mine.size() + Windows.ALL.length;
                if (w == 0) v.defaultWindow();
                else if (w == 1) v.autoWindow();
                else if (w < 2 + mine.size()) { Windows.Preset p = mine.get(w - 2); v.setWindow(p.level, p.width); }
                else if (w < base) { Windows.Preset p = Windows.ALL[w - 2 - mine.size()]; v.setWindow(p.level, p.width); }
                else if (w == base) {
                    final EditText f = Ui.field(ViewerActivity.this, "Name, for example Liver lesion");
                    new AlertDialog.Builder(ViewerActivity.this).setTitle("Save W " + Windows.fmt(Math.round(v.ww)) + " / L " + Windows.fmt(Math.round(v.wc))).setView(f)
                            .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface d2, int w2) {
                                    String n = f.getText().toString().trim();
                                    if (n.isEmpty()) return;
                                    Windows.saveCustom(Platform.get().prefs("insula"), n, Math.round(v.wc), Math.round(v.ww), mod);
                                    Ui.toast(ViewerActivity.this, "Saved \u201c" + n + "\u201d for " + mod + " images.");
                                }
                            }).setNegativeButton("Cancel", null).show();
                    return;
                } else {
                    String[] mn = new String[mine.size()];
                    for (int k = 0; k < mn.length; k++) mn[k] = mine.get(k).label();
                    new AlertDialog.Builder(ViewerActivity.this).setTitle("Delete which preset?").setItems(mn, new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d2, int k) { Windows.deleteCustom(Platform.get().prefs("insula"), mine.get(k)); Ui.toast(ViewerActivity.this, "Deleted."); }
                    }).show();
                    return;
                }
                markWl(v);
                updateQuick();
            }
        });
    }

    void shareMenu() {
        Ui.choices(this, "Share", null,
                new String[]{"share", "download", "download", "report", "file"},
                new String[]{"Share image", "Save image as PNG", "Save image as JPEG", "Key images as PDF", "Anonymized series (ZIP)"},
                new Ui.OnChoice() {
                    public void choose(int i) {
                        if (i == 0) shareImage();
                        else if (i == 1) saveImage(false);
                        else if (i == 2) saveImage(true);
                        else if (i == 3) exportPdf();
                        else anon(activeSeries());
                    }
                }).show();
    }

    boolean noPhi() { return teacher || Ui.prefs(this).getBoolean("hidephi", false); }
    String stamp() { return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()); }

    void saveImage(boolean jpeg) {
        if (views[active].img == null) { Ui.toast(this, "No image to save."); return; }
        Bitmap b = views[active].snapshot(noPhi());
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(jpeg ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, 95, bo);
        saveAs("insula_" + stamp() + (jpeg ? ".jpg" : ".png"), jpeg ? "image/jpeg" : "image/png", bo.toByteArray(), null);
    }

    void shareImage() {
        if (views[active].img == null) { Ui.toast(this, "No image to share."); return; }
        try {
            File f = new File(Library.exportDir, "insula_" + stamp() + ".png");
            FileOutputStream fo = new FileOutputStream(f);
            views[active].snapshot(noPhi()).compress(Bitmap.CompressFormat.PNG, 95, fo);
            fo.close();
            Store.log(this, "share", "Image shared", views[active].prov.seriesName() + ", image " + (views[active].index + 1), true);
            share(f, "image/png");
        } catch (Exception e) { Ui.toast(this, "Could not share: " + e.getMessage()); }
    }

    /**
     * Key images as a PDF. Each image is decoded on a background thread first, then drawn onto its page on the UI
     * thread one page at a time, and the file is written in the background, so 30 compressed images don't freeze the
     * screen (or trip Android's "not responding" dialog).
     */
    void exportPdf() {
        final DicomView v = views[active];
        if (v.prov == null) return;
        final List<Integer> idx = new ArrayList<>(v.prov.keyImages());
        Collections.sort(idx);
        if (idx.isEmpty()) { idx.add(v.index); Ui.toast(this, "No key images marked, so the current image is exported. Mark key images with the pencil tools."); }
        final int keep = v.index;
        final PdfDocument doc = new PdfDocument();
        final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(10);
        final Library.Series se = activeSeries();
        final SliceProvider prov = v.prov;
        final boolean hide = noPhi();
        final Ui.Busy pd = new Ui.Busy(this);
        pd.setMessage("Making the PDF…");
        pd.setCancelable(false);
        pd.show();
        new Thread() {
            public void run() {
                String err = null;
                File f = null;
                try {
                    for (int k = 0; k < idx.size(); k++) {
                        final int i = idx.get(k), page = k + 1;
                        try { prov.image(i); } catch (Throwable ignored) { }   // decoded here, so the UI step finds it ready
                        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                        final Throwable[] fail = new Throwable[1];
                        runOnUiThread(new Runnable() {
                            public void run() {
                                try {
                                    if (isDestroyed() || v.prov != prov) throw new Exception("the viewer changed");
                                    pd.setMessage("Making the PDF… page " + page + " of " + idx.size());
                                    v.setIndexNow(i);
                                    Bitmap b = v.snapshot(hide);
                                    PdfDocument.Page pg = doc.startPage(new PdfDocument.PageInfo.Builder(595, 842, page).create());
                                    Canvas c = pg.getCanvas();
                                    float y = 40;
                                    if (se != null) {
                                        if (!hide) { c.drawText(se.study.patientName + "   " + se.study.patientId + "   " + se.study.ageSex(), 36, y, tp); y += 14; }
                                        c.drawText(Library.fmtDateLong(se.study.date) + "   " + se.study.desc, 36, y, tp); y += 14;
                                        c.drawText(se.modality + "   " + se.label() + "   Image " + (i + 1) + " of " + v.count(), 36, y, tp); y += 14;
                                    }
                                    float maxW = 523, maxH = 842 - y - 50;
                                    float sc = Math.min(maxW / b.getWidth(), maxH / b.getHeight());
                                    int w = (int) (b.getWidth() * sc), hh = (int) (b.getHeight() * sc);
                                    c.drawBitmap(b, null, new Rect(36, (int) y + 8, 36 + w, (int) y + 8 + hh), new Paint(Paint.FILTER_BITMAP_FLAG));
                                    c.drawText("Insula DICOM Viewer — not for primary diagnosis", 36, 820, tp);
                                    doc.finishPage(pg);
                                    b.recycle();
                                } catch (Throwable t) { fail[0] = t; }
                                done.countDown();
                            }
                        });
                        done.await();
                        if (fail[0] != null) throw fail[0];
                    }
                    f = new File(Library.exportDir, "insula_key_images_" + stamp() + ".pdf");
                    FileOutputStream fo = new FileOutputStream(f);
                    try { doc.writeTo(fo); } finally { fo.close(); }
                } catch (Throwable t) {
                    err = t instanceof OutOfMemoryError ? "not enough memory" : t.getMessage();
                    if (f != null) Library.deleteTree(f);
                    f = null;
                } finally { doc.close(); }
                final String fe = err;
                final File ff = f;
                runOnUiThread(new Runnable() {
                    public void run() {
                        Ui.close(pd);
                        if (isDestroyed()) { if (ff != null) Library.deleteTree(ff); return; }
                        if (v.prov == prov) v.setIndexNow(keep);
                        if (fe != null || ff == null) { Ui.toast(ViewerActivity.this, "PDF export failed: " + fe); return; }
                        Store.log(ViewerActivity.this, "share", "Key images PDF", idx.size() + " page" + (idx.size() == 1 ? "" : "s"), true);
                        saveOrShare(ff.getName(), "application/pdf", ff);
                    }
                });
            }
        }.start();
    }

    void tags() {
        SliceProvider p = views[active].prov;
        Library.SliceRef r = p == null ? null : p.ref(views[active].index);
        if (r != null) openTags(r.info.file);
    }

    void openTags(File f) {
        Intent i = new Intent(this, TagActivity.class);
        i.putExtra("path", f.getAbsolutePath());
        startActivity(i);
    }

    void vrt(Library.Series se) {
        if (se == null) return;
        if (se.slices().size() < 10) { Ui.toast(this, "3D needs a stack of at least 10 slices. Choose a series with more images."); return; }
        startActivity(new Intent(this, VrtActivity.class).putExtra(VrtActivity.EXTRA_SERIES, se.uid));
    }

    // ---------------- time–intensity curve ----------------
    void ticCurve() {
        final DicomView v = views[active];
        Ann roi = Tic.isRegion(v.selected) ? v.selected : null;
        if (roi == null) for (Ann a : v.annotations()) if (Tic.isRegion(a)) roi = a;
        if (v.prov == null || roi == null) { Ui.toast(this, "Draw an ellipse, circle, rectangle, or freehand region (Measure › ROI) on a run of frames first."); return; }
        final Ann fr = roi;
        final SliceProvider p = v.prov;
        final int cur = v.index;
        final Ui.Busy b = new Ui.Busy(this);
        b.setMessage("Measuring every frame…");
        b.setCancelable(false);
        b.show();
        new Thread() {
            public void run() {
                Tic.Curve c = null;
                String err = null;
                try {
                    c = Tic.compute(p, cur, fr, new Tic.Progress() {
                        public void update(final int d, final int t) { if (d % 5 == 0 || d == t) h.post(new Runnable() { public void run() { b.setMessage("Measuring frame " + d + " of " + t + " " + (d * 100 / Math.max(1, t)) + "%"); } }); }
                    });
                } catch (Exception e) { err = e.getMessage(); }
                final Tic.Curve fc = c;
                final String fe = err;
                h.post(new Runnable() {
                    public void run() {
                        try { b.dismiss(); } catch (Exception ignored) { }
                        if (fe != null) { Ui.toast(ViewerActivity.this, fe); return; }
                        showTic(fc, p.seriesName());
                    }
                });
            }
        }.start();
    }

    /** Fusion: a PET, SPECT, or other series of the study in colour over the active viewport. */
    void fusionMenu() {
        final DicomView v = views[active];
        final List<Library.Series> cands = study == null ? new ArrayList<Library.Series>() : Fusion.candidates(study, seriesOf(v));
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        for (final Library.Series c : cands) {
            labels.add(c.modality + " · " + (c.desc.isEmpty() ? "Series " + c.number : c.desc) + " (" + c.slices().size() + ")");
            acts.add(new Runnable() { public void run() {
                try { v.fusion = new Fusion(new SliceProvider.SeriesProvider(c)); v.render(); v.invalidate(); Ui.toast(ViewerActivity.this, "Fused " + c.modality + " " + v.fusion.windowLabel() + ". More › Fusion again for opacity, colours, and window."); }
                catch (Exception e) { Ui.toast(ViewerActivity.this, e.getMessage()); }
            } });
        }
        if (v.fusion != null) {
            final Fusion f = v.fusion;
            labels.add("Opacity: " + Math.round(f.opacity * 100) + "% (tap to change)");
            acts.add(new Runnable() { public void run() { f.opacity = f.opacity >= 0.85 ? 0.3 : f.opacity + 0.15; v.render(); v.invalidate(); } });
            labels.add("Colours: " + Fusion.LUTS[f.lut] + " (tap to change)");
            acts.add(new Runnable() { public void run() { f.lut = (f.lut + 1) % Fusion.LUTS.length; v.render(); v.invalidate(); } });
            if (f.suv > 0) for (final double[] w : new double[][]{{0, 3}, {0, 5}, {0, 8}, {0, 12}}) {
                labels.add(String.format(Locale.ROOT, "Window SUV %.0f–%.0f", w[0], w[1]));
                acts.add(new Runnable() { public void run() { f.setWindow(w[0], w[1]); v.render(); v.invalidate(); } });
            }
            labels.add("Stop fusion");
            acts.add(new Runnable() { public void run() { v.fusion = null; v.render(); v.invalidate(); } });
        }
        if (labels.isEmpty()) { Ui.toast(this, "No PET, SPECT, or other series in this study shares this series' frame of reference, so none can be fused."); return; }
        Ui.sheetList(this, v.fusion == null ? "Fuse with" : "Fusion: " + v.fusion.name, labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { acts.get(w).run(); }
        });
    }

    void filterMenu() {
        final DicomView v = views[active];
        String[] labels = new String[Filters.NAMES.length];
        for (int i = 0; i < labels.length; i++) labels[i] = (v.filter == i ? "✓ " : "") + Filters.NAMES[i];
        Ui.sheetList(this, "Display filter", labels, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                v.setFilter(w);
                if (w > 0) Ui.toast(ViewerActivity.this, Filters.NAMES[w] + ": display only; measurements use the original pixels.");
            }
        });
    }

    void showTic(final Tic.Curve c, String name) {
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), 0);
        TextView sum = Ui.text(this, c.summary(), 13, Ui.SUB);
        box.addView(sum);
        View chart = new View(this) {
            final android.graphics.Paint lp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG), tp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas g) {
                float d = getResources().getDisplayMetrics().density;
                int w = getWidth(), hh = getHeight();
                float l = 46 * d, r = 8 * d, t = 8 * d, bt = 28 * d;
                double t0 = c.t[0], t1 = c.t[c.t.length - 1], v0 = Double.MAX_VALUE, v1 = -Double.MAX_VALUE;
                for (double v : c.v) if (!Double.isNaN(v)) { v0 = Math.min(v0, v); v1 = Math.max(v1, v); }
                if (v1 - v0 < 1e-9) { v0 -= 1; v1 += 1; }
                double pad = (v1 - v0) * 0.08; v0 -= pad; v1 += pad;
                if (t1 - t0 < 1e-9) t1 = t0 + 1;
                tp.setTextSize(10.5f * d); tp.setColor(Ui.SUB);
                lp.setStrokeWidth(Math.max(1, d / 2)); lp.setColor(0x22FFFFFF);
                for (int k = 0; k <= 4; k++) {
                    double v = v0 + (v1 - v0) * k / 4;
                    float y = (float) (hh - bt - (hh - t - bt) * k / 4.0);
                    g.drawLine(l, y, w - r, y, lp);
                    String s = String.valueOf(Math.round(v));
                    tp.setTextAlign(android.graphics.Paint.Align.RIGHT);
                    g.drawText(s, l - 6 * d, y + 4 * d, tp);
                }
                tp.setTextAlign(android.graphics.Paint.Align.CENTER);
                for (int k = 0; k <= 4; k++) {
                    double tt = t0 + (t1 - t0) * k / 4;
                    g.drawText(Measure.fmtVal(Math.round(tt * 10) / 10.0), l + (w - l - r) * k / 4f, hh - bt + 14 * d, tp);
                }
                g.drawText(c.timeLabel + (c.valueUnit.isEmpty() ? "" : "   ·   mean " + c.valueUnit), w / 2f, hh - 2 * d, tp);
                android.graphics.Path path = new android.graphics.Path();
                boolean st = false;
                for (int k = 0; k < c.t.length; k++) {
                    if (Double.isNaN(c.v[k])) continue;
                    float x = (float) (l + (w - l - r) * (c.t[k] - t0) / (t1 - t0)), y = (float) (hh - bt - (hh - t - bt) * (c.v[k] - v0) / (v1 - v0));
                    if (!st) { path.moveTo(x, y); st = true; } else path.lineTo(x, y);
                }
                lp.setColor(Ui.ACCENT); lp.setStrokeWidth(2 * d); lp.setStyle(android.graphics.Paint.Style.STROKE);
                g.drawPath(path, lp);
                lp.setStyle(android.graphics.Paint.Style.FILL);
            }
        };
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 220));
        cl.topMargin = Ui.dp(this, 10);
        box.addView(chart, cl);
        new AlertDialog.Builder(this).setTitle("Time–intensity curve · " + name).setView(box)
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy values", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Time–intensity curve", c.csv()));
                        Ui.toast(ViewerActivity.this, "Copied as comma-separated values.");
                    }
                }).show();
    }

    // ---------------- MPR in the viewer ----------------
    Volume mprVol;
    Library.Series mprVolSeries;

    static boolean reformattable(Library.Series se) { return Volume.reformattable(se); }

    void setChips(DicomView v, Library.Series se, int plane) {
        v.planeChips = reformattable(se) && Ui.prefs(this).getBoolean("plane_chips", true);
        v.planeAcquired = se == null ? -1 : PlaneProvider.acquired(se);
        v.planeNow = plane >= 0 ? plane : v.planeAcquired;
    }

    interface VolReady { void ready(Volume v); }

    /** Builds (or reuses) the volume of a series in the background, then runs then on the UI thread. */
    void withVolume(final Library.Series se, final VolReady then) {
        if (mprVol != null && mprVolSeries == se) { then.ready(mprVol); return; }
        final Ui.Busy b = new Ui.Busy(this);
        b.setMessage("Preparing MPR…");
        b.setCancelable(false);
        b.show();
        new Thread() {
            public void run() {
                Volume v = null;
                String err = null;
                try {
                    mprVol = null; mprVolSeries = null;
                    v = Volume.shared(se, new Library.Progress() {
                        public void update(final int done, final int total, String msg) {
                            h.post(new Runnable() { public void run() { b.setMessage("Preparing MPR: reading " + done + " of " + total + "  " + (done * 100 / Math.max(1, total)) + "%"); } });
                        }
                    });
                } catch (OutOfMemoryError e) { Library.clearCache(); err = "Not enough memory for MPR of this series on this phone."; }
                catch (Exception e) { err = Ui.friendly(e); }
                final Volume fv = v;
                final String fe = err;
                h.post(new Runnable() {
                    public void run() {
                        try { b.dismiss(); } catch (Exception ignored) { }
                        if (fe != null || fv == null) { Ui.toast(ViewerActivity.this, fe == null ? "This series can't be reformatted." : fe); return; }
                        mprVol = fv; mprVolSeries = se;
                        if (fv.downsample > 1) Ui.toast(ViewerActivity.this, "Large series: MPR at 1/" + fv.downsample + " in-plane resolution to fit in memory.");
                        if (fv.spacingNote != null) Ui.toast(ViewerActivity.this, fv.spacingNote + (fv.bigGap ? " Where slices are missing the picture is filled in from their neighbours: don't measure there." : ""));
                        then.ready(fv);
                    }
                });
            }
        }.start();
    }

    /** Shows a series in viewport k in a plane: the original stack, or a reformat centred on the patient point at. */
    void showPlane(final int k, final Library.Series se, final int plane, final double[] at) {
        if (se == null) return;
        if (plane == PlaneProvider.acquired(se)) {
            load(k, se);
            if (at != null) views[k].setIndex(nearestSlice(se, at));
            return;
        }
        withVolume(se, new VolReady() {
            public void ready(Volume vol) {
                PlaneProvider pp = new PlaneProvider(se, vol, plane);
                DicomView v = views[k];
                v.setProvider(pp, at != null ? pp.indexFor(at) : pp.count() / 2);
                v.setTool(tool);
                v.showAnnotations = showAnn; v.showMeasures = showMeas; v.triMark = null;
                v.spine = spineShown ? Spine.cached(se.uid) : null;
                setChips(v, se, plane);
                updateHeaders();
                updateRefs();
                if (k == active) updateQuick();
            }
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

    double[] centreOf(DicomView v) {
        if (v.prov == null || v.img == null) return null;
        double[] pos = v.prov.position(v.index), o = v.prov.orientation(v.index);
        if (pos == null || o == null) return null;
        double cx = v.img.w / 2.0 * v.img.colSp, cy = v.img.h / 2.0 * v.img.rowSp;
        return new double[]{pos[0] + o[0] * cx + o[3] * cy, pos[1] + o[1] * cx + o[4] * cy, pos[2] + o[2] * cx + o[5] * cy};
    }

    void planeChip(DicomView v, int plane) {
        int k = java.util.Arrays.asList(views).indexOf(v);
        Library.Series se = seriesOf(v);
        if (k < 0 || se == null || plane == v.planeNow) return;
        setActive(k);
        showPlane(k, se, plane, centreOf(v));
    }

    /**
     * MPR in the viewer. mode 0: the original beside its other two planes; 1: the original and one plane (pick);
     * 2: the two other planes only; 3: the active viewport switches to one plane (pick). Stacked on a phone held
     * upright, side by side when it's turned.
     */
    void mprInViewer(final int mode, final int pick) {
        final Library.Series se = activeSeries();
        if (!reformattable(se)) { Ui.toast(this, "MPR needs a CT, MR, or nuclear medicine stack of at least 20 slices."); return; }
        final int acq = PlaneProvider.acquired(se);
        final int[] others = new int[2];
        for (int p = 0, j = 0; p < 3; p++) if (p != acq) others[j++] = p;
        final double[] at = centreOf(views[active]);
        withVolume(se, new VolReady() {
            public void ready(Volume vol) {
                if (mode == 3) { showPlane(active, se, pick, at); return; }
                boolean wide = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
                int n = mode == 0 ? 3 : 2;
                for (int k = 0; k < n; k++) views[k].setProvider(null, 0);
                applyLayout(n == 3 ? (wide ? 4 : 3) : (wide ? 2 : 1));
                if (mode == 0) { showPlane(0, se, acq, at); showPlane(1, se, others[0], at); showPlane(2, se, others[1], at); }
                else if (mode == 1) { showPlane(0, se, acq, at); showPlane(1, se, pick, at); }
                else { showPlane(0, se, others[0], at); showPlane(1, se, others[1], at); }
                setActive(0);
                if (Ui.prefs(ViewerActivity.this).getBoolean("mpr_tip", true)) {
                    Ui.prefs(ViewerActivity.this).edit().putBoolean("mpr_tip", false).apply();
                    Ui.toast(ViewerActivity.this, "MPR: the A, C, S buttons on each image switch its plane. Tri links the planes. Advanced MPR has oblique planes, slabs, and curved MPR.");
                }
            }
        });
    }

    /** The MPR arrow: how many planes, which ones, the plane buttons, and Advanced MPR. */
    void mprMenu() {
        final Library.Series se = activeSeries();
        if (!reformattable(se)) { Ui.toast(this, "MPR needs a CT, MR, or nuclear medicine stack of at least 20 slices."); return; }
        final int acq = PlaneProvider.acquired(se);
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        labels.add("Original + the other 2 planes (3 views)"); acts.add(new Runnable() { public void run() { mprInViewer(0, -1); } });
        for (int p = 0; p < 3; p++) {
            if (p == acq) continue;
            final int fp = p;
            labels.add("Original + " + PlaneProvider.NAMES[p].toLowerCase(Locale.ROOT) + " (2 views)");
            acts.add(new Runnable() { public void run() { mprInViewer(1, fp); } });
        }
        labels.add("The other 2 planes only"); acts.add(new Runnable() { public void run() { mprInViewer(2, -1); } });
        for (int p = 0; p < 3; p++) {
            final int fp = p;
            labels.add("This image: " + PlaneProvider.NAMES[p] + (p == acq ? " (original)" : ""));
            acts.add(new Runnable() { public void run() { mprInViewer(3, fp); } });
        }
        final boolean chips = Ui.prefs(this).getBoolean("plane_chips", true);
        labels.add((chips ? "✓ " : "") + "Plane buttons (A, C, S) on images");
        acts.add(new Runnable() { public void run() {
            Ui.prefs(ViewerActivity.this).edit().putBoolean("plane_chips", !chips).apply();
            for (DicomView d : views) if (d != null) { Library.Series s2 = seriesOf(d); if (s2 != null) d.planeChips = !chips && reformattable(s2); d.invalidate(); }
        } });
        labels.add("Advanced MPR (oblique, slabs, curved)…"); acts.add(new Runnable() { public void run() { mpr(se); } });
        // Separators between the groups.
        int seps = 0;
        int ix = labels.indexOf("The other 2 planes only") + 1;
        labels.add(ix, "-"); acts.add(ix, null);
        ix = labels.indexOf(labels.get(labels.size() - 2));
        labels.add(ix, "-"); acts.add(ix, null);
        upMenu(quickItems.get("mprarrow"), "MPR", labels, acts);
    }

    void mpr(Library.Series se) {
        if (se == null) return;
        Intent i = new Intent(this, MprActivity.class);
        i.putExtra("series", se.uid);
        startActivity(i);
    }

    void anon(final Library.Series se) {
        if (se == null) return;
        new AlertDialog.Builder(this).setTitle("Export anonymized series")
                .setMessage(Notices.ANONYMIZE.brief)
                .setPositiveButton("Export", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        MainActivity.burnedInCheck(ViewerActivity.this, se.images, new MainActivity.Picked() {
                            public void picked(final List<Library.ImageInfo> l) { askZipPassword(new OnPassword() { public void password(char[] pw) { runAnon(se, l, pw); } }); }
                        });
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    void runAnon(final Library.Series se, final List<Library.ImageInfo> imgs, final char[] pw) {
                        pd = new Ui.Busy(ViewerActivity.this);
                        pd.setMessage("Anonymizing…");
                        pd.setCancelable(false);
                        pd.show();
                        new Thread() {
                            public void run() {
                                final File out = new File(Library.exportDir, "anonymized_" + stamp() + ".zip");
                                final boolean[] warn = {false};
                                int n = 0;
                                try { n = Anonymizer.writeZip(MainActivity.fileList(imgs), out, warn, null, pw.length > 0 ? pw : null); } catch (Exception ignored) { }
                                final int fn = n;
                                Store.log(ViewerActivity.this, "share", "Anonymized series", fn > 0 ? se.label() + ", " + fn + " images" : "Failed", fn > 0);
                                h.post(new Runnable() {
                                    public void run() {
                                        if (pd != null) pd.dismiss();
                                        if (fn == 0) { Ui.toast(ViewerActivity.this, "Export failed."); return; }
                                        if (fn < imgs.size()) Ui.toast(ViewerActivity.this, (imgs.size() - fn) + " of " + imgs.size() + " files couldn't be read, so they are not in the ZIP.");
                                        if (warn[0]) Ui.notice(ViewerActivity.this, Notices.BURNED_IN, null, null);
                                        saveOrShare(out.getName(), "application/zip", out);
                                    }
                                });
                            }
                        }.start();
    }

    void guide() {
        new AlertDialog.Builder(this).setTitle("Gestures")
                .setMessage("Pinch: zoom\nTwo fingers: pan\nDouble tap: fit to screen\n\n"
                        + "One finger follows the tool chosen in the menu:\n"
                        + "Scroll: swipe up or down through images\n"
                        + "Brightness: swipe left/right for contrast (width), up/down for brightness (level)\n"
                        + "Measure: tap the pencil on a viewport, pick a tool, then drag on the image\n\n"
                        + "Tap the series name at the top of a viewport to change series. Tap a thumbnail to show that series in the selected viewport. Long-press a thumbnail for more options.")
                .setPositiveButton("Close", null).show();
    }
}
