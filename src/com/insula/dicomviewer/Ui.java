/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.widget.PopupWindow;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

final class Ui {
    // Neutral dark chrome with a single clinical blue, so images stay the brightest thing on screen.
    static final int CANVAS = 0xFF000000, BG = 0xFF19191A, BAR = 0xFF28282A, CARD = 0xFF303033, LINE = 0xFF444448,
            CHROME = BAR, PANEL = BG, BTN = 0xFF3A3A3E, BTN_ON = 0xFF1976D2, ACCENT = 0xFF2196F3, BLUE = 0xFF1976D2,
            VALUE = 0xFF42A5F5, TEXT = 0xFFF1F1F2, SUB = 0xFFB4B4B8, WARN = 0xFFFFC266;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("insula", Context.MODE_PRIVATE); }

    /** Closes a progress dialog without crashing when its screen has already gone (a minimised transfer). */
    static void close(android.app.Dialog d) {
        if (d == null) return;
        try { if (d.isShowing()) d.dismiss(); } catch (Exception ignored) { }
    }

    /** Screenshot and recents blocking: on unless turned off, because screens show patient names. */
    static boolean secure(Context c) { return prefs(c).getBoolean("secure", true); }

    /** Applies screenshot blocking to a dialog window too (dialogs are separate windows and don't inherit it). */
    static void secure(android.app.Dialog d) {
        if (d != null && d.getWindow() != null && secure(d.getContext())) d.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    static RippleDrawable ripple(GradientDrawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null);
    }

    static Button btn(Context c, String t, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setTextSize(14);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        b.setStateListAnimator(null);
        setOn(b, false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        b.setLayoutParams(lp);
        return b;
    }

    static void setOn(Button b, boolean on) {
        b.setBackground(ripple(rounded(on ? BTN_ON : BTN, dp(b.getContext(), 18))));
    }

    /** Full-width blue pill, e.g. "Reset". */
    static Button pill(Context c, String t, String icon, View.OnClickListener l) {
        Button b = btn(c, t, l);
        b.setBackground(ripple(rounded(BLUE, dp(c, 28))));
        b.setTextSize(16);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setPadding(dp(c, 20), dp(c, 14), dp(c, 20), dp(c, 14));
        if (icon != null) {
            Icons d = new Icons(icon, TEXT);
            d.setBounds(0, 0, dp(c, 24), dp(c, 24));
            b.setCompoundDrawables(d, null, null, null);
            b.setCompoundDrawablePadding(dp(c, 12));
        }
        b.setGravity(Gravity.CENTER);
        return b;
    }

    static final java.util.Map<String, String> NAMES = new java.util.HashMap<>();
    static {
        String[] kv = {"back", "Back", "share", "Share or export", "report", "Study details", "menu", "Tools menu", "search", "Search", "close", "Close",
                "more", "More options", "settings", "Settings", "pencil", "Measure and annotate", "plus", "Import studies"};
        for (int i = 0; i < kv.length; i += 2) NAMES.put(kv[i], kv[i + 1]);
    }

    /** Long-pressing the view shows its name in a small bubble (and reads it to screen readers). */
    static void tooltip(View anchor, final String text) {
        if (text == null) return;
        anchor.setContentDescription(text);
        anchor.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { showTip(v, text); return true; } });
    }

    static void showTip(final View anchor, String text) {
        Context c = anchor.getContext();
        TextView t = text(c, text, 14, TEXT);
        t.setBackground(rounded(0xF2111113, dp(c, 6)));
        t.setPadding(dp(c, 12), dp(c, 7), dp(c, 12), dp(c, 7));
        t.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        final PopupWindow pw = new PopupWindow(t, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pw.setTouchable(false);
        pw.setElevation(dp(c, 8));
        int[] loc = new int[2];
        anchor.getLocationInWindow(loc);
        int sw = c.getResources().getDisplayMetrics().widthPixels;
        int x = Math.max(dp(c, 6), Math.min(sw - t.getMeasuredWidth() - dp(c, 6), loc[0] + anchor.getWidth() / 2 - t.getMeasuredWidth() / 2));
        int y = loc[1] - t.getMeasuredHeight() - dp(c, 8);
        if (y < dp(c, 30)) y = loc[1] + anchor.getHeight() + dp(c, 8);
        try { pw.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y); } catch (Exception e) { return; }
        anchor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        anchor.postDelayed(new Runnable() { public void run() { try { pw.dismiss(); } catch (Exception ignored) { } } }, 1800);
    }

    /** Round icon tool button; long-press shows its name. */
    /**
     * A sheet that rises from the bottom of the screen: rounded top corners, a grab handle, a title with a close
     * button, and content that scrolls when it's taller than the screen allows.
     */
    static android.app.Dialog sheet(Context c, String title, View content) {
        final android.app.Dialog d = new android.app.Dialog(c);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout root = col(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        float r = dp(c, 20);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        root.setBackground(bg);
        root.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 16));
        View handle = new View(c);
        handle.setBackground(rounded(0xFF5A5A60, dp(c, 3)));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(c, 40), dp(c, 4));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        hl.bottomMargin = dp(c, 6);
        root.addView(handle, hl);
        LinearLayout head = row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text(c, title, 19, TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView x = iconView(c, "close", 22, SUB);
        x.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        x.setBackground(ripple(rounded(0x00000000, dp(c, 20))));
        x.setContentDescription("Close");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { d.dismiss(); } });
        head.addView(x);
        root.addView(head);
        ScrollView sv = new ScrollView(c);
        sv.addView(content);
        root.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        d.setContentView(root);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setGravity(Gravity.BOTTOM);
            int sw = c.getResources().getDisplayMetrics().widthPixels;
            w.setLayout(Math.min(sw, dp(c, 560)), -2);
            w.getAttributes().windowAnimations = android.R.style.Animation_InputMethod;
        }
        return d;
    }

    // ---------------- grouped menus (the viewer's More panel) ----------------
    /**
     * A titled group of compact rows on a rounded card. Tapping the title folds the card away; the choice is kept
     * (pref "menu_open_<key>"), so the groups you don't use stay out of the way.
     */
    static LinearLayout menuGroup(final Context c, LinearLayout parent, String title, final String key, boolean defaultOpen) {
        final boolean open = prefs(c).getBoolean("menu_open_" + key, defaultOpen);
        LinearLayout head = row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(c, 4), dp(c, 14), dp(c, 2), dp(c, 6));
        TextView t = text(c, title.toUpperCase(java.util.Locale.ROOT), 12, SUB);
        t.setLetterSpacing(0.08f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        final ImageView chev = iconView(c, open ? "chevronu" : "chevron", 16, SUB);
        head.addView(chev);
        head.setBackground(ripple(rounded(0x00000000, dp(c, 8))));
        parent.addView(head);
        final LinearLayout card = col(c);
        card.setBackground(rounded(0xFF2A2A2E, dp(c, 14)));
        card.setPadding(dp(c, 12), dp(c, 2), dp(c, 8), dp(c, 2));
        card.setVisibility(open ? View.VISIBLE : View.GONE);
        parent.addView(card, new LinearLayout.LayoutParams(-1, -2));
        head.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean now = card.getVisibility() != View.VISIBLE;
                smoothNext((ViewGroup) card.getParent());
                card.setVisibility(now ? View.VISIBLE : View.GONE);
                chev.setImageDrawable(new Icons(now ? "chevronu" : "chevron", SUB));
                prefs(c).edit().putBoolean("menu_open_" + key, now).apply();
            }
        });
        return card;
    }

    static void menuSep(Context c, LinearLayout card) {
        if (card.getChildCount() == 0) return;
        View v = new View(c);
        v.setBackgroundColor(0xFF3A3A3F);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 1) / 2 + 1));
        lp.leftMargin = dp(c, 36);
        card.addView(v, lp);
    }

    /** A compact switch row inside a menu group. */
    static Switch menuSwitch(Context c, LinearLayout card, String icon, String label, boolean on, CompoundButton.OnCheckedChangeListener l) {
        menuSep(c, card);
        LinearLayout r = row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(c, 6), 0, dp(c, 6));
        r.addView(iconView(c, icon, 20, SUB));
        TextView t = text(c, label, 15, TEXT);
        t.setPadding(dp(c, 16), 0, dp(c, 8), 0);
        r.addView(t, wrapWeight(1));
        final Switch s = new Switch(c);
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{ACCENT, 0xFFEEEEEE}));
        s.setTrackTintList(new ColorStateList(st, new int[]{0xFF1E5A8C, 0xFF5A5A5E}));
        s.setChecked(on);
        s.setOnCheckedChangeListener(l);
        r.addView(s);
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { s.toggle(); } });
        card.addView(r);
        return s;
    }

    /** A compact action row inside a menu group, with an optional hint on the right. */
    static TextView menuAction(Context c, LinearLayout card, String icon, String label, String hint, View.OnClickListener l) {
        menuSep(c, card);
        LinearLayout r = row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(c, 13), dp(c, 4), dp(c, 13));
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, new ColorDrawable(0xFFFFFFFF)));
        r.addView(iconView(c, icon, 20, SUB));
        TextView t = text(c, label, 15, TEXT);
        t.setPadding(dp(c, 16), 0, dp(c, 8), 0);
        r.addView(t, wrapWeight(1));
        if (hint != null) r.addView(text(c, hint, 13, SUB));
        r.addView(iconView(c, "chevronr", 14, 0xFF6A6A70));
        r.setOnClickListener(l);
        card.addView(r);
        return t;
    }

    /** A grid of square shortcuts (icon above a short label), perRow to a row, all the same size. */
    static void menuGrid(Context c, LinearLayout parent, int perRow, String[][] items, View.OnClickListener[] ls) {
        LinearLayout r = null;
        for (int i = 0; i < items.length; i++) {
            if (i % perRow == 0) { r = row(c); parent.addView(r); }
            LinearLayout t = col(c);
            t.setGravity(Gravity.CENTER);
            t.setBackground(ripple(rounded(0xFF2A2A2E, dp(c, 14))));
            t.addView(iconView(c, items[i][0], 22, TEXT));
            TextView l = text(c, items[i][1], 12, SUB);
            l.setGravity(Gravity.CENTER);
            l.setMaxLines(2);
            l.setPadding(dp(c, 2), dp(c, 6), dp(c, 2), 0);
            t.addView(l, new LinearLayout.LayoutParams(-1, -2));
            t.setOnClickListener(ls[i]);
            tooltip(t, items[i][1]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(c, 76), 1);
            lp.setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
            r.addView(t, lp);
        }
        int rest = items.length % perRow;
        if (rest != 0) for (int k = rest; k < perRow; k++) r.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
    }

    /** A list of choices in a sheet from the bottom of the screen (instead of a centred dialog). */
    static android.app.Dialog sheetList(Context c, CharSequence title, CharSequence[] items, final android.content.DialogInterface.OnClickListener l) {
        LinearLayout box = col(c);
        final android.app.Dialog[] d = new android.app.Dialog[1];
        for (int i = 0; i < items.length; i++) {
            final int k = i;
            String label = items[i].toString();
            boolean checked = label.startsWith("✓ ");
            LinearLayout r = row(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(c, 6), dp(c, 13), dp(c, 6), dp(c, 13));
            r.setBackground(ripple(rounded(0x00000000, dp(c, 10))));
            TextView t = text(c, checked ? label.substring(2) : label, 15.5f, TEXT);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            if (checked) r.addView(iconView(c, "check", 18, ACCENT));
            r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { d[0].dismiss(); l.onClick(d[0], k); } });
            if (i > 0) { View sep = new View(c); sep.setBackgroundColor(0xFF34343A); box.addView(sep, new LinearLayout.LayoutParams(-1, 1)); }
            box.addView(r);
        }
        d[0] = sheet(c, title == null ? "" : title.toString(), box);
        d[0].show();
        return d[0];
    }

    /** A sub-heading inside a sheet or menu card, with an optional one-line explanation under it. */
    static void sheetSection(Context c, LinearLayout parent, String title, String sub) {
        TextView t = text(c, title.toUpperCase(java.util.Locale.ROOT), 12, SUB);
        t.setLetterSpacing(0.08f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(dp(c, 2), dp(c, 14), 0, sub == null ? dp(c, 8) : 0);
        parent.addView(t);
        if (sub != null) { TextView s2 = text(c, sub, 13, 0xFF8E8E93); s2.setPadding(dp(c, 2), dp(c, 2), 0, dp(c, 8)); parent.addView(s2); }
    }

    static final int TOOL_FILL = 0xFF2E2E32, TOOL_EDGE = 0xFF55555C;

    /** The outlined box of a bottom-bar tool (icon above label), the same on every screen; blue while on. */
    static android.graphics.drawable.Drawable toolBox(Context c, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(on ? BTN_ON : TOOL_FILL);
        g.setStroke(Math.max(1, dp(c, 1)), on ? BTN_ON : TOOL_EDGE);
        g.setCornerRadius(dp(c, 12));
        return ripple(g);
    }

    static ImageButton toolBtn(Context c, String icon, String label, View.OnClickListener l) {
        ImageButton b = new ImageButton(c);
        b.setImageDrawable(new Icons(icon, TEXT));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int p = dp(c, 11);
        b.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 46), dp(c, 46));
        lp.setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        b.setLayoutParams(lp);
        setToolOn(b, false);
        b.setOnClickListener(l);
        tooltip(b, label);
        return b;
    }

    static void setToolOn(View b, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(on ? BLUE : BTN);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), g, null));
    }

    static View vsep(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, dp(c, 1)), dp(c, 28));
        lp.setMargins(dp(c, 6), 0, dp(c, 6), 0);
        v.setLayoutParams(lp);
        return v;
    }

    /** Icon above a short label, for grids of actions in menus. */
    static LinearLayout tile(Context c, String icon, String label, View.OnClickListener l) {
        LinearLayout t = col(c);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(dp(c, 4), dp(c, 10), dp(c, 4), dp(c, 8));
        t.setBackground(ripple(rounded(BTN, dp(c, 10))));
        ImageView iv = iconView(c, icon, 26, TEXT);
        t.addView(iv);
        TextView tv = text(c, label, 12, SUB);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(0, dp(c, 5), 0, 0);
        t.addView(tv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 76), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        t.setLayoutParams(lp);
        t.setOnClickListener(l);
        tooltip(t, label);
        return t;
    }

    static ImageButton icon(Context c, String name, View.OnClickListener l) { return icon(c, name, NAMES.get(name), l); }

    static ImageButton icon(Context c, String name, String label, View.OnClickListener l) {
        ImageButton b = new ImageButton(c);
        tooltip(b, label);
        b.setImageDrawable(new Icons(name, TEXT));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, null));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int p = dp(c, 12);
        b.setPadding(p, p, p, p);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 50), dp(c, 50)));
        b.setOnClickListener(l);
        return b;
    }

    static ImageView iconView(Context c, String name, int sizeDp, int color) {
        ImageView v = new ImageView(c);
        v.setImageDrawable(new Icons(name, color));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    static LinearLayout topBar(Context c) {
        LinearLayout l = row(c);
        l.setBackgroundColor(BAR);
        l.setPadding(dp(c, 6), dp(c, 6), dp(c, 6), dp(c, 6));
        l.setMinimumHeight(dp(c, 62));
        return l;
    }

    static TextView text(Context c, String t, float sp, int color) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        return v;
    }

    static TextView title(Context c, String t) {
        TextView v = text(c, t, 19, TEXT);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    static TextView heading(Context c, String t) {
        TextView v = text(c, t, 17, TEXT);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setPadding(0, dp(c, 18), 0, dp(c, 10));
        return v;
    }

    /** Horizontal filler for rows. A bare View with WRAP_CONTENT would claim all the space it's offered. */
    static View spacer(Context c) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 0, 1));
        return v;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
        return v;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static HorizontalScrollView hscroll(Context c, View child) {
        HorizontalScrollView h = new HorizontalScrollView(c);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(child);
        return h;
    }

    static EditText field(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextColor(TEXT);
        e.setHintTextColor(SUB);
        e.setTextSize(16);
        return e;
    }

    static LinearLayout.LayoutParams weight(float w) { return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w); }
    static LinearLayout.LayoutParams wrapWeight(float w) { return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w); }
    static LinearLayout.LayoutParams vweight(float w) { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, w); }

    static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_LONG).show(); }

    /**
     * A short safety or privacy notice: one line, with Read more for the full text (without closing the notice).
     * yes == null: information only (OK).
     */
    static void notice(final Context c, final Notices.Notice n, String yes, final Runnable onYes) {
        AlertDialog.Builder b = new AlertDialog.Builder(c).setTitle(n.title).setMessage(n.brief).setNeutralButton("Read more", null);
        if (yes == null) b.setPositiveButton("OK", null);
        else b.setPositiveButton(yes, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { if (onYes != null) onYes.run(); } })
                .setNegativeButton("Cancel", null);
        final AlertDialog d = b.create();
        d.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface di) {
                d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() { public void onClick(View v) { fullNotice(c, n); } });
            }
        });
        d.show();
    }

    /** The full text of a notice. */
    static void fullNotice(Context c, Notices.Notice n) {
        new AlertDialog.Builder(c).setTitle(n.title).setMessage(n.full).setPositiveButton("Close", null).show();
    }

    /** Icon + label + switch, as in a settings list. */
    static Switch switchRow(Context c, LinearLayout parent, String icon, String label, boolean on, CompoundButton.OnCheckedChangeListener l) {
        LinearLayout r = row(c);
        r.setPadding(dp(c, 4), dp(c, 12), 0, dp(c, 12));
        r.addView(iconView(c, icon, 26, TEXT));
        TextView t = text(c, label, 17, TEXT);
        t.setPadding(dp(c, 18), 0, 0, 0);
        r.addView(t, wrapWeight(1));
        Switch s = new Switch(c);
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{ACCENT, 0xFFEEEEEE}));
        s.setTrackTintList(new ColorStateList(st, new int[]{0xFF1E5A8C, 0xFF5A5A5E}));
        s.setChecked(on);
        s.setOnCheckedChangeListener(l);
        r.addView(s);
        parent.addView(r);
        parent.addView(divider(c));
        return s;
    }

    /** Icon + label row that acts like a button. Returns the label so callers can update it. */
    static TextView actionRow(Context c, LinearLayout parent, String icon, String label, View.OnClickListener l) {
        LinearLayout r = row(c);
        r.setPadding(dp(c, 4), dp(c, 14), 0, dp(c, 14));
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, new ColorDrawable(0xFFFFFFFF)));
        r.addView(iconView(c, icon, 26, TEXT));
        TextView t = text(c, label, 17, TEXT);
        t.setPadding(dp(c, 18), 0, 0, 0);
        r.addView(t, wrapWeight(1));
        r.setOnClickListener(l);
        parent.addView(r);
        parent.addView(divider(c));
        return t;
    }

    /** Row of equal icon cells with one highlighted, like a segmented control. */
    static final class Segmented {
        final LinearLayout view;
        final View[] cells;
        int selected = -1;
        interface OnPick { void pick(int i); }

        Segmented(Context c, String[] icons, final OnPick cb) {
            view = row(c);
            view.setBackgroundColor(LINE);
            view.setPadding(1, 1, 1, 1);
            cells = new View[icons.length];
            for (int i = 0; i < icons.length; i++) {
                final int k = i;
                ImageView iv = new ImageView(c);
                iv.setImageDrawable(new Icons(icons[i], TEXT));
                int p = dp(c, 13);
                iv.setPadding(p, p, p, p);
                iv.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { select(k); cb.pick(k); } });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(c, 52), 1);
                if (i > 0) lp.leftMargin = 1;
                view.addView(iv, lp);
                cells[i] = iv;
            }
            select(0);
        }

        void select(int i) {
            selected = i;
            for (int k = 0; k < cells.length; k++)
                cells[k].setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), new ColorDrawable(k == i ? BLUE : BAR), null));
        }
    }

    // ---------------- motion ----------------
    // Android itself runs these at zero length when animations are removed in the accessibility settings.
    static final android.animation.TimeInterpolator SOFT = new android.view.animation.DecelerateInterpolator(1.6f);

    /** Lets a panel that has just been added rise into place. */
    static void appear(View v) {
        if (Motion.reduced) return;
        v.setAlpha(0);
        v.setTranslationY(dp(v.getContext(), 16));
        v.animate().alpha(1).translationY(0).setDuration(180).setInterpolator(SOFT).setListener(null).withLayer().start();
    }

    /** Lowers a panel and then removes it. */
    static void vanish(final View v) {
        final ViewGroup p = (ViewGroup) v.getParent();
        if (p == null) return;
        if (Motion.reduced) { p.removeView(v); return; }
        v.animate().alpha(0).setDuration(130).setInterpolator(SOFT).withLayer().withEndAction(new Runnable() { public void run() { p.removeView(v); } }).start();
    }

    /** Whatever is shown or hidden in this layout next moves its neighbours there instead of making them jump. */
    static void smoothNext(ViewGroup parent) {
        if (Motion.reduced || parent == null || !parent.isLaidOut()) return;
        android.transition.TransitionSet t = new android.transition.TransitionSet();
        t.addTransition(new android.transition.ChangeBounds()).addTransition(new android.transition.Fade());
        t.setOrdering(android.transition.TransitionSet.ORDERING_TOGETHER);
        t.setDuration(180);
        t.setInterpolator(SOFT);
        android.transition.TransitionManager.beginDelayedTransition(parent, t);
    }

    /** Slide-in panel over a FrameLayout, from the left or right edge, with a dimming scrim. */
    static final class Sheet {
        final View scrim;
        final ScrollView panel;
        final LinearLayout content;
        final boolean right;
        final int width;
        boolean open;

        Sheet(Context c, FrameLayout root, boolean right, int widthPx) {
            this.right = right;
            this.width = widthPx;
            scrim = new View(c);
            scrim.setBackgroundColor(0x99000000);
            scrim.setVisibility(View.GONE);
            scrim.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { close(); } });
            root.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            panel = new ScrollView(c);
            panel.setBackgroundColor(BAR);
            panel.setElevation(dp(c, 16));
            content = col(c);
            content.setPadding(dp(c, 20), dp(c, 8), dp(c, 20), dp(c, 24));
            panel.addView(content);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.gravity = right ? Gravity.END : Gravity.START;
            root.addView(panel, lp);
            panel.setTranslationX(right ? widthPx : -widthPx);
            panel.setVisibility(View.INVISIBLE);
        }

        void open() {
            if (open) return;
            open = true;
            scrim.animate().cancel();
            panel.animate().cancel();
            if (scrim.getVisibility() != View.VISIBLE) scrim.setAlpha(0);
            scrim.setVisibility(View.VISIBLE);
            panel.setVisibility(View.VISIBLE);
            // It sets off once its contents are laid out: that frame takes longer, and used to swallow the first part of
            // the slide.
            panel.postOnAnimation(new Runnable() {
                public void run() {
                    if (!open) return;
                    scrim.animate().alpha(1).setDuration(220).setInterpolator(SOFT).setListener(null).start();
                    panel.animate().translationX(0).setDuration(240).setInterpolator(SOFT).setListener(null).start();
                }
            });
        }

        void close() {
            if (!open) return;
            open = false;
            scrim.animate().alpha(0).setDuration(200).setInterpolator(SOFT).setListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) { if (!open) scrim.setVisibility(View.GONE); }
            }).start();
            panel.animate().translationX(right ? width : -width).setDuration(200).setInterpolator(SOFT).setListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) { if (!open) panel.setVisibility(View.INVISIBLE); }
            }).start();
        }
    }

    interface OnChoice { void choose(int i); }

    /** Dialog with a titled, icon-led list of choices (Import studies, Share, and similar). */
    static AlertDialog choices(Context c, String titleText, String subtitle, String[] icons, String[] labels, final OnChoice cb) {
        LinearLayout l = col(c);
        l.setPadding(dp(c, 28), dp(c, 24), dp(c, 28), dp(c, 8));
        TextView t = text(c, titleText, 24, TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        l.addView(t);
        View bar = new View(c);
        bar.setBackgroundColor(ACCENT);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(c, 64), dp(c, 3));
        bl.topMargin = dp(c, 12);
        l.addView(bar, bl);
        if (subtitle != null) l.addView(heading(c, subtitle));
        else l.addView(new View(c), new LinearLayout.LayoutParams(1, dp(c, 12)));
        final AlertDialog[] d = new AlertDialog[1];
        for (int i = 0; i < labels.length; i++) {
            final int k = i;
            actionRow(c, l, icons[i], labels[i], new View.OnClickListener() { public void onClick(View v) { d[0].dismiss(); cb.choose(k); } });
        }
        l.removeViewAt(l.getChildCount() - 1);
        ScrollView sv = new ScrollView(c);
        sv.addView(l);
        d[0] = new AlertDialog.Builder(c).setView(sv).setNegativeButton("Cancel", null).create();
        return d[0];
    }

    static void confirm(Context c, String msg, String action, final Runnable r) {
        new AlertDialog.Builder(c).setMessage(msg)
                .setPositiveButton(action, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { r.run(); } })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------------- grouped settings cards ----------------
    static final int C_BLUE = 0xFF42A5F5, C_GREEN = 0xFF66BB6A, C_TEAL = 0xFF26A69A, C_AMBER = 0xFFFFB300, C_PURPLE = 0xFFAB47BC, C_RED = 0xFFEF5350;

    /** A titled rounded card; add rows to the returned container. */
    static LinearLayout group(Context c, LinearLayout parent, String title) {
        TextView t = text(c, title.toUpperCase(java.util.Locale.getDefault()), 12.5f, SUB);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(c, 6), dp(c, 22), 0, dp(c, 8));
        parent.addView(t);
        LinearLayout card = col(c);
        card.setBackground(rounded(CARD, dp(c, 16)));
        card.setClipToOutline(true);
        parent.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    static View badge(Context c, String icon, int color) {
        LinearLayout b = row(c);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor((color & 0x00FFFFFF) | 0x33000000);
        b.setBackground(g);
        b.addView(iconView(c, icon, 20, color));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 38), dp(c, 38)));
        return b;
    }

    static void cardDivider(Context c, LinearLayout card) {
        if (card.getChildCount() == 0) return;
        View v = new View(c);
        v.setBackgroundColor(0xFF3E3E42);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1)));
        lp.leftMargin = dp(c, 68);
        card.addView(v, lp);
    }

    /** Icon badge, title, optional subtitle, and an optional trailing view. Returns {row, subtitle}. */
    static View[] setting(Context c, LinearLayout card, String icon, int color, String title, String subtitle, View trailing, View.OnClickListener l) {
        cardDivider(c, card);
        LinearLayout r = row(c);
        r.setPadding(dp(c, 16), dp(c, 12), dp(c, 14), dp(c, 12));
        r.setMinimumHeight(dp(c, 64));
        r.addView(badge(c, icon, color));
        LinearLayout tc = col(c);
        tc.setPadding(dp(c, 14), 0, dp(c, 8), 0);
        TextView t = text(c, title, 16, color == C_RED ? C_RED : TEXT);
        tc.addView(t);
        TextView st = text(c, subtitle == null ? "" : subtitle, 13, SUB);
        st.setVisibility(subtitle == null ? View.GONE : View.VISIBLE);
        tc.addView(st);
        r.addView(tc, wrapWeight(1));
        if (trailing != null) r.addView(trailing);
        else if (l != null) r.addView(iconView(c, "chevronr", 20, SUB));
        if (l != null) {
            r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, new ColorDrawable(0xFFFFFFFF)));
            r.setOnClickListener(l);
        }
        card.addView(r);
        return new View[]{r, st};
    }

    static Switch settingSwitch(Context c, LinearLayout card, String icon, int color, String title, String subtitle, boolean on, CompoundButton.OnCheckedChangeListener l) {
        final Switch s = new Switch(c);
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{ACCENT, 0xFFEEEEEE}));
        s.setTrackTintList(new ColorStateList(st, new int[]{0xFF1E5A8C, 0xFF5A5A5E}));
        s.setChecked(on);
        s.setOnCheckedChangeListener(l);
        View[] r = setting(c, card, icon, color, title, subtitle, s, null);
        r[0].setOnClickListener(new View.OnClickListener() { public void onClick(View v) { s.toggle(); } });
        r[0].setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, new ColorDrawable(0xFFFFFFFF)));
        return s;
    }

    interface OnValue { void value(int v); }

    /** Titled slider showing its value; min..max inclusive. */
    static android.widget.SeekBar slider(Context c, LinearLayout parent, String icon, int color, String title, final int min, int max, int value, final String unit, final OnValue cb) {
        LinearLayout box = col(c);
        box.setPadding(dp(c, 16), dp(c, 12), dp(c, 14), dp(c, 6));
        LinearLayout top = row(c);
        if (color != 0) top.addView(badge(c, icon, color)); else top.addView(iconView(c, icon, 26, TEXT));
        TextView t = text(c, title, 16, TEXT);
        t.setPadding(dp(c, 14), 0, 0, 0);
        top.addView(t, wrapWeight(1));
        final TextView val = text(c, value + " " + unit, 15, VALUE);
        val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        top.addView(val);
        box.addView(top);
        android.widget.SeekBar sb = new android.widget.SeekBar(c);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, value - min)));
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(ACCENT));
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar s, int p, boolean user) { val.setText((p + min) + " " + unit); if (user) cb.value(p + min); }
            public void onStartTrackingTouch(android.widget.SeekBar s) { }
            public void onStopTrackingTouch(android.widget.SeekBar s) { }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 6);
        box.addView(sb, lp);
        LinearLayout ticks = row(c);
        ticks.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        ticks.addView(text(c, String.valueOf(min), 12, SUB), wrapWeight(1));
        ticks.addView(text(c, String.valueOf(max), 12, SUB));
        box.addView(ticks);
        if (parent.getChildCount() > 0 && parent.getBackground() != null) cardDivider(c, parent);
        parent.addView(box);
        return sb;
    }

    // ---------------- progress, empty states, errors, icon bars ----------------

    /**
     * Progress window: a title, a large percentage, a slim bar, what's happening, and (when stats are given) items
     * done and left, speed, and time left. Long jobs can be minimised (allowMinimise) to a small bar at the bottom of
     * the screen, so the app stays usable; tap the bar to bring the window back. A percentage in the message
     * ("Building volume… 45%") drives the bar; otherwise it animates until done.
     */
    static final class Busy extends android.app.Dialog {
        final TextView title, msg, pct, statsT, miniT;
        final android.widget.ProgressBar bar, miniBar;
        final LinearLayout buttons, full, mini;
        final ImageView minBtn;
        final long started = System.currentTimeMillis();
        long sDone = -1, sTotal, sBytes;
        String sUnit = "files";
        int percent = -1;
        boolean minimised;

        Busy(Context c) {
            super(c);
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            FrameLayout root = new FrameLayout(c);
            full = col(c);
            full.setBackground(rounded(CARD, dp(c, 18)));
            int p = dp(c, 20);
            full.setPadding(p, dp(c, 14), dp(c, 10), dp(c, 12));
            LinearLayout head = row(c);
            head.setGravity(Gravity.CENTER_VERTICAL);
            title = text(c, "", 16.5f, TEXT);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            minBtn = iconView(c, "minimize", 22, SUB);
            minBtn.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
            minBtn.setBackground(ripple(rounded(0x00000000, dp(c, 10))));
            minBtn.setContentDescription("Minimise");
            minBtn.setVisibility(View.GONE);
            minBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { setMinimised(true); } });
            tooltip(minBtn, "Minimise: keep working while this runs");
            head.addView(minBtn);
            full.addView(head);
            LinearLayout body = col(c);
            body.setPadding(0, 0, dp(c, 10), 0);
            pct = text(c, "", 30, TEXT);
            pct.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            pct.setPadding(0, dp(c, 6), 0, 0);
            body.addView(pct);
            bar = slimBar(c);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(c, 6));
            bl.topMargin = dp(c, 8);
            body.addView(bar, bl);
            msg = text(c, "", 14, TEXT);
            msg.setPadding(0, dp(c, 12), 0, 0);
            body.addView(msg);
            statsT = text(c, "", 12.5f, SUB);
            statsT.setPadding(0, dp(c, 4), 0, 0);
            statsT.setVisibility(View.GONE);
            body.addView(statsT);
            buttons = row(c);
            buttons.setGravity(Gravity.END);
            body.addView(buttons, new LinearLayout.LayoutParams(-1, -2));
            full.addView(body);
            root.addView(full);

            mini = col(c);
            mini.setBackground(rounded(0xF2232326, dp(c, 22)));
            mini.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
            miniT = text(c, "", 13.5f, TEXT);
            miniT.setSingleLine(true);
            miniT.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mini.addView(miniT);
            miniBar = slimBar(c);
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, dp(c, 4));
            ml.topMargin = dp(c, 6);
            mini.addView(miniBar, ml);
            mini.setVisibility(View.GONE);
            mini.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { setMinimised(false); } });
            root.addView(mini);
            setContentView(root);
            if (getWindow() != null) {
                getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                getWindow().setLayout(Math.min(dp(c, 380), c.getResources().getDisplayMetrics().widthPixels - dp(c, 40)), -2);
            }
            final android.os.Handler tick = new android.os.Handler(android.os.Looper.getMainLooper());
            tick.post(new Runnable() { public void run() { if (!isShowing() && System.currentTimeMillis() - started > 2000) return; refreshStats(); tick.postDelayed(this, 1000); } });
        }

        static android.widget.ProgressBar slimBar(Context c) {
            android.widget.ProgressBar b = new android.widget.ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
            b.setMax(100);
            b.setIndeterminate(true);
            b.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            b.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            b.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF4A4A50));
            return b;
        }

        /** Shows the minimise button; use for imports, downloads, and sends, which carry on while the app is used. */
        Busy allowMinimise() { minBtn.setVisibility(View.VISIBLE); return this; }

        void setMinimised(boolean on) {
            minimised = on;
            full.setVisibility(on ? View.GONE : View.VISIBLE);
            mini.setVisibility(on ? View.VISIBLE : View.GONE);
            android.view.Window w = getWindow();
            if (w == null) return;
            if (on) {
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
                // not focusable either, so Back and the keyboard go to the screen behind while the bar is minimised
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
                w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                w.setGravity(Gravity.BOTTOM);
                android.view.WindowManager.LayoutParams lp = w.getAttributes();
                lp.y = dp(getContext(), 90);
                w.setAttributes(lp);
            } else {
                w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
                w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                w.setGravity(Gravity.CENTER);
                android.view.WindowManager.LayoutParams lp = w.getAttributes();
                lp.y = 0;
                w.setAttributes(lp);
            }
            refreshMini();
        }

        @Override public void onBackPressed() { if (minBtn.getVisibility() == View.VISIBLE && !minimised) setMinimised(true); }

        void setMessage(CharSequence m) {
            String s = m == null ? "" : m.toString();
            java.util.regex.Matcher mt = java.util.regex.Pattern.compile("(\\d{1,3})\\s*%").matcher(s);
            if (mt.find()) {
                int v = Math.min(100, Integer.parseInt(mt.group(1)));
                percent = v;
                bar.setIndeterminate(false); bar.setProgress(v);
                miniBar.setIndeterminate(false); miniBar.setProgress(v);
                pct.setText(v + "%");
                pct.setVisibility(View.VISIBLE);
                s = (s.substring(0, mt.start()) + s.substring(mt.end())).trim();
            } else if (percent < 0) pct.setVisibility(View.GONE);
            int nl = s.indexOf('\n');
            String head = nl < 0 ? s : s.substring(0, nl).trim(), rest = nl < 0 ? "" : s.substring(nl + 1).trim();
            title.setText(head);
            msg.setText(rest);
            msg.setVisibility(rest.isEmpty() ? View.GONE : View.VISIBLE);
            refreshMini();
        }

        /** Items done of total (and bytes so far, for the speed); drives the bar and the stats line. */
        void stats(long done, long total, long bytes, String unit) {
            sDone = done; sTotal = total; sBytes = bytes; sUnit = unit;
            if (total > 0) {
                int v = (int) Math.min(100, done * 100 / total);
                percent = v;
                bar.setIndeterminate(false); bar.setProgress(v);
                miniBar.setIndeterminate(false); miniBar.setProgress(v);
                pct.setText(v + "%");
                pct.setVisibility(View.VISIBLE);
            }
            refreshStats();
        }

        void refreshStats() {
            String st = statsLine();
            statsT.setText(st);
            statsT.setVisibility(st.isEmpty() ? View.GONE : View.VISIBLE);
            refreshMini();
        }

        void refreshMini() {
            String t = title.getText().toString();
            miniT.setText((percent >= 0 ? percent + "%  ·  " : "") + t + (sDone >= 0 && sTotal > 0 ? "  ·  " + sDone + " of " + sTotal : ""));
        }

        String statsLine() {
            long ms = Math.max(1, System.currentTimeMillis() - started);
            if (ms < 1500 && sDone < 0) return "";
            StringBuilder b = new StringBuilder();
            if (sDone >= 0 && sTotal > 0) {
                long left = sTotal - sDone;
                b.append(sDone).append(" of ").append(sTotal).append(' ').append(sUnit);
                if (sBytes > 0) b.append("  ·  ").append(Library.fmtSize((long) (sBytes * 1000.0 / ms))).append("/s");
                if (sDone > 0 && left > 0) {
                    long eta = (long) (left * (ms / (double) sDone) / 1000);
                    b.append("\n").append(left).append(" left, about ").append(eta < 60 ? eta + " s" : (eta / 60) + " min " + (eta % 60) + " s");
                    b.append("  ·  ");
                } else b.append("\n");
            }
            long sec = ms / 1000;
            b.append(sec < 60 ? sec + " s" : (sec / 60) + " min " + (sec % 60) + " s").append(" so far");
            return b.toString();
        }

        /** Pause / Resume: the label flips and p gets the new state. */
        void addPause(final OnPause p) {
            final TextView b = text(getContext(), "Pause", 15, VALUE);
            b.setPadding(dp(getContext(), 14), dp(getContext(), 10), dp(getContext(), 4), dp(getContext(), 4));
            b.setOnClickListener(new View.OnClickListener() {
                boolean paused;
                public void onClick(View v) { paused = !paused; b.setText(paused ? "Resume" : "Pause"); p.paused(paused); }
            });
            buttons.addView(b, 0);
        }

        interface OnPause { void paused(boolean on); }

        void setButton(int which, CharSequence label, final android.content.DialogInterface.OnClickListener l) {
            TextView b = text(getContext(), label.toString(), 15, VALUE);
            b.setPadding(dp(getContext(), 14), dp(getContext(), 10), dp(getContext(), 4), dp(getContext(), 4));
            final int w = which;
            b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if (l != null) l.onClick(Busy.this, w); } });
            buttons.addView(b);
        }
    }

    /** Friendly empty state: icon, title, explanation, and an optional action. */
    static LinearLayout empty(Context c, String icon, String title, String body, String action, View.OnClickListener l) {
        LinearLayout v = col(c);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setPadding(dp(c, 32), dp(c, 40), dp(c, 32), dp(c, 40));
        LinearLayout badge = row(c);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(rounded(CARD, dp(c, 40)));
        badge.addView(iconView(c, icon, 36, SUB));
        v.addView(badge, new LinearLayout.LayoutParams(dp(c, 80), dp(c, 80)));
        TextView t = text(c, title, 18, TEXT);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(0, dp(c, 16), 0, dp(c, 6));
        v.addView(t);
        TextView b = text(c, body, 14.5f, SUB);
        b.setGravity(Gravity.CENTER);
        b.setLineSpacing(0, 1.15f);
        v.addView(b);
        if (action != null && l != null) {
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
            al.topMargin = dp(c, 18);
            v.addView(pill(c, action, null, l), al);
        }
        return v;
    }

    /** Turns a failure into a message that says what happened and what to try. */
    static String friendly(Throwable t) {
        if (t == null) return "Something went wrong.";
        if (t instanceof OutOfMemoryError) return "Not enough memory on this phone for that. Close other apps and try again, or choose a lower quality.";
        if (t instanceof java.io.FileNotFoundException) return "The file is no longer available. It may have been moved or deleted.";
        if (t instanceof java.net.UnknownHostException) return "Can't reach the server. Check the internet connection or VPN.";
        if (t instanceof java.net.SocketTimeoutException) return "The server took too long to answer. Try again, or check the connection.";
        if (t instanceof javax.net.ssl.SSLException) return "A secure connection couldn't be made. Check the server address and its certificate.";
        if (t instanceof java.util.zip.ZipException) return "This ZIP file is damaged or incomplete.";
        if (t instanceof ArrayIndexOutOfBoundsException || t instanceof NegativeArraySizeException || t instanceof java.nio.BufferUnderflowException)
            return "This image couldn't be read. The file may be damaged, truncated, or use an unusual encoding.";
        String m = t.getMessage();
        if (m == null || m.trim().isEmpty()) return "Something went wrong (" + t.getClass().getSimpleName() + "). Try again; if it keeps happening, report it from About.";
        return m;
    }

    /** A row of icon buttons; long-press any icon to see what it does. */
    static LinearLayout iconBar(Context c, String[] icons, String[] labels, final OnChoice cb) {
        LinearLayout bar = row(c);
        bar.setGravity(Gravity.CENTER);
        bar.setBackground(rounded(0xF22A2A2E, dp(c, 28)));
        bar.setElevation(dp(c, 8));
        bar.setPadding(dp(c, 6), dp(c, 6), dp(c, 6), dp(c, 6));
        for (int i = 0; i < icons.length; i++) {
            final int k = i;
            ImageButton b = toolBtn(c, icons[i], labels[i], new View.OnClickListener() { public void onClick(View v) { cb.choose(k); } });
            bar.addView(b);
        }
        return bar;
    }

    /** Lays children out in rows, wrapping to the next row when one is full. */
    static final class Flow extends ViewGroup {
        final int gapH, gapV;
        Flow(Context c) { super(c); gapH = dp(c, 8); gapV = dp(c, 8); }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int width = MeasureSpec.getSize(wSpec), x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                if (ch.getVisibility() == GONE) continue;
                ch.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int cw = ch.getMeasuredWidth(), chh = ch.getMeasuredHeight();
                if (x > 0 && x + cw > width) { x = 0; y += rowH + gapV; rowH = 0; }
                x += cw + gapH;
                rowH = Math.max(rowH, chh);
            }
            setMeasuredDimension(width, y + rowH);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l, x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                if (ch.getVisibility() == GONE) continue;
                int cw = ch.getMeasuredWidth(), chh = ch.getMeasuredHeight();
                if (x > 0 && x + cw > width) { x = 0; y += rowH + gapV; rowH = 0; }
                ch.layout(x, y, x + cw, y + chh);
                x += cw + gapH;
                rowH = Math.max(rowH, chh);
            }
        }
    }

    /** A neutral action button (outlined, accent icon), distinct from the filled style used for switched-on tools. */
    static LinearLayout actionChip(Context c, String label, String icon, View.OnClickListener l) {
        LinearLayout r = row(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(c, 12), dp(c, 9), dp(c, 14), dp(c, 9));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0x14FFFFFF);
        g.setCornerRadius(dp(c, 12));
        g.setStroke(Math.max(1, dp(c, 1)), 0x33FFFFFF);
        r.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), g, null));
        if (icon != null) r.addView(iconView(c, icon, 20, ACCENT));
        TextView t = text(c, label, 14, TEXT);
        t.setPadding(icon != null ? dp(c, 8) : 0, 0, 0, 0);
        r.addView(t);
        r.setOnClickListener(l);
        return r;
    }
}
