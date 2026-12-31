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
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** DICOMweb client with one profile per institution: QIDO-RS study search, WADO-RS retrieval. */
public class PacsActivity extends BaseActivity {
    static final String[] AUTH = {"basic", "bearer", "oauth", "none"};
    static final String[] AUTH_LABELS = {"Username and password", "Access token", "Hospital sign-in (OAuth)", "No sign-in"};
    static final int REQ_CA = 31, REQ_KEY = 32;

    /** A file the profile editor asked for (certificate), delivered from the system picker. */
    interface Picked { void got(byte[] data); }
    /** The profile editor's sign-in, waiting for the browser to come back to the app. */
    interface SignReturn { void got(String redirect); }
    Picked picked;
    SignReturn signReturn;

    static final class Result { Store.Profile p; String uid, name, id, date, mods, desc, count; }

    EditText name, pid, date, modality;
    TextView status, profileName, profileSub;
    final List<Result> results = new ArrayList<>();
    BaseAdapter adapter;
    final Handler h = new Handler(Looper.getMainLooper());
    Ui.Busy pd;
    volatile boolean cancel;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout screen = Ui.col(this);
        screen.setBackgroundColor(Ui.BG);
        LinearLayout top = Ui.topBar(this);
        top.addView(Ui.icon(this, "back", new View.OnClickListener() { public void onClick(View v) { finish(); } }));
        TextView t = Ui.title(this, "DICOM query");
        t.setPadding(Ui.dp(this, 12), 0, 0, 0);
        top.addView(t, Ui.wrapWeight(1));
        top.addView(Ui.icon(this, "settings", new View.OnClickListener() { public void onClick(View v) { manageProfiles(); } }));
        screen.addView(top);

