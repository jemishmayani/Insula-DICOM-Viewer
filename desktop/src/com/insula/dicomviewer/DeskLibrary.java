/*
 * Insula DICOM Viewer
 * Copyright (C) 2026 Jemish Mayani
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Licensed under the GNU GPL v3 or later, with an additional permission for JJ2000. See LICENSE and NOTICE.
 */
package com.insula.dicomviewer;

import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;

import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** The main window: the study library with albums and the transfer log, imports, and links to everything else. */
final class DeskLibrary extends JFrame {
    static final String[] SORTS = {"Newest first", "Oldest first", "Patient name", "Modality", "Size"};
    static final String[] PAGES = {"Studies", "Albums", "Transfers"};
    static final String[] PAGE_ICONS = {"layers", "album", "download"};
    static DeskLibrary instance;

    final JTextField search = DeskUi.field("Search names, IDs, descriptions, dates");
    final DefaultListModel<Library.Study> studyModel = new DefaultListModel<>();
    final JList<Library.Study> studyList = new JList<>(studyModel);
    final DefaultListModel<String> albumModel = new DefaultListModel<>();
    final JList<String> albumList = new JList<>(albumModel);
    final DefaultListModel<Store.Transfer> transferModel = new DefaultListModel<>();
    final JList<Store.Transfer> transferList = new JList<>(transferModel);
    final CardLayout pages = new CardLayout(), studyCards = new CardLayout(), albumCards = new CardLayout(), transferCards = new CardLayout();
    final JPanel pageHost = new JPanel(pages), studyHost = new JPanel(studyCards), albumHost = new JPanel(albumCards), transferHost = new JPanel(transferCards);
    final NavItem[] nav = new NavItem[3];
    final JComboBox<String> sortBox = new JComboBox<>(SORTS);
    final JComboBox<String> periodBox = new JComboBox<>(Library.PERIODS), modBox = new JComboBox<>(new String[]{"All modalities"});
    final JLabel status = DeskUi.label("", 13, DeskUi.SUB);
    DeskUi.Btn albumChip;
    final Empty studyEmpty = new Empty();
    String albumFilter;
    int page;

