/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.event.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;
import java.io.File;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

import org.json.JSONArray;
import org.json.JSONObject;

/** DICOMweb client with one profile per institution: QIDO-RS study search and WADO-RS retrieval. */
final class DeskPacs extends JFrame {
    static final String[] AUTH = {"basic", "bearer", "oauth", "none"};
    static final String[] AUTH_LABELS = {"Username and password", "Access token", "Hospital sign-in (OAuth)", "No sign-in"};
    /** The sign-in that is waiting for the browser, so a new one (or closing the editor) can stop it. */
    static volatile OAuth.Loopback signingIn;
    static DeskPacs instance;

    static final class Result { Store.Profile p; String uid, name, id, date, mods, desc, count; }

    final JTextField name = DeskUi.field("Patient name (wildcards * allowed)"), pid = DeskUi.field("Patient ID"),
            date = DeskUi.field("Date YYYYMMDD or range"), modality = DeskUi.field("Modality, e.g. CT");
    final JLabel status = DeskUi.label(" ", 13, DeskUi.SUB), profileName = DeskUi.title("", 16), profileSub = DeskUi.label("", 13, DeskUi.SUB);
    final DefaultListModel<Result> model = new DefaultListModel<>();
    final JList<Result> list = new JList<>(model);

    static void open(Component parent) {
        if (instance != null && instance.isDisplayable()) { instance.toFront(); return; }
        instance = new DeskPacs();
        instance.setLocationRelativeTo(DeskUi.owner(parent));
        instance.setVisible(true);
        if (Store.profiles(null).isEmpty()) SwingUtilities.invokeLater(() -> {
            instance.status.setText("Add a PACS profile for each hospital or clinic you work with.");
            instance.editProfile(null);
        });
    }

