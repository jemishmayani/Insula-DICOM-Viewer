/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.app.ProgressDialog;
import android.os.Handler;
import android.os.Looper;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.ArrayList;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class BaseActivity extends Activity {
    static final int REQ_UNLOCK = 900, REQ_SAVE = 901;
    byte[] pendingBytes;
    File pendingFile;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Ui.secure(this)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (b != null) { String pf = b.getString("insula.pendingFile"); if (pf != null) pendingFile = new File(pf); }
        Compat.edgeToEdge(this);
        Compat.registerBack(this, new Runnable() { public void run() { if (!handleBack()) defaultBack(); } });
    }

    /**
     * When Android closes the app in the background and the user comes back to a viewer, MPR or 3D screen, the
     * process starts again with an empty library. Rather than closing the screen, this loads the library (from its
     * index, usually well under a second) and opens the screen again. Returns true if the caller should stop onCreate.
     */
    boolean needsLibrary() {
        if (Library.scanned) return false;
        TextView t = new TextView(this);
        t.setText("Loading your library…");
        t.setTextColor(0xFFBBBBBB);
        t.setGravity(android.view.Gravity.CENTER);
        setContentView(t);
        new Thread() {
            public void run() {
                try { Library.ensureScanned(null); } catch (Throwable ignored) { }
                runOnUiThread(new Runnable() { public void run() { if (!isDestroyed()) recreate(); } });
            }
        }.start();
        return true;
    }

    /** Screens override this to close panels, sheets, or modes first. Return true if Back was used. */
    protected boolean handleBack() { return false; }

    /** Android 13 to 15 (and older) still deliver Back here. */
    @Override public void onBackPressed() { if (!handleBack()) super.onBackPressed(); }

    /** What Back does when nothing on screen needs it (Android 16+ path). */
    void defaultBack() {
        if (isTaskRoot()) moveTaskToBack(true); else finish();
    }

    /** Wraps every screen so its content sits clear of the status bar, navigation bar, cutouts, and keyboard. */
    @Override public void setContentView(android.view.View v) {
        android.widget.FrameLayout shell = new android.widget.FrameLayout(this);
        shell.setBackgroundColor(Ui.BAR);
        shell.addView(v, new android.widget.FrameLayout.LayoutParams(-1, -1));
        shell.setOnApplyWindowInsetsListener(new android.view.View.OnApplyWindowInsetsListener() {
            public android.view.WindowInsets onApplyWindowInsets(android.view.View view, android.view.WindowInsets in) {
                int[] i = Compat.insets(in);
                view.setPadding(i[0], i[1], i[2], i[3]);
                return in;
            }
        });
        super.setContentView(shell);
        shell.requestApplyInsets();
    }

    @Override protected void onResume() {
        super.onResume();
        if (Ui.prefs(this).getBoolean("lock", false) && !App.prompting) {
            long away = App.bgSince == 0 ? 0 : SystemClock.elapsedRealtime() - App.bgSince;
            boolean expired = App.bgSince != 0 && away > (App.external ? 180000 : 3000);
            if (!App.unlocked || expired) { App.unlocked = false; requestUnlock(); }
        }
        App.bgSince = 0;
        if (!App.prompting) App.external = false;
    }

    void requestUnlock() {
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) { App.unlocked = true; Ui.toast(this, "App lock needs a screen lock (PIN, pattern, or biometrics) set on this device."); return; }
        Intent i = km.createConfirmDeviceCredentialIntent("Insula DICOM Viewer", "Unlock to view medical images");
        if (i == null) { App.unlocked = true; return; }
        App.prompting = true;
        App.external = true;
        super.startActivityForResult(i, REQ_UNLOCK);
    }

    @Override public void startActivityForResult(Intent intent, int requestCode, Bundle options) {
        App.external = true;
        super.startActivityForResult(intent, requestCode, options);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_UNLOCK) {
            App.prompting = false;
            if (res == RESULT_OK) App.unlocked = true; else finishAffinity();
            return;
        }
        if (req == REQ_SAVE) {
            final File f = pendingFile;
            pendingBytes = null; pendingFile = null;
            if (res == RESULT_OK && data != null && data.getData() != null) writePending(data.getData(), f);
            else if (f != null) Library.deleteTree(f);   // cancelled: the working copy holds patient data
        }
    }

    /** The export waiting for the picker outlives the app being closed while the picker is open. */
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (pendingFile != null) out.putString("insula.pendingFile", pendingFile.getPath());
    }

    /** Opens the system "save as" picker; the content is written when the user picks a location. */
    void saveAs(String name, String mime, byte[] bytes, File file) {
        if (bytes != null && file == null) {
            // kept as a file, not in memory, so it survives the app being closed while the picker is open
            try {
                file = new File(Library.exportDir, "pending-" + System.currentTimeMillis() + "-" + name.replaceAll("[^A-Za-z0-9._-]", "_"));
                java.io.FileOutputStream fo = new java.io.FileOutputStream(file);
                try { fo.write(bytes); } finally { fo.close(); }
                bytes = null;
            } catch (Exception e) { file = null; }
        }
        pendingBytes = bytes; pendingFile = file;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, REQ_SAVE);
    }

    /**
     * Copies the export to the picked location on a background thread (a study set can be gigabytes, and the location
     * may be a cloud folder), then deletes the working copy. Refuses, and removes the empty file the picker made, when
     * the export is gone: it never reports "Saved." for an empty file.
     */
    void writePending(final Uri uri, final File src) {
        if (src == null || !src.isFile()) {
            try { android.provider.DocumentsContract.deleteDocument(getContentResolver(), uri); } catch (Exception ignored) { }
            Ui.toast(this, "Nothing was saved: the export is no longer here. Please export it again.");
            return;
        }
        final Ui.Busy pd = new Ui.Busy(this);
        pd.setMessage("Saving…");
        pd.setCancelable(false);
        pd.show();
        new Thread() {
            public void run() {
                String err = null;
                OutputStream os = null;
                InputStream in = null;
                try {
                    os = getContentResolver().openOutputStream(uri);
                    if (os == null) throw new Exception("the location can't be written to");
                    in = new FileInputStream(src);
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) os.write(b, 0, n);
                } catch (Throwable e) {
                    err = e.getMessage() == null ? e.toString() : e.getMessage();
                } finally {
                    try { if (in != null) in.close(); } catch (Exception ignored) { }
                    try { if (os != null) os.close(); } catch (Exception e) { if (err == null) err = e.getMessage(); }
                    Library.deleteTree(src);
                }
                final String fe = err;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (isDestroyed()) return;
                        try { pd.dismiss(); } catch (Exception ignored) { }
                        Ui.toast(BaseActivity.this, fe == null ? "Saved." : "Could not save: " + fe);
                    }
                });
            }
        }.start();
    }

    void share(File f, String mime) {
        Intent s = new Intent(Intent.ACTION_SEND);
        s.setType(mime);
        s.putExtra(Intent.EXTRA_STREAM, ShareProvider.uriFor(f));
        s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        App.external = true;
        startActivity(Intent.createChooser(s, "Share"));
    }

    /** Asks whether to save to storage or share via another app. */
    void saveOrShare(final String name, final String mime, final File f) {
        new AlertDialog.Builder(this).setTitle(name)
                .setItems(new String[]{"Save to device…", "Share…"}, new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        if (w == 0) saveAs(name, mime, null, f); else share(f, mime);
                    }
                }).show();
    }

    // ---------------- reports and documents ----------------
    /** Readable summaries of a study's reports, dose reports, documents, and presentation states. */
    void showDocs(final List<Library.Series> series) {
        if (series.isEmpty()) { Ui.toast(this, "This study has no reports or documents."); return; }
        new Thread() {
            public void run() {
                final List<DocSummary.Doc> docs = DocSummary.read(series);
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        if (docs.size() == 1) { showDoc(docs.get(0)); return; }
                        String[] t = new String[docs.size()];
                        for (int i = 0; i < t.length; i++) t[i] = docs.get(i).title + "  ·  " + docs.get(i).kind;
                        new AlertDialog.Builder(BaseActivity.this).setTitle("Reports and documents").setItems(t, new android.content.DialogInterface.OnClickListener() {
                            public void onClick(android.content.DialogInterface d, int w) { showDoc(docs.get(w)); }
                        }).setNegativeButton("Close", null).show();
                    }
                });
            }
        }.start();
    }

    void showDoc(final DocSummary.Doc doc) {
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        android.widget.TextView tv = Ui.text(this, doc.kind + "\n\n" + doc.text, 14, Ui.TEXT);
        tv.setTextIsSelectable(true);
        int p = Ui.dp(this, 20);
        tv.setPadding(p, p / 2, p, p / 2);
        sv.addView(tv);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(doc.title).setView(sv).setNegativeButton("Close", null);
        if (doc.document != null) b.setPositiveButton("Save document", new android.content.DialogInterface.OnClickListener() {
            public void onClick(android.content.DialogInterface d, int w) {
                try {
                    boolean pdf = doc.mime != null && doc.mime.contains("pdf");
                    String name = doc.title.replaceAll("[^A-Za-z0-9 _-]", "").trim().replace(' ', '_');
                    File f = new File(Library.exportDir, (name.isEmpty() ? "document" : name) + (pdf ? ".pdf" : ".bin"));
                    byte[] data = doc.document;
                    int n = data.length;
                    while (n > 0 && (data[n - 1] == 0 || data[n - 1] == ' ')) n--;
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                    try { fo.write(data, 0, n); } finally { fo.close(); }
                    saveOrShare(f.getName(), pdf ? "application/pdf" : "application/octet-stream", f);
                } catch (Exception e) { Ui.toast(BaseActivity.this, "Couldn't save: " + Ui.friendly(e)); }
            }
        });
        Ui.secure(b.show());
    }

    // ---------------- study sets ----------------
    final Handler ui = new Handler(Looper.getMainLooper());

    /** Asks for a name and whether to anonymize, then packs the studies into a study-set ZIP to save or share. */
    void exportStudySet(final List<Library.Study> studies, String defaultName) {
        if (studies.isEmpty()) { Ui.toast(this, "There are no studies to export."); return; }
        LinearLayout l = Ui.col(this);
        int p = Ui.dp(this, 20);
        l.setPadding(p, p / 2, p, 0);
        final EditText name = Ui.field(this, "Study set name");
        name.setText(defaultName);
        l.addView(name);
        final CheckBox anon = new CheckBox(this);
        anon.setText("Anonymize patient details");
        anon.setTextColor(Ui.TEXT);
        l.addView(anon);
        int imgs = 0;
        for (Library.Study s : studies) imgs += s.imageCount();
        l.addView(Ui.text(this, studies.size() + " stud" + (studies.size() == 1 ? "y" : "ies") + ", " + imgs + " files. Includes measurements, annotations, key images, and album membership. "
                + "Anyone with the file can open it in Insula or any DICOM viewer.", 13, Ui.SUB));
        new android.app.AlertDialog.Builder(this).setTitle("Export study set").setView(l)
                .setPositiveButton("Export", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        String n = name.getText().toString().trim();
                        runExportSet(studies, n.isEmpty() ? "Study set" : n, anon.isChecked());
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    void runExportSet(final List<Library.Study> studies, final String name, final boolean anon) {
        final Ui.Busy pd = new Ui.Busy(this);
        pd.setMessage("Packing study set…");
        pd.setCancelable(false);
        pd.show();
        new Thread() {
            public void run() {
                String safe = name.replaceAll("[^A-Za-z0-9 _-]", "").trim().replace(' ', '_');
                if (safe.isEmpty()) safe = "study_set";
                final File out = new File(Library.exportDir, safe + ".insula.zip");
                String err = null;
                int n = 0;
                try {
                    n = Backup.exportStudySet(BaseActivity.this, studies, name, anon, out, new Library.Progress() {
                        public void update(final int done, final int total, String m) {
                            ui.post(new Runnable() { public void run() { pd.setMessage("Packing study set… " + done + " of " + total); } });
                        }
                    });
                } catch (Exception e) { err = Ui.friendly(e); }
                final String fe = err;
                final int fn = n;
                Store.log(BaseActivity.this, "share", "Exported study set \"" + name + "\"", fe == null ? fn + " files, " + Library.fmtSize(out.length()) + (anon ? ", anonymized" : "") : "Failed: " + fe, fe == null);
                ui.post(new Runnable() {
                    public void run() {
                        pd.dismiss();
                        if (fe != null) { Ui.toast(BaseActivity.this, "Export failed: " + fe); return; }
                        saveOrShare(out.getName(), "application/zip", out);
                    }
                });
            }
        }.start();
    }

    /** Imports a study-set ZIP (or any DICOM/ZIP file) and applies its measurements, key images, and albums. */
    void importStudySet(final android.net.Uri uri, final Runnable after) {
        final Ui.Busy pd = new Ui.Busy(this);
        pd.setMessage("Importing study set…");
        pd.setCancelable(false);
        pd.show();
        new Thread() {
            public void run() {
                final int[] st = new int[3];
                final List<byte[]> man = new ArrayList<>();
                String err = null;
                try {
                    java.io.InputStream in = getContentResolver().openInputStream(uri);
                    Library.importStream(in, st, null, man);
                    in.close();
                } catch (Exception e) { err = Ui.friendly(e); }
                StringBuilder sb = new StringBuilder();
                for (byte[] m : man) { String r = Backup.applyManifest(BaseActivity.this, m); if (!r.isEmpty()) sb.append(r).append(". "); }
                final String fe = err, extra = sb.toString();
                Store.log(BaseActivity.this, "file", "Imported study set", fe != null ? "Failed: " + fe : st[0] + " images added" + (st[2] > 0 ? ", " + st[2] + " already present" : "") + (extra.isEmpty() ? "" : ". " + extra), fe == null);
                ui.post(new Runnable() {
                    public void run() {
                        pd.dismiss();
                        if (fe != null) Ui.toast(BaseActivity.this, "Import failed: " + fe);
                        else if (man.isEmpty() && st[0] + st[2] == 0) Ui.toast(BaseActivity.this, "No DICOM files or study set found in that file.");
                        else Ui.toast(BaseActivity.this, st[0] + " images imported" + (st[2] > 0 ? ", " + st[2] + " already in library" : "") + ". " + extra);
                        if (after != null) after.run();
                    }
                });
            }
        }.start();
    }

    interface OnPassword { void password(char[] pw); }

    /** Optional AES-256 password for an exported ZIP; pw is empty for an ordinary ZIP. Nothing happens on Cancel. */
    void askZipPassword(final OnPassword then) {
        LinearLayout c = Ui.col(this);
        int p = Ui.dp(this, 20);
        c.setPadding(p, Ui.dp(this, 4), p, 0);
        TextView t = Ui.text(this, "To protect the ZIP with a password (AES-256: opens in Windows, 7-Zip, and macOS), type it twice. Leave both empty for an ordinary ZIP. Send the password separately.", 14, Ui.SUB);
        c.addView(t);
        final android.widget.EditText a = Ui.field(this, "Password"), b = Ui.field(this, "Again");
        int type = android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;
        a.setInputType(type); b.setInputType(type);
        c.addView(a); c.addView(b);
        new android.app.AlertDialog.Builder(this).setTitle("Password (optional)").setView(c)
                .setPositiveButton("Export", new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int w) {
                        String x = a.getText().toString(), y = b.getText().toString();
                        if (!x.equals(y)) { Ui.toast(BaseActivity.this, "The passwords don't match. Export again."); return; }
                        if (!x.isEmpty() && x.length() < 6) { Ui.toast(BaseActivity.this, "Use at least 6 characters, or leave the password empty."); return; }
                        then.password(x.toCharArray());
                    }
                }).setNegativeButton("Cancel", null).show();
    }
}