    DeskLibrary() {
        super("Insula DICOM Viewer");
        instance = this;
        setIconImages(DeskMain.icons());
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(DeskUi.BG);
        root.add(topBar(), BorderLayout.NORTH);
        root.add(sideBar(), BorderLayout.WEST);
        pageHost.setBackground(DeskUi.BG);
        pageHost.add(studiesPage(), PAGES[0]);
        pageHost.add(albumsPage(), PAGES[1]);
        pageHost.add(transfersPage(), PAGES[2]);
        root.add(pageHost, BorderLayout.CENTER);
        setContentPane(root);
        setJMenuBar(menuBar());
        installDrop(root);
        setMinimumSize(new Dimension(760, 520));
        Rectangle b = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(1280, b.width - 80), Math.min(840, b.height - 60));
        setLocationRelativeTo(null);
        setPage(0);
        refresh();
    }

    // ---------------- layout ----------------
    JComponent topBar() {
        JPanel bar = new JPanel(new BorderLayout(14, 0));
        bar.setBackground(DeskUi.BAR);
        bar.setBorder(new EmptyBorder(10, 16, 10, 12));
        JPanel left = DeskUi.row(10);
        JLabel logo = new JLabel(new ImageIcon(DeskMain.logo(30)));
        left.add(logo);
        left.add(DeskUi.title("Insula", 18));
        bar.add(left, BorderLayout.WEST);
        JPanel mid = new JPanel(new GridBagLayout());
        mid.setOpaque(false);
        search.setPreferredSize(new Dimension(420, 34));
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { onSearch(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { onSearch(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { onSearch(); }
        });
        search.addKeyListener(new KeyAdapter() {
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ESCAPE) search.setText("");
                if (e.getKeyCode() == KeyEvent.VK_DOWN || e.getKeyCode() == KeyEvent.VK_ENTER) { studyList.requestFocusInWindow(); if (studyList.getSelectedIndex() < 0 && studyModel.size() > 0) studyList.setSelectedIndex(0); }
            }
        });
        mid.add(search);
        bar.add(mid, BorderLayout.CENTER);
        JPanel right = DeskUi.row(6);
        right.add(DeskUi.primary("Import", "import", e -> importMenu((Component) e.getSource())).tip("Import files, a folder, a ZIP, or a CD (Ctrl+O)"));
        right.add(DeskUi.btn("PACS", "server", e -> DeskPacs.open(this)).tip("Search and download from a hospital PACS"));
        right.add(DeskUi.ghost("settings", "Settings", e -> DeskSettings.open(this)));
        right.add(DeskUi.ghost("book", "Guide to every tool (F1)", e -> DeskGuide.open(this)));
        right.add(DeskUi.ghost("info", "About Insula", e -> DeskAbout.open(this)));
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    final class NavItem extends JComponent {
        final int idx;
        String count = "";
        int running;
        boolean hover;
        NavItem(int idx) {
            this.idx = idx;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { hover = true; repaint(); }
                public void mouseExited(MouseEvent e) { hover = false; repaint(); }
                public void mousePressed(MouseEvent e) { if (idx == 0 && page == 0 && albumFilter != null) { albumFilter = null; refresh(); } setPage(idx); }
            });
        }
        public Dimension getPreferredSize() { return new Dimension(196, 42); }
        public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, 42); }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            boolean on = page == idx;
            DeskUi.navFill(g, 8, 2, getWidth() - 16, getHeight() - 4, on, hover);
            new DeskIcons(PAGE_ICONS[idx], 20, on ? DeskUi.VALUE : DeskUi.SUB).paintIcon(this, g, 22, (getHeight() - 20) / 2);
            g.setFont(DeskUi.font(14f, on ? Font.BOLD : Font.PLAIN));
            g.setColor(on ? DeskUi.TEXT : DeskUi.SUB);
            FontMetrics fm = g.getFontMetrics();
            int ty = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            g.drawString(PAGES[idx], 54, ty);
            g.setFont(DeskUi.font(12.5f, running > 0 ? Font.BOLD : Font.PLAIN));
            String c = running > 0 ? running + " ▶" : count;
            int cw = g.getFontMetrics().stringWidth(c);
            if (running > 0) {
                g.setColor(DeskUi.BTN_ON);
                g.fill(new RoundRectangle2D.Float(getWidth() - 30 - cw, getHeight() / 2f - 10, cw + 16, 20, 20, 20));
                g.setColor(Color.WHITE);
                g.drawString(c, getWidth() - 22 - cw, ty);
            } else {
                g.setColor(DeskUi.SUB);
                g.drawString(c, getWidth() - 22 - cw, ty);
            }
            g.dispose();
        }
    }

    JComponent sideBar() {
        JPanel s = DeskUi.col();
        s.setOpaque(true);
        s.setBackground(DeskUi.BAR);
        s.setBorder(new EmptyBorder(10, 0, 10, 0));
        for (int i = 0; i < 3; i++) { nav[i] = new NavItem(i); s.add(nav[i]); }
        s.add(Box.createVerticalGlue());
        JLabel hint = new JLabel("<html><div style='width:150px'>Drop files, folders, or ZIPs anywhere in this window to import them.</div></html>");
        hint.setFont(DeskUi.font(12f, Font.PLAIN));
        hint.setForeground(DeskUi.SUB);
        hint.setBorder(new EmptyBorder(0, 20, 6, 10));
        s.add(hint);
        JPanel w = new JPanel(new BorderLayout());
        w.setBackground(DeskUi.BAR);
        w.add(s);
        w.setPreferredSize(new Dimension(212, 10));
        return w;
    }

    JComponent pageHeader(JComponent left, JComponent right) {
        JPanel h = new JPanel(new BorderLayout(12, 0));
        h.setOpaque(false);
        h.setBorder(new EmptyBorder(14, 20, 8, 20));
        if (left != null) h.add(left, BorderLayout.CENTER);
        if (right != null) h.add(right, BorderLayout.EAST);
        return h;
    }

    JComponent studiesPage() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(DeskUi.BG);
        JPanel left = DeskUi.row(10);
        sortBox.setSelectedIndex(DeskActions.prefs().getInt("sort", 0));
        sortBox.setPreferredSize(new Dimension(150, 32));
        sortBox.addActionListener(e -> { DeskActions.prefs().edit().putInt("sort", sortBox.getSelectedIndex()).apply(); refresh(); });
        left.add(DeskUi.label("Sort", 13.5f, DeskUi.SUB));
        left.add(sortBox);
        periodBox.setPreferredSize(new Dimension(140, 32));
        periodBox.addActionListener(e -> refresh());
        modBox.setPreferredSize(new Dimension(130, 32));
        modBox.addActionListener(e -> refresh());
        modBox.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) { fillModalities(); }
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) { }
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
        });
        left.add(DeskUi.label("Show", 13.5f, DeskUi.SUB));
        left.add(periodBox);
        left.add(modBox);
        albumChip = DeskUi.btn("", "close", e -> { albumFilter = null; refresh(); });
        albumChip.tip("Show all studies");
        left.add(albumChip);
        p.add(pageHeader(left, status), BorderLayout.NORTH);
        studyList.setCellRenderer(new StudyCell());
        studyList.setBackground(DeskUi.BG);
        studyList.setFixedCellHeight(128);
        studyList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        studyList.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                int i = studyList.locationToIndex(e.getPoint());
                if (i >= 0 && e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) openStudy(studyModel.get(i));
            }
            public void mousePressed(MouseEvent e) { popup(e); }
            public void mouseReleased(MouseEvent e) { popup(e); }
            void popup(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int i = studyList.locationToIndex(e.getPoint());
                if (i < 0) return;
                if (!studyList.isSelectedIndex(i)) studyList.setSelectedIndex(i);
                studyMenu().show(studyList, e.getX(), e.getY());
            }
        });
        studyList.addKeyListener(new KeyAdapter() {
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER && studyList.getSelectedValue() != null) openStudy(studyList.getSelectedValue());
                if (e.getKeyCode() == KeyEvent.VK_DELETE || e.getKeyCode() == KeyEvent.VK_BACK_SPACE && (e.isMetaDown())) deleteSelected();
                if (e.getKeyCode() == KeyEvent.VK_CONTEXT_MENU && studyList.getSelectedIndex() >= 0) {
                    Rectangle r = studyList.getCellBounds(studyList.getSelectedIndex(), studyList.getSelectedIndex());
                    studyMenu().show(studyList, r.x + 40, r.y + 40);
                }
            }
        });
        JScrollPane sp = DeskUi.scroll(studyList);
        sp.setBorder(new EmptyBorder(0, 10, 10, 10));
        studyHost.setBackground(DeskUi.BG);
        studyHost.add(sp, "list");
        studyHost.add(studyEmpty, "empty");
        p.add(studyHost, BorderLayout.CENTER);
        return p;
    }

    JComponent albumsPage() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(DeskUi.BG);
        p.add(pageHeader(DeskUi.label("Collections you make: teaching files, a patient's follow-ups, cases to review. A study can be in several albums.", 13.5f, DeskUi.SUB),
                DeskUi.btn("New album", "plus", e -> newAlbum(null))), BorderLayout.NORTH);
        albumList.setCellRenderer(new RowCell<String>() {
            void fill(String n) {
                List<String> l = Store.albums(null).get(n);
                int c = l == null ? 0 : l.size();
                set("album", n, c + " stud" + (c == 1 ? "y" : "ies") + "   ·   double-click to open, right-click for options", DeskUi.SUB);
            }
        });
        albumList.setBackground(DeskUi.BG);
        albumList.setFixedCellHeight(68);
        albumList.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                int i = albumList.locationToIndex(e.getPoint());
                if (i >= 0 && e.getClickCount() == 2) openAlbum(albumModel.get(i));
            }
            public void mousePressed(MouseEvent e) { pop(e); }
            public void mouseReleased(MouseEvent e) { pop(e); }
            void pop(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                int i = albumList.locationToIndex(e.getPoint());
                if (i < 0) return;
                albumList.setSelectedIndex(i);
                albumMenu(albumModel.get(i)).show(albumList, e.getX(), e.getY());
            }
        });
        albumList.addKeyListener(new KeyAdapter() {
            public void keyPressed(KeyEvent e) { if (e.getKeyCode() == KeyEvent.VK_ENTER && albumList.getSelectedValue() != null) openAlbum(albumList.getSelectedValue()); }
        });
        albumHost.setBackground(DeskUi.BG);
        JScrollPane sp = DeskUi.scroll(albumList);
        sp.setBorder(new EmptyBorder(0, 10, 10, 10));
        albumHost.add(sp, "list");
        Empty e = new Empty();
        e.set("album", "No albums yet", "Albums keep related studies together, such as teaching cases or one patient's follow-ups. Right-click a study and choose Add to album.", false);
        albumHost.add(e, "empty");
        p.add(albumHost, BorderLayout.CENTER);
        return p;
    }

    JComponent transfersPage() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(DeskUi.BG);
        JPanel north = DeskUi.col();
        JPanel tools = DeskUi.row(8);
        transferFilter.setPreferredSize(new Dimension(220, 32));
        transferFilter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { refresh(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { refresh(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { refresh(); }
        });
        failedOnly.setOpaque(false);
        failedOnly.setForeground(DeskUi.TEXT);
        failedOnly.addActionListener(e -> refresh());
        tools.add(transferFilter);
        tools.add(failedOnly);
        tools.add(DeskUi.btn("Clear log", "trash", e -> { Store.clearTransfers(null); refresh(); }));
        JComponent head = pageHeader(DeskUi.label("Imports, PACS downloads and sends, and exports: what's running now, and a log with any errors. Failed ones can be retried.", 13.5f, DeskUi.SUB), tools);
        head.setAlignmentX(0);
        north.add(head);
        running.setAlignmentX(0);
        running.setBorder(new EmptyBorder(0, 14, 6, 14));
        north.add(running);
        p.add(north, BorderLayout.NORTH);
        DeskUi.Busy.WATCHERS.add(() -> runningTimer.restart());
        runningTimer.setRepeats(false);
        transferList.setCellRenderer(new RowCell<Store.Transfer>() {
            void fill(Store.Transfer t) { set(t.kind, t.title, t.detail + "   ·   " + when(t.time) + (!t.ok && !t.retry.isEmpty() ? "   ·   Double-click to retry" : ""), t.ok ? DeskUi.SUB : DeskUi.WARN); }
        });
        transferList.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                int i = transferList.locationToIndex(e.getPoint());
                if (i < 0) return;
                Store.Transfer t = transferModel.get(i);
                if (t.ok || t.retry.isEmpty()) return;
                if (e.getClickCount() == 2 || SwingUtilities.isRightMouseButton(e)) {
                    if (SwingUtilities.isRightMouseButton(e)) {
                        JPopupMenu m = new JPopupMenu();
                        m.add(item("Retry", "reset", x -> DeskActions.retry(DeskLibrary.this, t)));
                        m.show(transferList, e.getX(), e.getY());
                    } else DeskActions.retry(DeskLibrary.this, t);
                }
            }
        });
        transferList.setBackground(DeskUi.BG);
        transferList.setFixedCellHeight(64);
        transferHost.setBackground(DeskUi.BG);
        JScrollPane sp = DeskUi.scroll(transferList);
        sp.setBorder(new EmptyBorder(0, 10, 10, 10));
        transferHost.add(sp, "list");
        Empty e = new Empty();
        e.set("download", "Nothing transferred yet", "Imports, PACS downloads, and exports appear here with their size, speed, and any problems.", false);
        transferHost.add(e, "empty");
        p.add(transferHost, BorderLayout.CENTER);
        return p;
    }

    final JPanel running = DeskUi.col();
    final JTextField transferFilter = DeskUi.field("Filter the log");
    final JCheckBox failedOnly = new JCheckBox("Problems only");
    final javax.swing.Timer runningTimer = new javax.swing.Timer(150, e -> updateRunning());
    final Map<DeskUi.Busy, RunRow> runRows = new java.util.LinkedHashMap<>();

    /** Opens the Transfers page (from a progress window's Transfers button). */
    void showTransfers() {
        setPage(2);
        if (getExtendedState() == ICONIFIED) setExtendedState(NORMAL);
        toFront();
        updateRunning();
    }

    /** The tasks running now, at the top of the Transfers page, each with Show and Cancel. */
    void updateRunning() {
        List<DeskUi.Busy> act = new ArrayList<>(DeskUi.Busy.ACTIVE);
        boolean changed = act.size() != runRows.size() || !runRows.keySet().containsAll(act);
        if (changed) {
            running.removeAll();
            runRows.clear();
            if (!act.isEmpty()) {
                JLabel h = DeskUi.heading("Running now");
                running.add(h);
                for (DeskUi.Busy b : act) { RunRow r = new RunRow(b); r.setAlignmentX(0); runRows.put(b, r); running.add(r); running.add(Box.createVerticalStrut(6)); }
                JLabel h2 = DeskUi.heading("Log");
                running.add(h2);
            }
            running.revalidate();
            running.repaint();
        }
        for (RunRow r : runRows.values()) r.update();
        nav[2].running = act.size();
        nav[2].repaint();
    }

    static final class RunRow extends DeskUi.Card {
        final DeskUi.Busy b;
        final JLabel title = DeskUi.label("", 14, DeskUi.TEXT), sub = DeskUi.label("", 12.5f, DeskUi.SUB);
        final JProgressBar bar = new JProgressBar(0, 100);
        DeskUi.Btn pauseBtn;
        RunRow(DeskUi.Busy b) {
            super(new BorderLayout(14, 6), DeskUi.CARD, 14);
            this.b = b;
            setBorder(new EmptyBorder(12, 16, 12, 12));
            JPanel c = DeskUi.col();
            title.setAlignmentX(0); sub.setAlignmentX(0); bar.setAlignmentX(0);
            c.add(title);
            c.add(Box.createVerticalStrut(6));
            bar.setPreferredSize(new Dimension(300, 6));
            bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 6));
            c.add(bar);
            c.add(Box.createVerticalStrut(4));
            c.add(sub);
            add(c, BorderLayout.CENTER);
            JPanel btns = DeskUi.row(6);
            btns.add(DeskUi.btn("Show", null, e -> b.restore()));
            if (b.onPause != null) { pauseBtn = DeskUi.btn(b.paused ? "Resume" : "Pause", null, e -> b.setPaused(!b.paused)); btns.add(pauseBtn); }
            if (b.onCancel != null) btns.add(DeskUi.btn("Cancel", null, e -> b.cancel()));
            JPanel w = new JPanel(new GridBagLayout());
            w.setOpaque(false);
            w.add(btns);
            add(w, BorderLayout.EAST);
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 96));
        }
        void update() {
            title.setText(b.text.isEmpty() ? "Working…" : b.text);
            if (b.percent >= 0) { bar.setIndeterminate(false); bar.setValue(b.percent); } else bar.setIndeterminate(true);
            sub.setText((b.percent >= 0 ? b.percent + "% done · " : "") + "running for " + b.elapsed() + (b.cancelled ? " · stopping" : b.paused ? " · paused" : b.minimized ? " · in the background" : ""));
            if (pauseBtn != null && !pauseBtn.text.equals(b.paused ? "Resume" : "Pause")) { pauseBtn.text = b.paused ? "Resume" : "Pause"; pauseBtn.revalidate(); pauseBtn.repaint(); }
        }
    }

    JMenuBar menuBar() {
        JMenuBar mb = new JMenuBar();
        mb.setBackground(DeskUi.BAR);
        mb.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, DeskUi.LINE));
        int mod = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenu f = menu("File");
        f.add(item("Import files…", KeyStroke.getKeyStroke(KeyEvent.VK_O, mod), e -> importFiles()));
        f.add(item("Import folder or CD…", KeyStroke.getKeyStroke(KeyEvent.VK_O, mod | InputEvent.SHIFT_DOWN_MASK), e -> importFolder()));
        f.add(item("Download from a link…", (KeyStroke) null, e -> DeskActions.askLink(this, this::refresh)));
        f.add(item("Search a hospital PACS…", KeyStroke.getKeyStroke(KeyEvent.VK_P, mod | InputEvent.SHIFT_DOWN_MASK), e -> DeskPacs.open(this)));
        f.add(item("Load the demo study", (KeyStroke) null, e -> demo()));
        f.addSeparator();
        f.add(item("Export study set…", KeyStroke.getKeyStroke(KeyEvent.VK_E, mod), e -> exportChosen()));
        f.add(item("Export settings…", (KeyStroke) null, e -> DeskSettings.exportSettings(this)));
        f.add(item("Import settings…", (KeyStroke) null, e -> DeskSettings.importSettings(this)));
        f.addSeparator();
        f.add(item("Settings…", KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, mod), e -> DeskSettings.open(this)));
        if (!DeskPlatform.isMac()) { f.addSeparator(); f.add(item("Quit", KeyStroke.getKeyStroke(KeyEvent.VK_Q, mod), e -> System.exit(0))); }
        mb.add(f);
        JMenu v = menu("View");
        for (int i = 0; i < 3; i++) { final int k = i; v.add(item(PAGES[i], KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, mod), e -> setPage(k))); }
        v.addSeparator();
        v.add(item("Find", KeyStroke.getKeyStroke(KeyEvent.VK_F, mod), e -> { setPage(0); search.requestFocusInWindow(); search.selectAll(); }));
        v.add(item("Refresh", KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), e -> refresh()));
        mb.add(v);
        JMenu h = menu("Help");
        h.add(item("Guide to every tool", KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0), e -> DeskGuide.open(this)));
        h.add(item("Keyboard and mouse", (KeyStroke) null, e -> DeskGuide.shortcuts(this)));
        h.add(item("Check for updates", (KeyStroke) null, e -> DeskAbout.checkUpdates(this, true)));
        h.add(item("Report a problem", (KeyStroke) null, e -> DeskActions.browse(DeskAbout.ISSUES)));
        h.addSeparator();
        h.add(item("About Insula", (KeyStroke) null, e -> DeskAbout.open(this)));
        mb.add(h);
        return mb;
    }

    static JMenu menu(String t) { JMenu m = new JMenu(t); m.setForeground(DeskUi.TEXT); m.setFont(DeskUi.font(13.5f, Font.PLAIN)); return m; }

    static JMenuItem item(String t, KeyStroke k, ActionListener a) {
        JMenuItem i = new JMenuItem(t);
        if (k != null) i.setAccelerator(k);
        i.addActionListener(a);
        return i;
    }

    static JMenuItem item(String t, String icon, ActionListener a) {
        JMenuItem i = new JMenuItem(t, DeskUi.icon(icon, 18, DeskUi.TEXT));
        i.setIconTextGap(10);
        i.addActionListener(a);
        return i;
    }

    // ---------------- pages and data ----------------
    void setPage(int p) {
        page = p;
        pages.show(pageHost, PAGES[p]);
        for (NavItem n : nav) n.repaint();
        if (p == 0) studyList.requestFocusInWindow();
    }

    void onSearch() { if (page != 0 && !search.getText().isEmpty()) setPage(0); refresh(); }

    void refresh() {
        if (!SwingUtilities.isEventDispatchThread()) { SwingUtilities.invokeLater(this::refresh); return; }
        String q = search.getText().trim().toLowerCase(Locale.ROOT);
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        Map<String, List<String>> albums = Store.albums(null);
        List<String> inAlbum = albumFilter == null ? null : albums.get(albumFilter);
        if (albumFilter != null && inAlbum == null) albumFilter = null;
        List<Library.Study> shown = new ArrayList<>();
        for (Library.Study s : all) {
            if (inAlbum != null && !inAlbum.contains(s.uid)) continue;
            if (!Library.inPeriod(s, periodBox.getSelectedIndex())) continue;
            if (modBox.getSelectedIndex() > 0 && !Library.hasModality(s, (String) modBox.getSelectedItem())) continue;
            if (q.isEmpty() || matches(s, q)) shown.add(s);
        }
        int sort = sortBox.getSelectedIndex();
        shown.sort((a, b) -> {
            switch (sort) {
                case 1: return (a.date + a.time).compareTo(b.date + b.time);
                case 2: return a.patientName.compareToIgnoreCase(b.patientName);
                case 3: return a.modalities().compareTo(b.modalities());
                case 4: return Long.compare(b.bytes(), a.bytes());
                default: return (b.date + b.time).compareTo(a.date + a.time);
            }
        });
        List<Library.Study> sel = studyList.getSelectedValuesList();
        studyModel.clear();
        for (Library.Study s : shown) studyModel.addElement(s);
        for (Library.Study s : sel) { int i = shown.indexOf(s); if (i >= 0) studyList.addSelectionInterval(i, i); }
        albumChip.setVisible(albumFilter != null);
        if (albumFilter != null) albumChip.setText("Album: " + albumFilter);
        status.setText(shown.isEmpty() ? "" : shown.size() + " stud" + (shown.size() == 1 ? "y" : "ies") + (shown.size() < all.size() ? " of " + all.size() : ""));
        if (!Library.scanned) studyEmpty.set("layers", "Loading your library", "Reading the studies stored on this computer.", false);
        else if (all.isEmpty()) studyEmpty.set("empty", "No studies yet", "Import DICOM files, a ZIP, or a folder copied from a patient CD, download from a hospital PACS, or explore the demo study. You can also drop files onto this window.", true);
        else if (shown.isEmpty()) {
            if (albumFilter != null && q.isEmpty()) studyEmpty.set("album", "This album is empty", "Right-click a study and choose Add to album.", false);
            else if (q.isEmpty()) studyEmpty.set("search", "No matching studies", "No study fits the period or modality chosen above.", false);
            else studyEmpty.set("search", "No matching studies", "Nothing matches “" + q + "”. Search looks at names, IDs, descriptions, accession numbers, modalities, and dates. Try fewer letters.", false);
        }
        studyCards.show(studyHost, shown.isEmpty() ? "empty" : "list");

        albumModel.clear();
        for (String n : albums.keySet()) albumModel.addElement(n);
        albumCards.show(albumHost, albums.isEmpty() ? "empty" : "list");
        List<Store.Transfer> tr = Store.transfers(null);
        transferModel.clear();
        String tq = transferFilter.getText().trim().toLowerCase(Locale.ROOT);
        for (Store.Transfer t : tr) {
            if (failedOnly.isSelected() && t.ok) continue;
            if (!tq.isEmpty() && !(t.title + " " + t.detail).toLowerCase(Locale.ROOT).contains(tq)) continue;
            transferModel.addElement(t);
        }
        transferCards.show(transferHost, tr.isEmpty() ? "empty" : "list");
        int[] counts = {all.size(), albums.size(), tr.size()};
        for (int k = 0; k < 3; k++) { nav[k].count = counts[k] > 0 ? String.valueOf(counts[k]) : ""; nav[k].repaint(); }
    }

    static boolean matches(Library.Study s, String q) { return Library.matches(s, q); }

    void fillModalities() {
        Object cur = modBox.getSelectedItem();
        List<String> mods = Library.modalitiesInLibrary();
        if (modBox.getItemCount() == mods.size() + 1) return;
        modBox.removeAllItems();
        modBox.addItem("All modalities");
        for (String m : mods) modBox.addItem(m);
        modBox.setSelectedItem(cur != null && mods.contains(cur) ? cur : "All modalities");
    }

    static String when(long t) {
        SimpleDateFormat day = new SimpleDateFormat("yyyyMMdd", Locale.ROOT);
        String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(t));
        if (day.format(new Date(t)).equals(day.format(new Date()))) return "Today " + time;
        return new SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(new Date(t)) + " " + time;
    }

    // ---------------- import ----------------
    void importMenu(Component anchor) {
        JPopupMenu m = new JPopupMenu();
        m.add(item("Files or ZIPs…", "file", e -> importFiles()));
        m.add(item("Folder, CD, or USB drive…", "folder", e -> importFolder()));
        m.add(item("Download link…", "download", e -> DeskActions.askLink(this, this::refresh)));
        m.add(item("DICOM query (PACS)…", "server", e -> DeskPacs.open(this)));
        m.addSeparator();
        m.add(item("Demo study", "cube", e -> demo()));
        m.show(anchor, 0, anchor.getHeight() + 4);
    }

    void importFiles() {
        File[] f = DeskActions.openFiles(this, "Import DICOM files, ZIPs, or study sets", true);
        if (f.length > 0) DeskActions.importFiles(this, Arrays.asList(f), this::refresh);
    }

    void importFolder() {
        File f = DeskActions.openFolder(this, "Import a folder, CD, or USB drive");
        if (f != null) DeskActions.importFiles(this, Collections.singletonList(f), this::refresh);
    }

    void demo() { DeskActions.loadDemo(this, s -> { refresh(); DeskUi.toast(this, "Demo loaded: a prior and a current study. Try Compare in the viewer."); openStudy(s); }); }

    void installDrop(JComponent target) {
        new DropTarget(this, DnDConstants.ACTION_COPY, new DropTargetAdapter() {
            public void dragEnter(DropTargetDragEvent e) { if (e.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) e.acceptDrag(DnDConstants.ACTION_COPY); else e.rejectDrag(); }
            @SuppressWarnings("unchecked")
            public void drop(DropTargetDropEvent e) {
                try {
                    e.acceptDrop(DnDConstants.ACTION_COPY);
                    List<File> files = (List<File>) e.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    e.dropComplete(true);
                    if (!files.isEmpty()) DeskActions.importFiles(DeskLibrary.this, files, DeskLibrary.this::refresh);
                } catch (Exception ex) { e.dropComplete(false); }
            }
        }, true);
    }

    // ---------------- study actions ----------------
    void openStudy(Library.Study s) {
        Library.Series se = s.firstImageSeries();
        if (se != null && se.slices().isEmpty()) {
            Library.ImageInfo i = se.first();
            if (i != null) DeskActions.showTags(this, i.file);
            return;
        }
        DeskViewer.open(s, null);
    }

    JPopupMenu studyMenu() {
        List<Library.Study> sel = studyList.getSelectedValuesList();
        JPopupMenu m = new JPopupMenu();
        if (sel.isEmpty()) return m;
        Library.Study s = sel.get(0);
        boolean one = sel.size() == 1;
        if (one) {
            m.add(item("Open", "file", e -> openStudy(s)));
            m.add(item("Study details", "info", e -> DeskActions.studyInfo(this, s, false)));
        }
        m.add(item(one ? "Add to album…" : "Add " + sel.size() + " studies to album…", "album", e -> addToAlbum(sel)));
        if (albumFilter != null) m.add(item("Remove from this album", "close", e -> { for (Library.Study x : sel) Store.removeFromAlbum(null, albumFilter, x.uid); refresh(); }));
        m.add(item("Export study set…", "export", e -> DeskActions.exportStudySet(this, sel, one ? (s.desc.isEmpty() ? "Study" : s.desc) : "Study set")));
        m.add(item("Export to CD or USB…", "save", e -> DeskActions.exportDisc(this, sel)));
        m.add(item("Send to PACS…", "server", e -> {
            List<Library.ImageInfo> imgs = new ArrayList<>();
            for (Library.Study x : sel) for (Library.Series se : x.series) imgs.addAll(se.images);
            DeskActions.sendToPacs(this, imgs, one ? "study" : sel.size() + " studies");
        }));
        m.add(item("Export anonymized ZIP…", "share", e -> {
            List<Library.ImageInfo> imgs = new ArrayList<>();
            for (Library.Study x : sel) for (Library.Series se : x.series) imgs.addAll(se.images);
            DeskActions.exportAnon(this, imgs, one ? "study" : sel.size() + " studies");
        }));
        if (one) m.add(item("Show files", "folder", e -> { Library.ImageInfo i = s.series.isEmpty() ? null : s.series.get(0).first(); if (i != null) DeskActions.reveal(i.file); }));
        m.addSeparator();
        m.add(item(one ? "Delete study" : "Delete " + sel.size() + " studies", "trash", e -> deleteSelected()));
        return m;
    }

    void deleteSelected() {
        List<Library.Study> sel = studyList.getSelectedValuesList();
        if (sel.isEmpty()) return;
        String what = sel.size() == 1 ? "this study" : "these " + sel.size() + " studies";
        if (!DeskUi.confirm(this, "Delete", "Delete " + what + " from the library? Measurements on them are removed too. This can't be undone.", "Delete")) return;
        for (Library.Study s : sel) DeskViewer.closeFor(s);
        // deleting thousands of files can take a while: off the UI thread, the list updates when it's done
        DeskActions.bg(() -> {
            for (Library.Study s : sel) Library.deleteStudy(s);
            DeskActions.ui(this::refresh);
        });
    }

    void addToAlbum(List<Library.Study> sel) {
        List<String> names = new ArrayList<>(Store.albums(null).keySet());
        String[] labels = new String[names.size() + 1], icons = new String[names.size() + 1];
        for (int i = 0; i < names.size(); i++) { labels[i] = names.get(i); icons[i] = "album"; }
        labels[names.size()] = "New album…";
        icons[names.size()] = "plus";
        int w = DeskUi.choose(this, "Add to album", null, icons, labels);
        if (w < 0) return;
        if (w == names.size()) newAlbum(sel);
        else { for (Library.Study s : sel) Store.addToAlbum(null, names.get(w), s.uid); refresh(); DeskUi.toast(this, "Added to " + names.get(w) + "."); }
    }

    void newAlbum(List<Library.Study> add) {
        String n = DeskUi.input(this, "New album", null, "");
        if (n == null || n.isEmpty()) return;
        if (add != null && !add.isEmpty()) for (Library.Study s : add) Store.addToAlbum(null, n, s.uid);
        else Store.createAlbum(null, n);
        refresh();
    }

    void openAlbum(String name) { albumFilter = name; search.setText(""); refresh(); setPage(0); }

    JPopupMenu albumMenu(String name) {
        JPopupMenu m = new JPopupMenu();
        m.add(item("Open", "album", e -> openAlbum(name)));
        m.add(item("Rename…", "label", e -> {
            String n = DeskUi.input(this, "Rename album", null, name);
            if (n != null && !n.isEmpty()) { Store.renameAlbum(null, name, n); if (name.equals(albumFilter)) albumFilter = n; refresh(); }
        }));
        m.add(item("Export as study set…", "export", e -> DeskActions.exportStudySet(this, albumStudies(name), name)));
        m.addSeparator();
        m.add(item("Delete album", "trash", e -> {
            if (DeskUi.confirm(this, "Delete album", "Delete the album “" + name + "”? The studies stay in your library.", "Delete")) { Store.deleteAlbum(null, name); refresh(); }
        }));
        return m;
    }

    static List<Library.Study> albumStudies(String name) {
        List<String> uids = Store.albums(null).get(name);
        List<Library.Study> sel = new ArrayList<>();
        synchronized (Library.class) { for (Library.Study st : Library.studies) if (uids != null && uids.contains(st.uid)) sel.add(st); }
        return sel;
    }

    /** File › Export study set: the selection, an album, or everything. */
    void exportChosen() { exportChosen(this); }

    /** Export a study set; owner: the window the questions appear over (the library, or settings). */
    void exportChosen(Component owner) {
        List<Library.Study> sel = page == 0 ? studyList.getSelectedValuesList() : Collections.emptyList();
        List<Library.Study> all;
        synchronized (Library.class) { all = new ArrayList<>(Library.studies); }
        if (all.isEmpty()) { DeskUi.toast(owner, "There are no studies to export yet."); return; }
        Map<String, List<String>> albums = Store.albums(null);
        List<String> opts = new ArrayList<>(), icons = new ArrayList<>();
        if (!sel.isEmpty()) { opts.add("The selected " + (sel.size() == 1 ? "study" : sel.size() + " studies")); icons.add("check"); }
        opts.add("All studies (" + all.size() + ")"); icons.add("layers");
        for (String a : albums.keySet()) { opts.add("Album: " + a); icons.add("album"); }
        int w = DeskUi.choose(owner, "Export which studies?", "A study set keeps measurements, key images, and albums.", icons.toArray(new String[0]), opts.toArray(new String[0]));
        if (w < 0) return;
        String o = opts.get(w);
        if (o.startsWith("The selected")) DeskActions.exportStudySet(owner, sel, sel.size() == 1 ? (sel.get(0).desc.isEmpty() ? "Study" : sel.get(0).desc) : "Study set");
        else if (o.startsWith("All")) DeskActions.exportStudySet(owner, all, "Insula library");
        else { String a = o.substring("Album: ".length()); DeskActions.exportStudySet(owner, albumStudies(a), a); }
    }

    // ---------------- cells ----------------
    final class StudyCell extends JComponent implements ListCellRenderer<Library.Study> {
        Library.Study s;
        boolean sel, focus;

        public Component getListCellRendererComponent(JList<? extends Library.Study> l, Library.Study v, int i, boolean isSel, boolean f) {
            s = v; sel = isSel; focus = f;
            return this;
        }

        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            int W = getWidth(), H = getHeight(), pad = 6;
            g.setColor(sel ? DeskUi.SELECT : DeskUi.CARD);
            g.fill(new RoundRectangle2D.Float(pad, pad, W - 2 * pad, H - 2 * pad, DeskUi.R_LG, DeskUi.R_LG));
            if (sel) { g.setColor(DeskUi.ACCENT); g.setStroke(new BasicStroke(1.5f)); g.draw(new RoundRectangle2D.Float(pad + 0.75f, pad + 0.75f, W - 2 * pad - 1.5f, H - 2 * pad - 1.5f, DeskUi.R_LG, DeskUi.R_LG)); }
            int ts = H - 2 * pad - 20, tx = pad + 10, ty = pad + 10;
            g.setColor(Color.BLACK);
            g.fill(new RoundRectangle2D.Float(tx, ty, ts, ts, 10, 10));
            Library.Series se = s.firstImageSeries();
            Object th = se == null ? null : Library.thumbnail(se, () -> studyList.repaint());
            if (th instanceof BufferedImage) {
                BufferedImage b = (BufferedImage) th;
                Shape clip = g.getClip();
                g.clip(new RoundRectangle2D.Float(tx, ty, ts, ts, 10, 10));
                double sc = Math.max(ts / (double) b.getWidth(), ts / (double) b.getHeight());
                int dw = (int) (b.getWidth() * sc), dh = (int) (b.getHeight() * sc);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(b, tx + (ts - dw) / 2, ty + (ts - dh) / 2, dw, dh, null);
                g.setClip(clip);
            }
            int x = tx + ts + 18, right = W - pad - 16;
            String mod = s.modalities().isEmpty() ? "?" : s.modalities();
            g.setFont(DeskUi.font(12.5f, Font.BOLD));
            FontMetrics bf = g.getFontMetrics();
            int bw = bf.stringWidth(mod) + 18;
            g.setColor(DeskUi.BTN_ON);
            g.fill(new RoundRectangle2D.Float(right - bw, ty + 2, bw, 24, 8, 8));
            g.setColor(Color.WHITE);
            g.drawString(mod, right - bw + 9, ty + 2 + (24 - bf.getHeight()) / 2 + bf.getAscent());
            int textRight = right - bw - 12;
            g.setFont(DeskUi.font(16.5f, Font.BOLD));
            g.setColor(DeskUi.TEXT);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(clip(s.displayName(DeskActions.prefs().getBoolean("teacher", false)), fm, textRight - x), x, ty + fm.getAscent());
            int y = ty + fm.getHeight() + 2;
            g.setFont(DeskUi.font(14f, Font.PLAIN));
            fm = g.getFontMetrics();
            g.setColor(DeskUi.SUB);
            String desc = s.desc.isEmpty() ? (s.series.isEmpty() ? "" : s.series.get(0).bodyPart) : s.desc;
            g.drawString(clip(desc + "   ·   " + s.series.size() + " series, " + s.imageCount() + " files", fm, right - x), x, y + fm.getAscent());
            y += fm.getHeight();
            String src = Store.source(null, s.uid);
            if (!src.isEmpty()) {
                g.setFont(DeskUi.font(13f, Font.PLAIN));
                g.setColor(DeskUi.VALUE);
                g.drawString(clip(src, g.getFontMetrics(), right - x), x, y + g.getFontMetrics().getAscent());
            }
            g.setFont(DeskUi.font(14f, Font.PLAIN));
            fm = g.getFontMetrics();
            g.setColor(DeskUi.SUB);
            int by = ty + ts - fm.getDescent();
            g.drawString(Library.fmtDateLong(s.date) + (s.time.isEmpty() ? "" : "  " + Library.fmtTime(s.time)), x, by);
            String size = Library.fmtSize(s.bytes());
            g.drawString(size, right - fm.stringWidth(size), by);
            g.dispose();
        }
    }

    static String clip(String s, FontMetrics fm, int w) {
        if (s == null) return "";
        if (fm.stringWidth(s) <= w) return s;
        while (s.length() > 1 && fm.stringWidth(s + "…") > w) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    abstract static class RowCell<T> extends JComponent implements ListCellRenderer<T> {
        String icon, title, sub;
        Color subColor;
        boolean sel;
        abstract void fill(T v);
        void set(String i, String t, String s, Color c) { icon = i; title = t; sub = s; subColor = c; }
        public Component getListCellRendererComponent(JList<? extends T> l, T v, int i, boolean isSel, boolean f) { fill(v); sel = isSel; return this; }
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            DeskUi.aa(g);
            int W = getWidth(), H = getHeight();
            DeskUi.navFill(g, 6, 3, W - 12, H - 6, sel, false);
            String ic = icon == null || icon.isEmpty() ? "file" : icon;
            new DeskIcons(ic, 24, DeskUi.TEXT).paintIcon(this, g, 22, (H - 24) / 2);
            g.setFont(DeskUi.font(15f, Font.BOLD));
            FontMetrics fm = g.getFontMetrics();
            g.setColor(DeskUi.TEXT);
            int x = 64;
            g.drawString(clip(title, fm, W - x - 20), x, H / 2 - 3);
            g.setFont(DeskUi.font(13f, Font.PLAIN));
            g.setColor(subColor);
            g.drawString(clip(sub, g.getFontMetrics(), W - x - 20), x, H / 2 + g.getFontMetrics().getAscent());
            g.dispose();
        }
    }

    /** The centred empty-state panel. */
    final class Empty extends JPanel {
        final JLabel icon = new JLabel(), title = DeskUi.title("", 19), body = new JLabel();
        final JPanel actions = new JPanel(new GridLayout(0, 1, 0, 8));
        Empty() {
            super(new GridBagLayout());
            setBackground(DeskUi.BG);
            JPanel c = DeskUi.col();
            DeskUi.Card badge = new DeskUi.Card(new GridBagLayout(), DeskUi.CARD, 80);
            badge.setPreferredSize(new Dimension(80, 80));
            badge.setMaximumSize(new Dimension(80, 80));
            badge.add(icon);
            badge.setAlignmentX(0.5f);
            c.add(badge);
            title.setAlignmentX(0.5f);
            title.setBorder(new EmptyBorder(16, 0, 6, 0));
            c.add(title);
            body.setFont(DeskUi.font(14.5f, Font.PLAIN));
            body.setForeground(DeskUi.SUB);
            body.setAlignmentX(0.5f);
            body.setHorizontalAlignment(SwingConstants.CENTER);
            c.add(body);
            actions.setOpaque(false);
            actions.setBorder(new EmptyBorder(22, 0, 0, 0));
            actions.setAlignmentX(0.5f);
            actions.setMaximumSize(new Dimension(300, 400));
            for (Object[] a : new Object[][]{{"Import studies", "import", 0}, {"Import a folder or CD", "folder", 1}, {"Search a hospital PACS", "server", 2}, {"Try the demo study", "cube", 3}}) {
                int k = (Integer) a[2];
                DeskUi.Btn b = k == 0 ? DeskUi.primary((String) a[0], (String) a[1], e -> importFiles()) : DeskUi.btn((String) a[0], (String) a[1], e -> {
                    if (k == 1) importFolder(); else if (k == 2) DeskPacs.open(DeskLibrary.this); else demo();
                });
                b.setPreferredSize(new Dimension(300, 40));
                actions.add(b);
            }
            c.add(actions);
            add(c);
        }
        void set(String ic, String t, String b, boolean showActions) {
            icon.setIcon(DeskUi.icon(ic, 36, DeskUi.SUB));
            title.setText(t);
            body.setText("<html><div style='text-align:center;width:420px'>" + DeskUi.esc(b) + "</div></html>");
            actions.setVisible(showActions);
        }
    }
}