    DeskPacs() {
        super("DICOM query (PACS)");
        setIconImages(DeskMain.icons());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(DeskUi.BG);
        JPanel top = DeskUi.col();
        top.setOpaque(true);
        top.setBackground(DeskUi.BG);
        top.setBorder(new EmptyBorder(14, 16, 6, 16));
        DeskUi.Card card = new DeskUi.Card(new BorderLayout(14, 0), DeskUi.CARD, 14);
        card.setBorder(new EmptyBorder(12, 14, 12, 14));
        card.add(new JLabel(DeskUi.icon("server", 30, DeskUi.ACCENT)), BorderLayout.WEST);
        JPanel cc = DeskUi.col();
        cc.add(profileName);
        cc.add(profileSub);
        card.add(cc, BorderLayout.CENTER);
        JPanel cb = DeskUi.row(6);
        cb.add(DeskUi.btn("Change", "chevron", e -> pickProfile((Component) e.getSource())));
        cb.add(DeskUi.btn("Profiles", "settings", e -> manageProfiles()));
        card.add(cb, BorderLayout.EAST);
        card.setAlignmentX(0);
        card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
        top.add(card);
        top.add(Box.createVerticalStrut(10));
        JPanel f = new JPanel(new GridLayout(2, 2, 8, 8));
        f.setOpaque(false);
        f.add(name); f.add(pid); f.add(date); f.add(modality);
        f.setAlignmentX(0);
        f.setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
        top.add(f);
        top.add(Box.createVerticalStrut(8));
        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        chips.setOpaque(false);
        String[] dl = {"Any date", "Today", "Yesterday", "Last 7 days", "Last 30 days"};
        for (int i = 0; i < dl.length; i++) { int k = i; chips.add(DeskUi.chip(dl[i], false, e -> date.setText(dateRange(k)))); }
        chips.add(Box.createHorizontalStrut(16));
        DeskUi.Btn s = DeskUi.primary("Search", "search", e -> search());
        chips.add(s);
        chips.setAlignmentX(0);
        top.add(chips);
        status.setBorder(new EmptyBorder(8, 2, 4, 0));
        status.setAlignmentX(0);
        top.add(status);
        root.add(top, BorderLayout.NORTH);
        for (JTextField t : new JTextField[]{name, pid, date, modality}) t.addActionListener(e -> search());
        list.setBackground(DeskUi.BG);
        list.setFixedCellHeight(74);
        list.setCellRenderer(new DeskLibrary.RowCell<Result>() {
            void fill(Result r) {
                set("server", (r.name.isEmpty() ? "(no name)" : r.name) + (r.id.isEmpty() ? "" : "   ID " + r.id),
                        Library.fmtDateLong(r.date) + "   " + r.mods + "   " + r.desc + (r.count.isEmpty() ? "" : "   " + r.count + " images") + "   ·   " + r.p.label(), DeskUi.SUB);
            }
        });
        list.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) { int i = list.locationToIndex(e.getPoint()); if (i >= 0 && e.getClickCount() == 2) confirmDownload(model.get(i)); }
        });
        list.addKeyListener(new KeyAdapter() { public void keyPressed(KeyEvent e) { if (e.getKeyCode() == KeyEvent.VK_ENTER && list.getSelectedValue() != null) confirmDownload(list.getSelectedValue()); } });
        JScrollPane sp = DeskUi.scroll(list);
        sp.setBorder(new EmptyBorder(0, 8, 8, 8));
        root.add(sp, BorderLayout.CENTER);
        setContentPane(root);
        root.registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_W, Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), JComponent.WHEN_IN_FOCUSED_WINDOW);
        setSize(820, 720);
        setMinimumSize(new Dimension(640, 520));
        updateProfileCard();
    }

    // ---------------- profiles ----------------
    List<Store.Profile> targets() {
        List<Store.Profile> all = Store.profiles(null), out = new ArrayList<>();
        String act = Store.activeProfile(null);
        for (Store.Profile p : all) if (Store.ALL.equals(act) || p.id.equals(act)) out.add(p);
        if (out.isEmpty() && !all.isEmpty()) out.add(all.get(0));
        return out;
    }

    void updateProfileCard() {
        List<Store.Profile> all = Store.profiles(null);
        String act = Store.activeProfile(null);
        if (all.isEmpty()) { profileName.setText("No PACS profile yet"); profileSub.setText("Click Profiles to add your first server"); return; }
        if (Store.ALL.equals(act)) {
            profileName.setText("All profiles");
            StringBuilder sb = new StringBuilder();
            for (Store.Profile p : all) { if (sb.length() > 0) sb.append(", "); sb.append(p.name); }
            profileSub.setText("Searches " + all.size() + " servers: " + sb);
            return;
        }
        Store.Profile p = Store.profile(null, act);
        if (p == null) p = all.get(0);
        profileName.setText(p.name);
        profileSub.setText((p.institution.isEmpty() ? "" : p.institution + "   ") + p.base());
    }

    void pickProfile(Component anchor) {
        List<Store.Profile> all = Store.profiles(null);
        if (all.isEmpty()) { editProfile(null); return; }
        JPopupMenu m = new JPopupMenu();
        for (Store.Profile p : all) m.add(DeskLibrary.item(p.label(), "server", e -> { Store.setActiveProfile(null, p.id); changed(); }));
        if (all.size() > 1) m.add(DeskLibrary.item("All profiles", "layers", e -> { Store.setActiveProfile(null, Store.ALL); changed(); }));
        m.addSeparator();
        m.add(DeskLibrary.item("Add profile…", "plus", e -> editProfile(null)));
        m.show(anchor, 0, anchor.getHeight());
    }

    void changed() { model.clear(); status.setText(" "); updateProfileCard(); }

    void manageProfiles() {
        List<Store.Profile> all = Store.profiles(null);
        String[] labels = new String[all.size() + 1], icons = new String[all.size() + 1];
        for (int i = 0; i < all.size(); i++) { labels[i] = all.get(i).label(); icons[i] = "server"; }
        labels[all.size()] = "Add profile";
        icons[all.size()] = "plus";
        int w = DeskUi.choose(this, "Manage profiles", all.isEmpty() ? null : "Click a profile to edit it", icons, labels);
        if (w >= 0) editProfile(w < all.size() ? all.get(w) : null);
    }

    void editProfile(Store.Profile existing) {
        Store.Profile p = existing == null ? new Store.Profile() : existing.copy();
        final String openedSecret = p.secret;
        JPanel l = DeskUi.col();
        JTextField nm = DeskUi.field("Profile name, e.g. City Hospital"), inst = DeskUi.field("Institution (optional)"),
                url = DeskUi.field("https://pacs.example.org/dicom-web"), user = DeskUi.field("Username"),
                issuer = DeskUi.field("https://login.hospital.org/realms/pacs"), client = DeskUi.field("Client ID from IT"),
                scope = DeskUi.field(OAuth.DEFAULT_SCOPE);
        JPasswordField secret = new JPasswordField();
        nm.setText(p.name); inst.setText(p.institution); url.setText(p.url); user.setText(p.user);
        secret.setText("oauth".equals(p.auth) ? "" : p.secret);
        issuer.setText(p.oauthIssuer); client.setText(p.oauthClient); scope.setText(p.oauthScope);
        JComboBox<String> auth = new JComboBox<>(AUTH_LABELS);
        auth.setSelectedIndex(Math.max(0, Arrays.asList(AUTH).indexOf(p.auth)));
        JLabel userL = lab("Username"), secretL = lab("Password"), issuerL = lab("Sign-in server (issuer)"), clientL = lab("Client ID"), scopeL = lab("Scopes (optional)");
        // What the stored sign-in belongs to: changing the sign-in server or client ID needs a new sign-in.
        final String[] signedFor = {"oauth".equals(p.auth) && !p.secret.isEmpty() ? p.oauthIssuer.trim() + "\n" + p.oauthClient.trim() : ""};
        JLabel signState = DeskUi.label(" ", 13, DeskUi.SUB);
        Runnable showSign = () -> {
            boolean in = !signedFor[0].isEmpty() && signedFor[0].equals(issuer.getText().trim() + "\n" + client.getText().trim());
            signState.setForeground(in ? DeskUi.GOOD : DeskUi.SUB);
            signState.setText(in ? "Signed in" + (p.user.isEmpty() ? "." : " as " + p.user + ".") : "Not signed in.");
        };
        DeskUi.Btn signIn = DeskUi.btn("Sign in…", "link", null), signOut = DeskUi.btn("Sign out", null, null);
        signIn.action = e -> {
            Store.Profile t = p.copy();
            t.auth = "oauth"; t.oauthIssuer = issuer.getText().trim(); t.oauthClient = client.getText().trim(); t.oauthScope = scope.getText().trim();
            signState.setForeground(DeskUi.SUB);
            signState.setText("Opening the hospital's sign-in page in your browser…");
            DeskActions.bg(() -> {
                OAuth.Loopback old = signingIn;
                if (old != null) old.close();
                try (OAuth.Loopback lb = new OAuth.Loopback()) {
                    signingIn = lb;
                    OAuth.Flow f = OAuth.begin(t, lb.redirect());
                    if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) throw new Exception("This computer can't open a browser from Insula.");
                    Desktop.getDesktop().browse(new java.net.URI(f.url));
                    DeskActions.ui(() -> signState.setText("Finish signing in in your browser. Waiting…"));
                    String who = OAuth.finish(f, lb.await(5 * 60000));
                    DeskActions.ui(() -> {
                        p.secret = t.secret; p.user = who;
                        p.oauthIssuer = t.oauthIssuer; p.oauthClient = t.oauthClient; p.oauthScope = t.oauthScope;
                        signedFor[0] = t.oauthIssuer + "\n" + t.oauthClient;
                        showSign.run();
                        if (t.secret.isEmpty()) { signState.setForeground(DeskUi.WARN); signState.setText("<html><div style='width:420px'>Signed in" + (who.isEmpty() ? "" : " as " + DeskUi.esc(who)) + ", but the server gave no refresh token, so you'll need to sign in again when this sign-in ends (often within an hour). Adding offline_access to the scopes usually fixes this.</div></html>"); }
                    });
                } catch (Exception ex) {
                    String m = ex.getMessage();
                    DeskActions.ui(() -> { if (!"Sign-in cancelled.".equals(m)) { signState.setForeground(DeskUi.WARN); signState.setText("<html><div style='width:420px'>" + DeskUi.esc(String.valueOf(m)) + "</div></html>"); } });
                } finally { if (signingIn != null && signingIn.closed) signingIn = null; }
            });
        };
        signOut.action = e -> { OAuth.signOut(p); signedFor[0] = ""; showSign.run(); };
        JPanel signRow = DeskUi.row(8);
        signRow.add(signIn); signRow.add(signOut);
        JLabel oauthHelp = DeskUi.label("<html><div style='width:440px'>You sign in on the hospital's own page in your browser, with its password and two-factor rules. "
                + "Ask IT to register Insula as a public (native) app with PKCE and the redirect address http://127.0.0.1 (any port), then give you the sign-in server and client ID.</div></html>", 12, DeskUi.SUB);
        Runnable applyAuth = () -> {
            String a = AUTH[auth.getSelectedIndex()];
            boolean o = a.equals("oauth");
            userL.setVisible(a.equals("basic")); user.setVisible(a.equals("basic"));
            secretL.setVisible(a.equals("basic") || a.equals("bearer")); secret.setVisible(a.equals("basic") || a.equals("bearer"));
            secretL.setText(a.equals("bearer") ? "Access token" : "Password");
            for (JComponent c : new JComponent[]{issuerL, issuer, clientL, client, scopeL, scope, signRow, signState, oauthHelp}) c.setVisible(o);
            SwingUtilities.invokeLater(() -> { Window w = SwingUtilities.getWindowAncestor(l); if (w != null) w.pack(); });
        };
        auth.addActionListener(e -> applyAuth.run());
        DocumentAdapter.on(issuer, showSign); DocumentAdapter.on(client, showSign);

        // Hospital certificates
        JLabel caInfo = DeskUi.label(" ", 12.5f, DeskUi.SUB), keyInfo = DeskUi.label(" ", 12.5f, DeskUi.SUB);
        Runnable showCerts = () -> {
            caInfo.setText(p.tlsCa.isEmpty() ? "CA certificate: none (the computer's usual authorities only)" : "<html><div style='width:440px'>CA certificate: " + DeskUi.esc(Tls.describeCa(p)) + "</div></html>");
            keyInfo.setText(p.tlsKey.isEmpty() ? "Client certificate: none" : "<html><div style='width:440px'>Client certificate: " + DeskUi.esc(Tls.describeKey(p)) + "</div></html>");
        };
        JPanel caRow = DeskUi.row(8), keyRow = DeskUi.row(8);
        caRow.add(DeskUi.btn("Add CA certificate…", "plus", e -> {
            File[] fs = DeskActions.openFiles(this, "Hospital CA certificate (.pem, .crt, .cer)", false);
            if (fs.length == 0) return;
            try {
                if (fs[0].length() > 1 << 20) throw new Exception("This file is too large to be a certificate.");
                p.tlsCa = Tls.pem(Tls.certs(Library.readFile(fs[0])));
                showCerts.run();
            } catch (Exception ex) { DeskUi.info(this, "CA certificate", String.valueOf(ex.getMessage())); }
        }));
        caRow.add(DeskUi.btn("Remove", null, e -> { p.tlsCa = ""; showCerts.run(); }));
        keyRow.add(DeskUi.btn("Add client certificate…", "plus", e -> {
            File[] fs = DeskActions.openFiles(this, "Client certificate with key (.p12, .pfx)", false);
            if (fs.length == 0) return;
            try {
                if (fs[0].length() > 1 << 20) throw new Exception("This file is too large to be a client certificate.");
                byte[] d = Library.readFile(fs[0]);
                JPasswordField pw = new JPasswordField();
                JPanel b = DeskUi.col();
                b.add(DeskUi.label("Password for " + fs[0].getName(), 13, DeskUi.SUB));
                b.add(pw);
                pw.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
                if (DeskUi.dialog(this, "Client certificate", b, "OK", "Cancel") != 0) return;
                String pass = new String(pw.getPassword());
                Tls.keyStore(d, pass);
                p.tlsKey = B64.encode(d); p.tlsPass = pass;
                showCerts.run();
            } catch (Exception ex) { DeskUi.info(this, "Client certificate", String.valueOf(ex.getMessage())); }
        }));
        keyRow.add(DeskUi.btn("Remove", null, e -> { p.tlsKey = ""; p.tlsPass = ""; showCerts.run(); }));

        l.add(lab("Name")); l.add(nm);
        l.add(lab("Institution")); l.add(inst);
        l.add(lab("DICOMweb address")); l.add(url);
        l.add(DeskUi.label("<html><div style='width:440px'>DICOMweb root, e.g. https://host/dicom-web (Orthanc: http://host:8042/dicom-web).<br>Classic DICOM: dicom://PACS_AE@host:port, e.g. dicom://ORTHANC@192.168.1.10:4242, or dicoms:// for DICOM over TLS (port 2762 if none is given). Our AE title is INSULA (change: ?calling=MYAE). If the PACS lacks C-GET, add &amp;retrieve=move&amp;rxport=11112 and register this computer on the PACS.</div></html>", 12, DeskUi.SUB));
        l.add(lab("Sign-in")); l.add(auth);
        l.add(userL); l.add(user);
        l.add(secretL); l.add(secret);
        l.add(issuerL); l.add(issuer);
        l.add(clientL); l.add(client);
        l.add(scopeL); l.add(scope);
        l.add(oauthHelp);
        l.add(Box.createVerticalStrut(6));
        l.add(signRow); l.add(signState);
        l.add(DeskUi.label("Passwords, tokens and keys are encrypted with a key stored only on this computer.", 12, DeskUi.SUB));
        l.add(lab("Hospital certificates (optional)"));
        l.add(DeskUi.label("<html><div style='width:440px'>For https:// and dicoms:// servers whose certificates come from the hospital's own authority, or that ask for a client certificate. IT can give you both.</div></html>", 12, DeskUi.SUB));
        l.add(caInfo); l.add(caRow); l.add(keyInfo); l.add(keyRow);
        JLabel testResult = DeskUi.label(" ", 13, DeskUi.SUB);
        DeskUi.Btn test = DeskUi.btn("Test connection", "link", e -> {
            Store.Profile t = p.copy();
            t.url = url.getText().trim(); t.auth = AUTH[auth.getSelectedIndex()];
            if (!t.auth.equals("oauth")) { t.user = user.getText().trim(); t.secret = new String(secret.getPassword()); }
            t.oauthIssuer = issuer.getText().trim(); t.oauthClient = client.getText().trim(); t.oauthScope = scope.getText().trim();
            testResult.setForeground(DeskUi.SUB);
            testResult.setText("Connecting… this can take up to a minute if the DICOMweb path has to be found.");
            DeskActions.bg(() -> {
                String[] r = DicomWeb.probe(t);
                boolean ok = r[0] != null && !r[1].contains("refused");
                DeskActions.ui(() -> {
                    if (r[0] != null && !r[0].equals(t.base())) url.setText(r[0]);
                    testResult.setForeground(ok ? DeskUi.GOOD : DeskUi.WARN);
                    testResult.setText("<html><div style='width:420px'>" + DeskUi.esc(r[1]) + "</div></html>");
                });
            });
        });
        JPanel tw = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 8));
        tw.setOpaque(false);
        tw.add(test);
        l.add(tw);
        l.add(testResult);
        for (Component c : l.getComponents()) { ((JComponent) c).setAlignmentX(0); if (c instanceof JTextField || c instanceof JComboBox) ((JComponent) c).setMaximumSize(new Dimension(Integer.MAX_VALUE, 36)); }
        showSign.run();
        showCerts.run();
        applyAuth.run();
        JScrollPane body = DeskUi.scroll(l);
        body.setBorder(null);
        body.getVerticalScrollBar().setUnitIncrement(16);
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        int maxH = Math.max(420, Math.min(700, screen.height - 220));
        l.setPreferredSize(null);
        body.setPreferredSize(new Dimension(500, Math.min(maxH, l.getPreferredSize().height + 8)));
        try {
            while (true) {
                int w = existing == null ? DeskUi.dialog(this, "New PACS profile", body, "Save", "Cancel") : DeskUi.dialog(this, "Edit profile", body, "Save", "Delete", "Cancel");
                if (w == 1 && existing != null) {
                    if (DeskUi.confirm(this, "Delete profile", "Delete the profile “" + existing.name + "”? Downloaded studies stay in your library.", "Delete")) {
                        List<Store.Profile> all = Store.profiles(null);
                        all.removeIf(x -> x.id.equals(existing.id));
                        Store.saveProfiles(null, all);
                        OAuth.signOut(existing);
                        updateProfileCard();
                    }
                    return;
                }
                if (w != 0) return;
                String u = url.getText().trim();
                String a = AUTH[auth.getSelectedIndex()];
                if (nm.getText().trim().isEmpty()) { DeskUi.info(this, "Name needed", "Give this profile a name."); continue; }
                if (!u.startsWith("http://") && !u.startsWith("https://") && !DimseLink.isAddress(u)) { DeskUi.info(this, "Address", "Start the address with https:// (or http:// on a local network), or dicom://AE@host:port (dicoms:// for TLS) for classic DICOM."); continue; }
                if (a.equals("oauth") && (issuer.getText().trim().isEmpty() || client.getText().trim().isEmpty())) { DeskUi.info(this, "Hospital sign-in", "Enter the sign-in server and client ID that the hospital's IT team gave you."); continue; }
                p.name = nm.getText().trim();
                p.institution = inst.getText().trim();
                p.url = u;
                p.auth = a;
                p.oauthIssuer = issuer.getText().trim(); p.oauthClient = client.getText().trim(); p.oauthScope = scope.getText().trim();
                if (a.equals("oauth")) {
                    if (!signedFor[0].equals(p.oauthIssuer + "\n" + p.oauthClient)) { p.secret = ""; p.user = ""; }
                    else p.secret = OAuth.tokenToSave(p, openedSecret);
                } else {
                    p.user = a.equals("basic") ? user.getText().trim() : "";
                    p.secret = a.equals("none") ? "" : new String(secret.getPassword());
                }
                List<Store.Profile> all = Store.profiles(null);
                boolean found = false;
                for (int i = 0; i < all.size(); i++) if (all.get(i).id.equals(p.id)) { all.set(i, p); found = true; }
                if (!found) all.add(p);
                boolean secure = Store.saveProfiles(null, all);
                if (!found) Store.setActiveProfile(null, p.id);
                updateProfileCard();
                if (!secure) DeskUi.toast(this, "The password or key couldn't be encrypted, so it's kept only until you close the app.");
                else if (a.equals("oauth") && p.secret.isEmpty() && !OAuth.signedIn(p)) DeskUi.toast(this, "Saved " + p.name + ". Sign in from the profile before searching.");
                else if (u.startsWith("http://")) DeskUi.toast(this, "Saved. " + Notices.HTTP.brief);
                else if (u.toLowerCase(Locale.ROOT).startsWith("dicom://")) DeskUi.toast(this, "Saved " + p.name + ". Classic DICOM without TLS isn't encrypted; use it only on the hospital network.");
                else DeskUi.toast(this, "Saved " + p.name + ".");
                return;
            }
        } finally {
            OAuth.Loopback lb = signingIn;
            if (lb != null) lb.close();
        }
    }

    /** Runs r whenever the field's text changes. */
    static final class DocumentAdapter implements javax.swing.event.DocumentListener {
        final Runnable r;
        DocumentAdapter(Runnable r) { this.r = r; }
        static void on(JTextField f, Runnable r) { f.getDocument().addDocumentListener(new DocumentAdapter(r)); }
        public void insertUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
        public void removeUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
        public void changedUpdate(javax.swing.event.DocumentEvent e) { r.run(); }
    }

    static JLabel lab(String s) {
        JLabel t = DeskUi.label(s, 13, DeskUi.ACCENT);
        t.setBorder(new EmptyBorder(10, 0, 3, 0));
        return t;
    }

    static String dateRange(int k) {
        if (k == 0) return "";
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.ROOT);
        Calendar c = Calendar.getInstance();
        String today = f.format(c.getTime());
        if (k == 1) return today;
        if (k == 2) { c.add(Calendar.DAY_OF_YEAR, -1); return f.format(c.getTime()); }
        c.add(Calendar.DAY_OF_YEAR, k == 3 ? -6 : -29);
        return f.format(c.getTime()) + "-" + today;
    }

    // ---------------- search and download ----------------
    void search() {
        List<Store.Profile> ts = targets();
        if (ts.isEmpty()) { editProfile(null); return; }
        StringBuilder q = new StringBuilder();
        String nm = name.getText().trim();
        if (!nm.isEmpty()) q.append("&PatientName=").append(DicomWeb.enc(nm.contains("*") ? nm : nm + "*"));
        String id = pid.getText().trim();
        if (!id.isEmpty()) q.append("&PatientID=").append(DicomWeb.enc(id));
        String dt = date.getText().trim();
        if (!dt.isEmpty()) q.append("&StudyDate=").append(DicomWeb.enc(dt));
        String mo = modality.getText().trim().toUpperCase(Locale.ROOT);
        if (!mo.isEmpty()) q.append("&ModalitiesInStudy=").append(DicomWeb.enc(mo));
        String filters = q.toString();
        String query = "/studies?limit=100&includefield=00081030&includefield=00080061&includefield=00201206&includefield=00201208" + filters + (nm.isEmpty() ? "" : "&fuzzymatching=true");
        String plain = "/studies?limit=100" + filters;
        status.setForeground(DeskUi.SUB);
        status.setText(ts.size() == 1 ? "Searching " + ts.get(0).name + "…" : "Searching " + ts.size() + " servers…");
        DeskActions.bg(() -> {
            List<Result> res = new ArrayList<>();
            StringBuilder errs = new StringBuilder();
            boolean more = false;
            for (Store.Profile p : ts) {
                int before = res.size();
                try {
                    if (DimseLink.is(p)) {
                        for (DimseLink.Hit h : DimseLink.search(p, nm, id, dt, mo, 100)) {
                            Result r = new Result();
                            r.p = p; r.uid = h.uid; r.name = h.name; r.id = h.id; r.date = h.date; r.mods = h.mods; r.desc = h.desc; r.count = h.count;
                            res.add(r);
                        }
                        more |= res.size() - before >= 100;
                        continue;
                    }
                    byte[] d;
                    try { d = DicomWeb.json(p, p.base() + query); }
                    catch (DicomWeb.HttpErr e) { if (e.code == 400) d = DicomWeb.json(p, p.base() + plain); else throw e; }
                    JSONArray a = d.length == 0 ? new JSONArray() : new JSONArray(new String(d, "UTF-8"));
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject o = a.getJSONObject(i);
                        Result r = new Result();
                        r.p = p; r.uid = DicomWeb.jv(o, "0020000D"); r.name = DicomWeb.jv(o, "00100010"); r.id = DicomWeb.jv(o, "00100020");
                        r.date = DicomWeb.jv(o, "00080020"); r.mods = DicomWeb.jv(o, "00080061"); r.desc = DicomWeb.jv(o, "00081030"); r.count = DicomWeb.jv(o, "00201208");
                        res.add(r);
                    }
                    more |= res.size() - before >= 100;
                } catch (Exception e) {
                    if (errs.length() > 0) errs.append("  ");
                    errs.append(p.name).append(": ").append(e.getMessage());
                }
            }
            res.sort((a, b) -> b.date.compareTo(a.date));
            String cut = more ? " Only the first 100 per server are listed: add a name, ID, or date to see the rest." : "";
            DeskActions.ui(() -> {
                model.clear();
                for (Result r : res) model.addElement(r);
                String s = res.size() + " stud" + (res.size() == 1 ? "y" : "ies") + " found" + (res.isEmpty() ? "." : ". Double-click one to download." + cut);
                status.setText(errs.length() > 0 ? "<html>" + DeskUi.esc(s) + "<br>" + DeskUi.esc(errs.toString()) + "</html>" : s);
                status.setForeground(errs.length() > 0 && res.isEmpty() ? DeskUi.WARN : DeskUi.SUB);
            });
        });
    }

    void confirmDownload(Result r) {
        if (DeskUi.confirm(this, "Download study?", (r.name.isEmpty() ? "(no name)" : r.name) + "\n" + Library.fmtDateLong(r.date) + "   " + r.mods + "\n" + r.desc + "\n\nFrom " + r.p.label(), "Download"))
            download(r);
    }

    void download(Result r) {
        download(this, r.p, r.uid, r.name.isEmpty() ? r.uid : r.name);
    }

    /** Downloads a study from a profile (also used by Retry on the Transfers page). */
    static void download(Component parent, Store.Profile prof, String uid, String label) {
        Downloader dl = new Downloader(prof, uid);
        DeskUi.Busy pd = new DeskUi.Busy(parent, "Listing series…").cancellable(() -> dl.cancel = true).pausable(on -> dl.paused = on);
        pd.setVisible(true);
        long t0 = System.currentTimeMillis();
        DeskActions.bg(() -> {
            String err = dl.run((done, total, bytes) -> {
                pd.sDone = done; pd.sTotal = total; pd.sBytes = bytes; pd.sUnit = "images";
                if (total > 0) pd.setMessage("Downloading from " + prof.name + ": " + Library.fmtSize(bytes), done * 100 / total);
                else pd.setMessage("Downloading from " + prof.name + ": " + done + " images, " + Library.fmtSize(bytes));
            });
            int[] st = dl.stats;
            if (st[0] + st[2] > 0) Store.setSource(null, uid, prof.label());
            long secs = Math.max(1, (System.currentTimeMillis() - t0) / 1000);
            String speed = Library.fmtSize(dl.bytes.get()) + " in " + secs + " s";
            boolean ok = err == null && !dl.cancel;
            Store.log(null, "server", "Download from " + prof.name + ": " + label,
                    (err != null ? "Stopped: " + err + ". " : dl.cancel ? "Cancelled. " : "") + st[0] + " images saved" + (st[2] > 0 ? ", " + st[2] + " already in library" : "") + ", " + speed,
                    ok, Store.retryDownload(prof.id, uid, label));
            DeskActions.ui(() -> {
                pd.close();
                if (DeskLibrary.instance != null) DeskLibrary.instance.refresh();
                if (err != null) DeskUi.info(parent, "Download stopped", err + " (" + st[0] + " images saved). Retry it from Transfers.");
                else DeskUi.toast(parent, (dl.cancel ? "Cancelled. " : "") + st[0] + " images downloaded" + (st[2] > 0 ? ", " + st[2] + " already in library" : "") + " (" + speed + ").");
            });
        });
    }
}
