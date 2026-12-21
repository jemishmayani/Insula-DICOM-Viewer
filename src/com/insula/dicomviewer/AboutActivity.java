/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;

public class AboutActivity extends BaseActivity {
    static final String DEVELOPER = "Dr. Jemish Mayani";
    static final String EMAIL = "jemishmayani1403@gmail.com";
    static final String DOCS = Updates.REPO_URL + "/blob/main/docs/";

    final Handler h = new Handler(Looper.getMainLooper());
    String version = "";
    int versionCode;
    Button updateBtn;
    TextView updateStatus;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            versionCode = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception ignored) { }

        LinearLayout screen = Ui.col(this);
        screen.setBackgroundColor(Ui.BG);
        LinearLayout top = Ui.topBar(this);
        top.addView(Ui.icon(this, "back", new View.OnClickListener() { public void onClick(View v) { finish(); } }));
        TextView t = Ui.title(this, "About");
        t.setPadding(Ui.dp(this, 12), 0, 0, 0);
        top.addView(t, Ui.wrapWeight(1));
        screen.addView(top);
        ScrollView sv = new ScrollView(this);
        LinearLayout c = Ui.col(this);
        c.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 36));
        sv.addView(c);
        screen.addView(sv, Ui.vweight(1));

        // Hero
        LinearLayout hero = Ui.col(this);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 20)));
        hero.setPadding(Ui.dp(this, 20), Ui.dp(this, 26), Ui.dp(this, 20), Ui.dp(this, 20));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        hero.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 84), Ui.dp(this, 84)));
        TextView name = Ui.text(this, "Insula DICOM Viewer", 22, Ui.TEXT);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 2));
        hero.addView(name);
        TextView ver = Ui.text(this, "Version " + version + " (build " + versionCode + ")", 14, Ui.SUB);
        hero.addView(ver);
        TextView tag = Ui.text(this, "Free, open-source DICOM viewer for Android. Your images stay on your phone.", 14.5f, Ui.TEXT);
        tag.setGravity(Gravity.CENTER);
        tag.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 14));
        hero.addView(tag);
        updateBtn = Ui.pill(this, "Check for updates", "download", new View.OnClickListener() { public void onClick(View v) { checkUpdates(); } });
        hero.addView(updateBtn, new LinearLayout.LayoutParams(-1, -2));
        updateStatus = Ui.text(this, "Contacts GitHub only when you tap it.", 12.5f, Ui.SUB);
        updateStatus.setGravity(Gravity.CENTER);
        updateStatus.setPadding(0, Ui.dp(this, 8), 0, 0);
        hero.addView(updateStatus);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = Ui.dp(this, 16);
        c.addView(hero, hl);

        // Disclaimer
        LinearLayout g = Ui.group(this, c, "Important");
        Ui.setting(this, g, "shield", Ui.WARN, "Not a medical device",
                "For reference, teaching, and patient use. Not for primary diagnosis.", null, new View.OnClickListener() {
                    public void onClick(View v) { Ui.fullNotice(AboutActivity.this, Notices.MEDICAL); }
                });
        for (final Notices.Notice n : Notices.ALL) {
            if (n == Notices.MEDICAL) continue;
            Ui.setting(this, g, "shield", Ui.SUB, n.title, n.brief, null, new View.OnClickListener() { public void onClick(View v) { Ui.fullNotice(AboutActivity.this, n); } });
        }

        g = Ui.group(this, c, "Help and project");
        Ui.setting(this, g, "book", Ui.C_PURPLE, "Guide", "What every tool does", null, new View.OnClickListener() {
            public void onClick(View v) { startActivity(new Intent(AboutActivity.this, GuideActivity.class)); }
        });
        Ui.setting(this, g, "file", Ui.C_PURPLE, "Online user guide", "The full manual on GitHub", null, new View.OnClickListener() {
            public void onClick(View v) { open(DOCS + "USER_GUIDE.md"); }
        });
        Ui.setting(this, g, "export", Ui.C_BLUE, "Source code", "github.com/" + Updates.REPO, null, new View.OnClickListener() {
            public void onClick(View v) { open(Updates.REPO_URL); }
        });
        Ui.setting(this, g, "download", Ui.C_BLUE, "All releases", "Download any version", null, new View.OnClickListener() {
            public void onClick(View v) { open(Updates.RELEASES_URL); }
        });
        Ui.setting(this, g, "report", Ui.C_BLUE, "Report a problem or suggest a feature", "Opens GitHub issues", null, new View.OnClickListener() {
            public void onClick(View v) { reportProblem(); }
        });
        Ui.setting(this, g, "eye", Ui.C_GREEN, "Privacy policy", "The app collects no data", null, new View.OnClickListener() {
            public void onClick(View v) { open(DOCS + "PRIVACY.md"); }
        });

        g = Ui.group(this, c, "Licences");
        Ui.setting(this, g, "info", Ui.C_TEAL, "GNU General Public License v3", "Insula is free software; see the terms", null, new View.OnClickListener() {
            public void onClick(View v) { showText("GNU General Public License v3", R.raw.license_gpl3); }
        });
        Ui.setting(this, g, "info", Ui.C_TEAL, "Copyright and additional permission", "NOTICE: copyright, warranty, JJ2000 permission", null, new View.OnClickListener() {
            public void onClick(View v) { showText("Notice", R.raw.notice); }
        });
        Ui.setting(this, g, "info", Ui.C_TEAL, "JJ2000 JPEG 2000 decoder", "Third-party component, own licence", null, new View.OnClickListener() {
            public void onClick(View v) { showText("JJ2000", R.raw.license_jj2000); }
        });
        Ui.setting(this, g, "info", Ui.C_TEAL, "OpenJPH HTJ2K block decoder", "Ported to Java; BSD 2-Clause licence", null, new View.OnClickListener() {
            public void onClick(View v) { showText("OpenJPH", R.raw.license_openjph); }
        });

        g = Ui.group(this, c, "Developer");
        Ui.setting(this, g, "teacher", Ui.C_AMBER, DEVELOPER, "Developer and maintainer", null, null);
        Ui.setting(this, g, "report", Ui.C_AMBER, "Email", EMAIL, null, new View.OnClickListener() {
            public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + EMAIL));
                i.putExtra(Intent.EXTRA_SUBJECT, "Insula DICOM Viewer " + version);
                try { startActivity(i); } catch (Exception e) { copy("Email", EMAIL); }
            }
        });
        Ui.setting(this, g, "copy", Ui.C_AMBER, "Copy app and device info", "Paste it into bug reports", null, new View.OnClickListener() {
            public void onClick(View v) { copy("App info", appInfo()); }
        });

        TextView legal = Ui.text(this, "Copyright © 2026 " + DEVELOPER + ".\n\n"
                + "This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License "
                + "as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.\n\n"
                + "This program comes with ABSOLUTELY NO WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A "
                + "PARTICULAR PURPOSE.", 12.5f, Ui.SUB);
        legal.setPadding(Ui.dp(this, 6), Ui.dp(this, 22), Ui.dp(this, 6), 0);
        legal.setLineSpacing(0, 1.15f);
        c.addView(legal);
        setContentView(screen);
    }

    String appInfo() {
        return "Insula DICOM Viewer " + version + " (build " + versionCode + ")\n"
                + "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
                + "Device: " + Build.MANUFACTURER + " " + Build.MODEL;
    }

    void open(String url) {
        App.external = true;
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { copy("Link", url); }
    }

    void copy(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
        Ui.toast(this, label + " copied.");
    }

    void reportProblem() {
        Ui.notice(this, Notices.REPORT, "Continue", new Runnable() { public void run() { copy("App info", appInfo()); open(Updates.REPO_URL + "/issues/new/choose"); } });
    }

    void showText(String title, int rawId) {
        String s;
        try {
            InputStream in = getResources().openRawResource(rawId);
            s = new String(Library.readAll(in), "UTF-8");
            in.close();
        } catch (Exception e) { s = "Couldn't load the text: " + e.getMessage(); }
        TextView tv = Ui.text(this, s, 12, Ui.TEXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        int p = Ui.dp(this, 18);
        tv.setPadding(p, p / 2, p, p / 2);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this).setTitle(title).setView(sv).setPositiveButton("Close", null).show();
    }

    void checkUpdates() {
        updateBtn.setEnabled(false);
        updateStatus.setTextColor(Ui.SUB);
        updateStatus.setText("Checking GitHub…");
        new Thread() {
            public void run() {
                Updates.Release r = null;
                String err = null;
                try { r = Updates.fetchLatest(); } catch (Exception e) { err = e.getMessage(); }
                final Updates.Release fr = r;
                final String fe = err;
                h.post(new Runnable() {
                    public void run() {
                        updateBtn.setEnabled(true);
                        if (fe != null) { updateStatus.setTextColor(Ui.WARN); updateStatus.setText(fe); return; }
                        int cmp = Updates.compare(fr.tag, version);
                        if (cmp <= 0) {
                            updateStatus.setTextColor(0xFF81C784);
                            updateStatus.setText("You're up to date. Latest release: " + fr.tag + ".");
                            return;
                        }
                        updateStatus.setTextColor(Ui.VALUE);
                        updateStatus.setText(fr.tag + " is available.");
                        showUpdate(fr);
                    }
                });
            }
        }.start();
    }

    void showUpdate(final Updates.Release r) {
        ScrollView sv = new ScrollView(this);
        TextView tv = Ui.text(this, "", 14.5f, Ui.TEXT);
        String html = "<p>You have " + Md.esc(version) + ".</p>" + Md.toHtml(r.notes);
        tv.setText(android.text.Html.fromHtml(html));
        tv.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        tv.setLinkTextColor(Ui.VALUE);
        int p = Ui.dp(this, 22);
        tv.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 8));
        sv.addView(tv);
        final Updates.Asset apk = Updates.pick(r, "apk", "");
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(r.name.isEmpty() ? r.tag : r.name).setView(sv)
                .setNeutralButton("Release page", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { open(r.pageUrl); } })
                .setNegativeButton("Later", null);
        if (apk != null) b.setPositiveButton("Download and install" + (apk.size > 0 ? " (" + Library.fmtSize(apk.size) + ")" : ""), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) { downloadUpdate(r, apk); }
        });
        b.show();
    }

    /** Downloads the APK inside the app, then hands it to Android's installer (studies and settings are kept). */
    /** False in the Google Play build (./build.sh --play), which may not install its own updates. */
    boolean selfUpdate() {
        try {
            String[] req = getPackageManager().getPackageInfo(getPackageName(), android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions;
            if (req != null) for (String q : req) if ("android.permission.REQUEST_INSTALL_PACKAGES".equals(q)) return true;
        } catch (Exception ignored) { }
        return false;
    }

    void downloadUpdate(final Updates.Release r, final Updates.Asset apk) {
        if (!selfUpdate()) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + getPackageName()))); }
            catch (Exception e) { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + getPackageName()))); }
            return;
        }
        final Updates.Cancel cancel = new Updates.Cancel();
        final Ui.Busy pd = new Ui.Busy(this);
        pd.setMessage("Downloading " + r.tag + "…");
        pd.setCancelable(false);
        pd.setButton(DialogInterface.BUTTON_NEGATIVE, "Cancel", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { cancel.stop = true; } });
        pd.show();
        final java.io.File dir = new java.io.File(getCacheDir(), "exports");
        dir.mkdirs();
        final java.io.File to = new java.io.File(dir, apk.name);
        new Thread() {
            public void run() {
                String err = null;
                try {
                    Updates.download(r, apk, to, new Updates.Progress() {
                        public void update(final long d, final long t) {
                            h.post(new Runnable() { public void run() { pd.setMessage("Downloading " + r.tag + "\n" + Library.fmtSize(d) + (t > 0 ? " of " + Library.fmtSize(t) + " " + (d * 100 / t) + "%" : "")); } });
                        }
                    }, cancel);
                } catch (Exception e) { err = e.getMessage(); }
                final String fe = err;
                Store.log(AboutActivity.this, "download", "Update " + r.tag, fe == null ? apk.name + ", " + Library.fmtSize(to.length()) + ", checksum verified" : "Failed: " + fe, fe == null);
                h.post(new Runnable() {
                    public void run() {
                        pd.dismiss();
                        if (fe != null) {
                            if (!cancel.stop) new AlertDialog.Builder(AboutActivity.this).setTitle("Update not installed").setMessage(fe)
                                    .setPositiveButton("Release page", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { open(r.pageUrl); } })
                                    .setNegativeButton("Close", null).show();
                            return;
                        }
                        install(to);
                    }
                });
            }
        }.start();
    }

    java.io.File pendingApk;

    /** Android 8+: whether the user has let Insula install updates (PackageManager.canRequestPackageInstalls). */
    boolean canInstall() {
        if (Build.VERSION.SDK_INT < 26) return true;
        try { return (Boolean) getPackageManager().getClass().getMethod("canRequestPackageInstalls").invoke(getPackageManager()); }
        catch (Exception e) { return true; }
    }

    void install(java.io.File apk) {
        if (!canInstall()) {
            // Android asks once whether Insula may install updates; come back here and the install continues.
            pendingApk = apk;
            Ui.toast(this, "Allow Insula to install updates, then go back.");
            App.external = true;
            try { startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + getPackageName()))); }
            catch (Exception e) { Ui.toast(this, "Open Settings › Apps › Insula › Install unknown apps."); }
            return;
        }
        pendingApk = null;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(ShareProvider.uriFor(apk), "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        App.external = true;
        try { startActivity(i); } catch (Exception e) { Ui.toast(this, "Couldn't open the installer: " + e.getMessage()); }
    }

    @Override protected void onResume() {
        super.onResume();
        if (pendingApk != null && pendingApk.exists() && canInstall()) install(pendingApk);
    }
}