        // Profile selector card
        LinearLayout card = Ui.row(this);
        card.setBackground(Ui.ripple(Ui.rounded(Ui.CARD, Ui.dp(this, 8))));
        int cp = Ui.dp(this, 14);
        card.setPadding(cp, cp, cp, cp);
        card.addView(Ui.iconView(this, "server", 30, Ui.ACCENT));
        LinearLayout cc = Ui.col(this);
        cc.setPadding(Ui.dp(this, 14), 0, 0, 0);
        profileName = Ui.text(this, "", 17, Ui.TEXT);
        profileName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        profileSub = Ui.text(this, "", 13, Ui.SUB);
        profileSub.setSingleLine(true);
        profileSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cc.addView(profileName);
        cc.addView(profileSub);
        card.addView(cc, Ui.wrapWeight(1));
        card.addView(Ui.iconView(this, "chevron", 24, Ui.TEXT));
        card.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pickProfile(); } });
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int m = Ui.dp(this, 12);
        cl.setMargins(m, m, m, Ui.dp(this, 4));
        screen.addView(card, cl);

        LinearLayout body = Ui.col(this);
        body.setPadding(m, 0, m, 0);
        name = Ui.field(this, "Patient name (wildcards * allowed)");
        pid = Ui.field(this, "Patient ID");
        LinearLayout r2 = Ui.row(this);
        date = Ui.field(this, "Date YYYYMMDD or range");
        date.setInputType(InputType.TYPE_CLASS_TEXT);
        modality = Ui.field(this, "Modality");
        r2.addView(date, Ui.wrapWeight(1.6f));
        r2.addView(modality, Ui.wrapWeight(1));
        body.addView(name);
        body.addView(pid);
        body.addView(r2);
        LinearLayout chips = Ui.row(this);
        final String[] dl = {"Any date", "Today", "Yesterday", "Last 7 days", "Last 30 days"};
        for (int i = 0; i < dl.length; i++) {
            final int k = i;
            chips.addView(Ui.btn(this, dl[i], new View.OnClickListener() { public void onClick(View v) { date.setText(dateRange(k)); } }));
        }
        body.addView(Ui.hscroll(this, chips));
        Button search = Ui.pill(this, "Search", "search", new View.OnClickListener() { public void onClick(View v) { search(); } });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = Ui.dp(this, 6);
        body.addView(search, sl);
        status = Ui.text(this, "", 13, Ui.SUB);
        status.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), 0, Ui.dp(this, 4));
        body.addView(status);
        screen.addView(body);

        ListView lv = new ListView(this);
        lv.setDividerHeight(0);
        adapter = new BaseAdapter() {
            public int getCount() { return results.size(); }
            public Object getItem(int i) { return results.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int pos, View cv, ViewGroup parent) { return resultRow(results.get(pos)); }
        };
        lv.setAdapter(adapter);
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View v, int pos, long id) {
                final Result r = results.get(pos);
                new AlertDialog.Builder(PacsActivity.this).setTitle("Download study?")
                        .setMessage((r.name.isEmpty() ? "(no name)" : r.name) + "\n" + Library.fmtDateLong(r.date) + "   " + r.mods + "\n" + r.desc + "\n\nFrom " + r.p.label())
                        .setPositiveButton("Download", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { download(r); } })
                        .setNegativeButton("Cancel", null).show();
            }
        });
        screen.addView(lv, Ui.vweight(1));
        setContentView(screen);

        updateProfileCard();
        String rp = getIntent().getStringExtra("retry_profile");
        if (rp != null && Store.profile(this, rp) != null) {
            // Retry from the Transfers page: download the study again (images already in the library are kept).
            Result r = new Result();
            r.p = Store.profile(this, rp);
            r.uid = getIntent().getStringExtra("retry_study");
            r.name = getIntent().getStringExtra("retry_label");
            download(r);
            return;
        }
        if (Store.profiles(this).isEmpty()) {
            status.setText("Add a PACS profile for each hospital or clinic you work with.");
            editProfile(null);
        }
    }

    View resultRow(Result r) {
        LinearLayout row = Ui.col(this);
        row.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        TextView a = Ui.text(this, (r.name.isEmpty() ? "(no name)" : r.name) + (r.id.isEmpty() ? "" : "   ID " + r.id), 16, Ui.TEXT);
        a.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.addView(a);
        row.addView(Ui.text(this, Library.fmtDateLong(r.date) + "   " + r.mods + "   " + r.desc + (r.count.isEmpty() ? "" : "   " + r.count + " images"), 13.5f, Ui.SUB));
        TextView src = Ui.text(this, r.p.label(), 13, Ui.VALUE);
        row.addView(src);
        return row;
    }

    // ---------------- profiles ----------------
    List<Store.Profile> targets() {
        List<Store.Profile> all = Store.profiles(this), out = new ArrayList<>();
        String act = Store.activeProfile(this);
        for (Store.Profile p : all) if (Store.ALL.equals(act) || p.id.equals(act)) out.add(p);
        return out;
    }

    void updateProfileCard() {
        List<Store.Profile> all = Store.profiles(this);
        String act = Store.activeProfile(this);
        if (all.isEmpty()) { profileName.setText("No PACS profile yet"); profileSub.setText("Tap to add your first server"); return; }
        if (Store.ALL.equals(act)) {
            profileName.setText("All profiles");
            StringBuilder sb = new StringBuilder();
            for (Store.Profile p : all) { if (sb.length() > 0) sb.append(", "); sb.append(p.name); }
            profileSub.setText("Searches " + all.size() + " servers: " + sb);
            return;
        }
        Store.Profile p = Store.profile(this, act);
        if (p == null) p = all.get(0);
        profileName.setText(p.name);
        profileSub.setText((p.institution.isEmpty() ? "" : p.institution + "   ") + p.base());
    }

    void pickProfile() {
        final List<Store.Profile> all = Store.profiles(this);
        if (all.isEmpty()) { editProfile(null); return; }
        final List<String> labels = new ArrayList<>();
        final List<String> icons = new ArrayList<>();
        for (Store.Profile p : all) { labels.add(p.label()); icons.add("server"); }
        if (all.size() > 1) { labels.add("All profiles"); icons.add("layers"); }
        labels.add("Add profile"); icons.add("plus");
        labels.add("Manage profiles"); icons.add("settings");
        Ui.choices(this, "PACS profile", null, icons.toArray(new String[0]), labels.toArray(new String[0]), new Ui.OnChoice() {
            public void choose(int i) {
                if (i < all.size()) Store.setActiveProfile(PacsActivity.this, all.get(i).id);
                else if (all.size() > 1 && i == all.size()) Store.setActiveProfile(PacsActivity.this, Store.ALL);
                else if (labels.get(i).equals("Add profile")) { editProfile(null); return; }
                else { manageProfiles(); return; }
                results.clear();
                adapter.notifyDataSetChanged();
                status.setText("");
                updateProfileCard();
            }
        }).show();
    }

    void manageProfiles() {
        final List<Store.Profile> all = Store.profiles(this);
        final List<String> labels = new ArrayList<>();
        final List<String> icons = new ArrayList<>();
        for (Store.Profile p : all) { labels.add(p.label()); icons.add("server"); }
        labels.add("Add profile"); icons.add("plus");
        Ui.choices(this, "Manage profiles", all.isEmpty() ? null : "Tap a profile to edit it", icons.toArray(new String[0]), labels.toArray(new String[0]), new Ui.OnChoice() {
            public void choose(int i) { editProfile(i < all.size() ? all.get(i) : null); }
        }).show();
    }

    void editProfile(final Store.Profile existing) {
        final Store.Profile p = existing == null ? new Store.Profile() : existing.copy();
        final String openedSecret = p.secret;
        LinearLayout l = Ui.col(this);
        int pad = Ui.dp(this, 20);
        l.setPadding(pad, pad / 2, pad, 0);
        final EditText nm = Ui.field(this, "Profile name, e.g. City Hospital");
        final EditText inst = Ui.field(this, "Institution (optional)");
        final EditText url = Ui.field(this, "https://pacs.example.org/dicom-web");
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText user = Ui.field(this, "Username");
        final EditText secret = Ui.field(this, "Password");
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final EditText issuer = Ui.field(this, "Sign-in server, e.g. https://login.hospital.org/realms/pacs");
        issuer.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText client = Ui.field(this, "Client ID from IT");
        final EditText scope = Ui.field(this, "Scopes (optional): " + OAuth.DEFAULT_SCOPE);
        nm.setText(p.name); inst.setText(p.institution); url.setText(p.url); user.setText(p.user);
        secret.setText("oauth".equals(p.auth) ? "" : p.secret);
        issuer.setText(p.oauthIssuer); client.setText(p.oauthClient); scope.setText(p.oauthScope);
        l.addView(label("Name")); l.addView(nm);
        l.addView(label("Institution")); l.addView(inst);
        l.addView(label("DICOMweb address")); l.addView(url);
        l.addView(Ui.text(this, "DICOMweb root, e.g. https://host/dicom-web (Orthanc: http://host:8042/dicom-web). Classic DICOM: dicom://PACS_AE@host:port, e.g. dicom://ORTHANC@192.168.1.10:4242, or dicoms:// for DICOM over TLS (port 2762 if none is given). Our AE title is INSULA; change it with ?calling=MYAE. Images are retrieved with C-GET.", 12, Ui.SUB));
        l.addView(label("Sign-in"));
        final int[] auth = {Math.max(0, java.util.Arrays.asList(AUTH).indexOf(p.auth))};
        final Button authBtn = Ui.btn(this, AUTH_LABELS[auth[0]], null);
        l.addView(authBtn);

        // Hospital sign-in (OAuth)
        final String[] signedFor = {"oauth".equals(p.auth) && !p.secret.isEmpty() ? p.oauthIssuer.trim() + "\n" + p.oauthClient.trim() : ""};
        final TextView signState = Ui.text(this, "", 13.5f, Ui.SUB);
        final Runnable showSign = new Runnable() {
            public void run() {
                boolean in = !signedFor[0].isEmpty() && signedFor[0].equals(issuer.getText().toString().trim() + "\n" + client.getText().toString().trim());
                signState.setTextColor(in ? 0xFF81C784 : Ui.SUB);
                signState.setText(in ? "Signed in" + (p.user.isEmpty() ? "." : " as " + p.user + ".") : "Not signed in.");
            }
        };
        final LinearLayout oauthBox = Ui.col(this);
        oauthBox.addView(issuer); oauthBox.addView(client); oauthBox.addView(scope);
        oauthBox.addView(Ui.text(this, "You sign in on the hospital's own page in your browser, with its password and two-factor rules. Ask IT to register Insula as a public (native) app with PKCE and the redirect address " + OAuth.ANDROID_REDIRECT + ", then give you the sign-in server and client ID.", 12, Ui.SUB));
        LinearLayout signRow = Ui.row(this);
        final Button signIn = Ui.btn(this, "Sign in", null);
        Button signOut = Ui.btn(this, "Sign out", new View.OnClickListener() {
            public void onClick(View v) { OAuth.signOut(p); signedFor[0] = ""; showSign.run(); }
        });
        signRow.addView(signIn); signRow.addView(signOut);
        oauthBox.addView(signRow);
        oauthBox.addView(signState);
        signIn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final Store.Profile t = p.copy();
                t.auth = "oauth"; t.oauthIssuer = issuer.getText().toString().trim(); t.oauthClient = client.getText().toString().trim(); t.oauthScope = scope.getText().toString().trim();
                signState.setTextColor(Ui.SUB);
                signState.setText("Opening the hospital's sign-in page…");
                new Thread() {
                    public void run() {
                        try {
                            final OAuth.Flow f = OAuth.begin(t, OAuth.ANDROID_REDIRECT);
                            OAuth.persistPending(f);
                            h.post(new Runnable() {
                                public void run() {
                                    signReturn = new SignReturn() {
                                        public void got(final String redirect) {
                                            signReturn = null;
                                            signState.setText("Finishing the sign-in…");
                                            new Thread() {
                                                public void run() {
                                                    try {
                                                        final String who = OAuth.finish(f, redirect);
                                                        OAuth.clearPending();
                                                        h.post(new Runnable() {
                                                            public void run() {
                                                                p.secret = t.secret; p.user = who;
                                                                p.oauthIssuer = t.oauthIssuer; p.oauthClient = t.oauthClient; p.oauthScope = t.oauthScope;
                                                                signedFor[0] = t.oauthIssuer + "\n" + t.oauthClient;
                                                                showSign.run();
                                                                if (t.secret.isEmpty()) { signState.setTextColor(Ui.WARN); signState.setText("Signed in" + (who.isEmpty() ? "" : " as " + who) + ", but the server gave no refresh token, so you'll need to sign in again when this sign-in ends (often within an hour). Adding offline_access to the scopes usually fixes this."); }
                                                            }
                                                        });
                                                    } catch (final Exception e) {
                                                        h.post(new Runnable() { public void run() { signState.setTextColor(Ui.WARN); signState.setText(String.valueOf(e.getMessage())); } });
                                                    }
                                                }
                                            }.start();
                                        }
                                    };
                                    signState.setText("Finish signing in in the browser; you'll come back here.");
                                    App.external = true;   // the app lock allows the trip to the browser
                                    try { startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(f.url))); }
                                    catch (Exception e) { signReturn = null; signState.setTextColor(Ui.WARN); signState.setText("No browser could open the sign-in page."); }
                                }
                            });
                        } catch (final Exception e) {
                            h.post(new Runnable() { public void run() { signState.setTextColor(Ui.WARN); signState.setText(String.valueOf(e.getMessage())); } });
                        }
                    }
                }.start();
            }
        });
        android.text.TextWatcher watch = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            public void onTextChanged(CharSequence c, int a, int b, int d) { }
            public void afterTextChanged(android.text.Editable e) { showSign.run(); }
        };
        issuer.addTextChangedListener(watch); client.addTextChangedListener(watch);

        final Runnable applyAuth = new Runnable() {
            public void run() {
                String a = AUTH[auth[0]];
                authBtn.setText(AUTH_LABELS[auth[0]] + "  ▾");
                user.setVisibility(a.equals("basic") ? View.VISIBLE : View.GONE);
                secret.setVisibility(a.equals("basic") || a.equals("bearer") ? View.VISIBLE : View.GONE);
                secret.setHint(a.equals("bearer") ? "Access token" : "Password");
                oauthBox.setVisibility(a.equals("oauth") ? View.VISIBLE : View.GONE);
            }
        };
        authBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(PacsActivity.this).setTitle("Sign-in").setSingleChoiceItems(AUTH_LABELS, auth[0], new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { auth[0] = w; applyAuth.run(); d.dismiss(); }
                }).show();
            }
        });
        l.addView(user);
        l.addView(secret);
        l.addView(oauthBox);
        showSign.run();
        applyAuth.run();
        TextView secNote = Ui.text(this, "Passwords, tokens and keys are encrypted with this phone's hardware-backed keystore.", 12, Ui.SUB);
        l.addView(secNote);

        // Hospital certificates
        l.addView(label("Hospital certificates (optional)"));
        l.addView(Ui.text(this, "For https:// and dicoms:// servers whose certificates come from the hospital's own authority, or that ask for a client certificate. IT can give you both.", 12, Ui.SUB));
        final TextView caInfo = Ui.text(this, "", 13, Ui.SUB), keyInfo = Ui.text(this, "", 13, Ui.SUB);
        final Runnable showCerts = new Runnable() {
            public void run() {
                caInfo.setText(p.tlsCa.isEmpty() ? "CA certificate: none (the phone's usual authorities only)" : "CA certificate: " + Tls.describeCa(p));
                keyInfo.setText(p.tlsKey.isEmpty() ? "Client certificate: none" : "Client certificate: " + Tls.describeKey(p));
            }
        };
        LinearLayout caRow = Ui.row(this), keyRow = Ui.row(this);
        caRow.addView(Ui.btn(this, "Add CA certificate", new View.OnClickListener() {
            public void onClick(View v) {
                pick(REQ_CA, new Picked() {
                    public void got(byte[] d) {
                        try { p.tlsCa = Tls.pem(Tls.certs(d)); showCerts.run(); }
                        catch (Exception e) { Ui.toast(PacsActivity.this, String.valueOf(e.getMessage())); }
                    }
                });
            }
        }));
        caRow.addView(Ui.btn(this, "Remove", new View.OnClickListener() { public void onClick(View v) { p.tlsCa = ""; showCerts.run(); } }));
        keyRow.addView(Ui.btn(this, "Add client certificate", new View.OnClickListener() {
            public void onClick(View v) {
                pick(REQ_KEY, new Picked() {
                    public void got(final byte[] d) {
                        final EditText pw = Ui.field(PacsActivity.this, "Password");
                        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                        LinearLayout box = Ui.col(PacsActivity.this);
                        int bp = Ui.dp(PacsActivity.this, 20);
                        box.setPadding(bp, bp / 2, bp, 0);
                        box.addView(pw);
                        new AlertDialog.Builder(PacsActivity.this).setTitle("Client certificate password").setView(box)
                                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface di, int w) {
                                        String pass = pw.getText().toString();
                                        try { Tls.keyStore(d, pass); p.tlsKey = B64.encode(d); p.tlsPass = pass; showCerts.run(); }
                                        catch (Exception e) { Ui.toast(PacsActivity.this, String.valueOf(e.getMessage())); }
                                    }
                                }).setNegativeButton("Cancel", null).show();
                    }
                });
            }
        }));
        keyRow.addView(Ui.btn(this, "Remove", new View.OnClickListener() { public void onClick(View v) { p.tlsKey = ""; p.tlsPass = ""; showCerts.run(); } }));
        l.addView(caInfo); l.addView(caRow); l.addView(keyInfo); l.addView(keyRow);
        showCerts.run();

        final TextView testResult = Ui.text(this, "", 13.5f, Ui.SUB);
        testResult.setPadding(0, Ui.dp(this, 6), 0, 0);
        Button test = Ui.btn(this, "Test connection", new View.OnClickListener() {
            public void onClick(View v) {
                final Store.Profile t = p.copy();
                t.url = url.getText().toString().trim(); t.auth = AUTH[auth[0]];
                if (!t.auth.equals("oauth")) { t.user = user.getText().toString().trim(); t.secret = secret.getText().toString(); }
                t.oauthIssuer = issuer.getText().toString().trim(); t.oauthClient = client.getText().toString().trim(); t.oauthScope = scope.getText().toString().trim();
                testResult.setTextColor(Ui.SUB);
                testResult.setText("Connecting… this can take up to a minute if the app has to look for the DICOMweb path.");
                new Thread() {
                    public void run() {
                        final String[] r = probe(t);
                        final boolean fo = r[0] != null && !r[1].contains("refused");
                        h.post(new Runnable() {
                            public void run() {
                                if (r[0] != null && !r[0].equals(t.base())) url.setText(r[0]);
                                testResult.setTextColor(fo ? 0xFF81C784 : Ui.WARN);
                                testResult.setText(r[1]);
                            }
                        });
                    }
                }.start();
            }
        });
        l.addView(test);
        l.addView(testResult);
        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(existing == null ? "New PACS profile" : "Edit profile").setView(sv)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null);
        if (existing != null) b.setNeutralButton("Delete", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                Ui.confirm(PacsActivity.this, "Delete the profile \"" + existing.name + "\"? Downloaded studies stay in your library.", "Delete", new Runnable() {
                    public void run() {
                        List<Store.Profile> all = Store.profiles(PacsActivity.this);
                        for (int i = 0; i < all.size(); i++) if (all.get(i).id.equals(existing.id)) { all.remove(i); break; }
                        Store.saveProfiles(PacsActivity.this, all);
                        OAuth.signOut(existing);
                        updateProfileCard();
                    }
                });
            }
        });
        final AlertDialog d = b.create();
        d.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface di) { signReturn = null; picked = null; } });
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String u = url.getText().toString().trim();
                String a = AUTH[auth[0]];
                if (nm.getText().toString().trim().isEmpty()) { nm.setError("Give this profile a name"); return; }
                if (!u.startsWith("http://") && !u.startsWith("https://") && !DimseLink.isAddress(u)) { url.setError("Start with https:// (or http:// on a local network), or dicom://AE@host:port (dicoms:// for TLS)"); return; }
                if (a.equals("oauth") && issuer.getText().toString().trim().isEmpty()) { issuer.setError("Enter the sign-in server from IT"); return; }
                if (a.equals("oauth") && client.getText().toString().trim().isEmpty()) { client.setError("Enter the client ID from IT"); return; }
                p.name = nm.getText().toString().trim();
                p.institution = inst.getText().toString().trim();
                p.url = u;
                p.auth = a;
                p.oauthIssuer = issuer.getText().toString().trim(); p.oauthClient = client.getText().toString().trim(); p.oauthScope = scope.getText().toString().trim();
                if (a.equals("oauth")) {
                    if (!signedFor[0].equals(p.oauthIssuer + "\n" + p.oauthClient)) { p.secret = ""; p.user = ""; }
                    else p.secret = OAuth.tokenToSave(p, openedSecret);
                } else {
                    p.user = a.equals("basic") ? user.getText().toString().trim() : "";
                    p.secret = a.equals("none") ? "" : secret.getText().toString();
                }
                List<Store.Profile> all = Store.profiles(PacsActivity.this);
                boolean found = false;
                for (int i = 0; i < all.size(); i++) if (all.get(i).id.equals(p.id)) { all.set(i, p); found = true; }
                if (!found) all.add(p);
                boolean secure = Store.saveProfiles(PacsActivity.this, all);
                if (!found) Store.setActiveProfile(PacsActivity.this, p.id);
                d.dismiss();
                updateProfileCard();
                if (!secure) Ui.toast(PacsActivity.this, "This phone couldn't encrypt the password or key, so it's kept only until you close the app.");
                else if (a.equals("oauth") && p.secret.isEmpty() && !OAuth.signedIn(p)) Ui.toast(PacsActivity.this, "Saved " + p.name + ". Sign in from the profile before searching.");
                else if (u.startsWith("http://")) Ui.toast(PacsActivity.this, "Saved. Plain http:// is unencrypted; use it only on a trusted local network.");
                else if (u.toLowerCase(Locale.ROOT).startsWith("dicom://")) Ui.toast(PacsActivity.this, "Saved " + p.name + ". Classic DICOM without TLS isn't encrypted; use it only on the hospital network.");
                else Ui.toast(PacsActivity.this, "Saved " + p.name + ".");
            }
        });
    }

    /** Opens the system file picker; the file's bytes go to cb. */
    void pick(int req, Picked cb) {
        picked = cb;
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, req); } catch (Exception e) { picked = null; Ui.toast(this, "No file picker is available."); }
    }

    @Override protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CA && req != REQ_KEY) return;
        Picked cb = picked;
        picked = null;
        if (cb == null || res != RESULT_OK || data == null || data.getData() == null) return;
        try {
            InputStream in = getContentResolver().openInputStream(data.getData());
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 1 << 20) throw new Exception("This file is too large to be a certificate."); }
            in.close();
            cb.got(bo.toByteArray());
        } catch (Exception e) { Ui.toast(this, "Couldn't read the file: " + e.getMessage()); }
    }

    @Override protected void onNewIntent(android.content.Intent i) { super.onNewIntent(i); takeSignIn(); }

    @Override protected void onResume() { super.onResume(); takeSignIn(); }

    /** Hands a sign-in redirect (from OAuthRedirectActivity) to the profile editor that is waiting for it. */
    void takeSignIn() {
        String d = OAuth.takeDelivered();
        if (d == null) return;
        if (signReturn != null) { signReturn.got(d); return; }
        // the app was closed while the browser was open: finish from what was kept, then save to the profile
        final String redirect = d;
        new Thread() {
            public void run() {
                String msg;
                try { msg = "Signed in to " + OAuth.resume(redirect) + "."; }
                catch (Exception e) { msg = String.valueOf(e.getMessage()); }
                final String fm = msg;
                h.post(new Runnable() { public void run() { if (!isDestroyed()) { Ui.toast(PacsActivity.this, fm); updateProfileCard(); } } });
            }
        }.start();
    }

    TextView label(String s) {
        TextView t = Ui.text(this, s, 13, Ui.ACCENT);
        t.setPadding(0, Ui.dp(this, 12), 0, 0);
        return t;
    }

    String dateRange(int k) {
        if (k == 0) return "";
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.ROOT);
        Calendar c = Calendar.getInstance();
        String today = f.format(c.getTime());
        if (k == 1) return today;
        if (k == 2) { c.add(Calendar.DAY_OF_YEAR, -1); return f.format(c.getTime()); }
        c.add(Calendar.DAY_OF_YEAR, k == 3 ? -6 : -29);
        return f.format(c.getTime()) + "-" + today;
    }

    // ---------------- network ----------------
    /** An HTTP error with its status code and a plain-language explanation. */
    // The DICOMweb client lives in the shared core (DicomWeb); these keep this screen's code unchanged.
    static String explain(int code) { return DicomWeb.explain(code); }
    static byte[] http(Store.Profile p, String url, String accept, String[] ctOut) throws Exception { return DicomWeb.http(p, url, accept, ctOut); }
    static byte[] http(Store.Profile p, String url, String accept, String[] ctOut, int timeout) throws Exception { return DicomWeb.http(p, url, accept, ctOut, timeout); }
    static byte[] json(Store.Profile p, String url) throws Exception { return DicomWeb.json(p, url); }
    static byte[] json(Store.Profile p, String url, int timeout) throws Exception { return DicomWeb.json(p, url, timeout); }
    static String[] probe(Store.Profile t) { return DicomWeb.probe(t); }
    static String enc(String s) { return DicomWeb.enc(s); }
    static String jv(JSONObject o, String tag) { return DicomWeb.jv(o, tag); }

    void search() {
        final List<Store.Profile> ts = targets();
        if (ts.isEmpty()) { editProfile(null); return; }
        StringBuilder q = new StringBuilder();
        String nm = name.getText().toString().trim();
        if (!nm.isEmpty()) q.append("&PatientName=").append(enc(nm.contains("*") ? nm : nm + "*"));
        String id = pid.getText().toString().trim();
        if (!id.isEmpty()) q.append("&PatientID=").append(enc(id));
        String dt = date.getText().toString().trim();
        if (!dt.isEmpty()) q.append("&StudyDate=").append(enc(dt));
        String mo = modality.getText().toString().trim().toUpperCase(Locale.ROOT);
        if (!mo.isEmpty()) q.append("&ModalitiesInStudy=").append(enc(mo));
        final String filters = q.toString();
        final String fnm = nm, fid = id, fdt = dt, fmo = mo;
        final String query = "/studies?limit=100&includefield=00081030&includefield=00080061&includefield=00201206&includefield=00201208" + filters + (nm.isEmpty() ? "" : "&fuzzymatching=true");
        final String plain = "/studies?limit=100" + filters;
        status.setText(ts.size() == 1 ? "Searching " + ts.get(0).name + "…" : "Searching " + ts.size() + " servers…");
        new Thread() {
            public void run() {
                final List<Result> res = new ArrayList<>();
                final StringBuilder errs = new StringBuilder();
                boolean more = false;
                for (Store.Profile p : ts) {
                    int before = res.size();
                    try {
                        if (DimseLink.is(p)) {
                            for (DimseLink.Hit hh : DimseLink.search(p, fnm, fid, fdt, fmo, 100)) {
                                Result r = new Result();
                                r.p = p; r.uid = hh.uid; r.name = hh.name; r.id = hh.id; r.date = hh.date; r.mods = hh.mods; r.desc = hh.desc; r.count = hh.count;
                                res.add(r);
                            }
                            more |= res.size() - before >= 100;
                            continue;
                        }
                        byte[] d;
                        try { d = json(p, p.base() + query); }
                        catch (DicomWeb.HttpErr e) { if (e.code == 400) d = json(p, p.base() + plain); else throw e; }
                        JSONArray a = d.length == 0 ? new JSONArray() : new JSONArray(new String(d, "UTF-8"));
                        for (int i = 0; i < a.length(); i++) {
                            JSONObject o = a.getJSONObject(i);
                            Result r = new Result();
                            r.p = p; r.uid = jv(o, "0020000D"); r.name = jv(o, "00100010"); r.id = jv(o, "00100020");
                            r.date = jv(o, "00080020"); r.mods = jv(o, "00080061"); r.desc = jv(o, "00081030"); r.count = jv(o, "00201208");
                            res.add(r);
                        }
                        more |= res.size() - before >= 100;
                    } catch (Exception e) {
                        if (errs.length() > 0) errs.append("\n");
                        errs.append(p.name).append(": ").append(e.getMessage());
                    }
                }
                final String cut = more ? " Only the first 100 per server are listed: add a name, ID, or date to see the rest." : "";
                java.util.Collections.sort(res, new java.util.Comparator<Result>() {
                    public int compare(Result a, Result b) { return b.date.compareTo(a.date); }
                });
                h.post(new Runnable() {
                    public void run() {
                        results.clear();
                        results.addAll(res);
                        adapter.notifyDataSetChanged();
                        String s = res.size() + " stud" + (res.size() == 1 ? "y" : "ies") + " found" + (res.isEmpty() ? "." : ". Tap one to download." + cut);
                        status.setText(errs.length() > 0 ? s + "\n" + errs : s);
                        status.setTextColor(errs.length() > 0 && res.isEmpty() ? Ui.WARN : Ui.SUB);
                    }
                });
            }
        }.start();
    }

    Downloader current;

    void download(final Result r) {
        final Downloader dl = new Downloader(r.p, r.uid);
        current = dl;
        pd = new Ui.Busy(this);
        pd.setMessage("Listing series…");
        pd.setCancelable(false);
        pd.setButton(DialogInterface.BUTTON_NEGATIVE, "Cancel", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { dl.cancel = true; } });
        pd.addPause(new Ui.Busy.OnPause() { public void paused(boolean on) { dl.paused = on; } });
        pd.allowMinimise();
        pd.show();
        final long t0 = System.currentTimeMillis();
        new Thread() {
            public void run() {
                final String err = dl.run(new Downloader.Listener() {
                    public void progress(final int done, final int total, final long bytes) {
                        h.post(new Runnable() {
                            public void run() {
                                if (pd == null) return;
                                pd.setMessage("Downloading from " + r.p.name + "\n" + Library.fmtSize(bytes) + " received");
                                if (total > 0) pd.stats(done, total, bytes, "images");
                            }
                        });
                    }
                });
                final int[] st = dl.stats;
                if (st[0] + st[2] > 0) Store.setSource(PacsActivity.this, r.uid, r.p.label());
                final long secs = Math.max(1, (System.currentTimeMillis() - t0) / 1000);
                final String speed = Library.fmtSize(dl.bytes.get()) + " in " + secs + " s";
                String label = r.name == null || r.name.isEmpty() ? r.uid : r.name;
                Store.log(PacsActivity.this, "server", "Download from " + r.p.name + ": " + label,
                        (err != null ? "Stopped: " + err + ". " : dl.cancel ? "Cancelled. " : "") + st[0] + " images saved" + (st[2] > 0 ? ", " + st[2] + " already in library" : "") + ", " + speed,
                        err == null && !dl.cancel, Store.retryDownload(r.p.id, r.uid, label));
                h.post(new Runnable() {
                    public void run() {
                        Ui.close(pd);   // safe if this screen was closed while the download ran minimised
                        if (err != null) Ui.toast(getApplicationContext(), "Download stopped: " + err + " (" + st[0] + " images saved)");
                        else Ui.toast(getApplicationContext(), (dl.cancel ? "Cancelled. " : "") + st[0] + " images downloaded" + (st[2] > 0 ? ", " + st[2] + " already in library" : "") + " (" + speed + ").");
                    }
                });
            }
        }.start();
    }

    static List<byte[]> multipart(byte[] body, String ct) { return DicomWeb.multipart(body, ct); }

    static int indexOf(byte[] a, byte[] p, int from) { return DicomWeb.indexOf(a, p, from); }
}
